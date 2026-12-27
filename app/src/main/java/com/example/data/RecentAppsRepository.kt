package com.example.data

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.text.TextUtils
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import com.example.accessibility.ForceStopAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * Fetches 100% real live RAM telemetry via ActivityManager.getMemoryInfo() and dynamically
 * discovers recent running apps via UsageStatsManager + PackageManager, strictly filtering out
 * any package whose latest launch event is <= its persisted cleared timestamp.
 */
object RecentAppsRepository {

    private const val MAX_RECENT_APPS = 24
    private const val BYTES_PER_GB = 1_073_741_824.0
    private const val LOOKBACK_WINDOW_MS = 24L * 60L * 60L * 1000L

    data class DiscoveryResult(
        val apps: List<RecentAppItem>,
        val initialFocusIndex: Int,
        val ramSnapshot: RamSnapshot,
        val permissions: PermissionStatus,
        val activeForegroundPackage: String?
    )

    fun readMemoryInfo(context: Context): RamSnapshot {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val totalGb = (info.totalMem / BYTES_PER_GB).toFloat().coerceAtLeast(0f)
        val availGb = (info.availMem / BYTES_PER_GB).toFloat().coerceIn(0f, totalGb)
        val usedGb = (totalGb - availGb).coerceIn(0f, totalGb)
        return RamSnapshot(usedGb = usedGb, totalGb = totalGb, availableGb = availGb)
    }

    fun checkPermissions(context: Context): PermissionStatus {
        return PermissionStatus(
            hasUsageStats = hasUsageStatsPermission(context),
            hasAccessibility = isAccessibilityServiceEnabled(context)
        )
    }

    fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        if (mode == AppOpsManager.MODE_ALLOWED) return true
        if (mode == AppOpsManager.MODE_DEFAULT) {
            return context.checkCallingOrSelfPermission(
                android.Manifest.permission.PACKAGE_USAGE_STATS
            ) == PackageManager.PERMISSION_GRANTED
        }
        return false
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expected = ComponentName(context, ForceStopAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabledServices)
        while (splitter.hasNext()) {
            val componentStr = splitter.next()
            val parsed = ComponentName.unflattenFromString(componentStr)
            if (parsed != null && parsed == expected) {
                return true
            }
        }
        return false
    }

    suspend fun discoverRecentApps(
        context: Context,
        preferredActivePackage: String? = null
    ): DiscoveryResult = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val dynamicProtected = SafetyWhitelist.collectDynamicProtectedPackages(context)
        val clearedTimestamps = ClearedAppsStore.loadAll(context)
        val ram = readMemoryInfo(context)
        val permissions = checkPermissions(context)

        val launchableMap = queryAllLaunchableApps(pm)
        val taskMetadataMap = queryAccessibleTaskMetadata(context)
        val usageMap = LinkedHashMap<String, Long>()
        var detectedForegroundPkg: String? = preferredActivePackage

        if (permissions.hasUsageStats) {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            if (usm != null) {
                val now = System.currentTimeMillis()
                val start = now - LOOKBACK_WINDOW_MS

                // 1. Reconstruct exact foreground transition order via UsageEvents
                val events = usm.queryEvents(start, now)
                val event = UsageEvents.Event()
                while (events.hasNextEvent()) {
                    events.getNextEvent(event)
                    val isForegroundEvent =
                        event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                            @Suppress("DEPRECATION")
                            (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
                    if (isForegroundEvent && !event.packageName.isNullOrBlank()) {
                        val pkg = event.packageName
                        val prev = usageMap[pkg] ?: 0L
                        if (event.timeStamp > prev) {
                            usageMap[pkg] = event.timeStamp
                        }
                    }
                }

                // 2. Supplement with queryUsageStats for apps opened earlier in the session
                val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, now)
                stats?.forEach { stat ->
                    val pkg = stat.packageName
                    if (!pkg.isNullOrBlank() && stat.lastTimeUsed > 0L) {
                        val existing = usageMap[pkg] ?: 0L
                        if (stat.lastTimeUsed > existing) {
                            usageMap[pkg] = stat.lastTimeUsed
                        }
                    }
                }
            }
        }

        // Remove cleared apps whose latest event is <= clearedTimestamps[pkg],
        // and clean up entries for apps genuinely relaunched AFTER being cleared.
        val relaunched = ArrayList<String>()
        if (usageMap.isNotEmpty()) {
            usageMap.forEach { (pkg, lastUsed) ->
                val clearedAt = clearedTimestamps[pkg]
                if (clearedAt != null && lastUsed > clearedAt) {
                    relaunched.add(pkg)
                }
            }
            if (relaunched.isNotEmpty()) {
                ClearedAppsStore.pruneRelaunched(context, relaunched)
            }
        }

        // Filter to non-whitelisted, launchable, non-cleared apps
        val candidates = if (permissions.hasUsageStats) {
            usageMap.entries
                .filter { (pkg, lastUsed) ->
                    launchableMap.containsKey(pkg) &&
                        !SafetyWhitelist.isProtected(pkg, context.packageName, dynamicProtected) &&
                        !ClearedAppsStore.shouldExclude(pkg, lastUsed, clearedTimestamps)
                }
                .sortedByDescending { it.value }
                .take(MAX_RECENT_APPS)
                .mapNotNull { (pkg, lastUsed) ->
                    val appInfo = launchableMap[pkg] ?: return@mapNotNull null
                    Triple(pkg, appInfo, lastUsed)
                }
        } else {
            // Fallback when Usage Access hasn't been granted yet: show installed user TV apps
            // while still respecting any packages cleared during this session.
            launchableMap.entries
                .filter { (pkg, _) ->
                    !SafetyWhitelist.isProtected(pkg, context.packageName, dynamicProtected) &&
                        !clearedTimestamps.containsKey(pkg)
                }
                .sortedBy { pm.getApplicationLabel(it.value).toString().lowercase() }
                .take(MAX_RECENT_APPS)
                .map { (pkg, appInfo) -> Triple(pkg, appInfo, 0L) }
        }

        // Pick active foreground package only from surviving (non-cleared) candidates
        if (detectedForegroundPkg == null || candidates.none { it.first == detectedForegroundPkg }) {
            detectedForegroundPkg = candidates.firstOrNull()?.first
        }

        // Order deck so older background apps stack behind on the left and the most recent /
        // active foreground app sits front-and-center.
        val mruOldestFirst = candidates.reversed()
        val items = mruOldestFirst.map { (pkg, appInfo, lastUsed) ->
            buildRecentAppItem(
                pm = pm,
                packageName = pkg,
                appInfo = appInfo,
                taskMeta = taskMetadataMap[pkg],
                isActiveForeground = (pkg == detectedForegroundPkg),
                lastUsedMs = lastUsed
            )
        }

        val focusIndex = when {
            items.isEmpty() -> -1
            detectedForegroundPkg != null -> {
                val found = items.indexOfFirst { it.packageName == detectedForegroundPkg }
                if (found >= 0) found else items.lastIndex
            }
            else -> items.lastIndex
        }

        DiscoveryResult(
            apps = items,
            initialFocusIndex = focusIndex,
            ramSnapshot = ram,
            permissions = permissions,
            activeForegroundPackage = detectedForegroundPkg
        )
    }

    private data class AccessibleTaskMeta(
        val taskIcon: Bitmap?,
        val primaryColor: Int?
    )

    private fun queryAccessibleTaskMetadata(context: Context): Map<String, AccessibleTaskMeta> {
        val result = HashMap<String, AccessibleTaskMeta>()
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching
            @Suppress("DEPRECATION")
            val tasks = am.getRecentTasks(MAX_RECENT_APPS, ActivityManager.RECENT_IGNORE_UNAVAILABLE)
            tasks?.forEach { taskInfo ->
                val pkg = taskInfo.baseIntent?.component?.packageName
                    ?: taskInfo.topActivity?.packageName
                    ?: taskInfo.baseActivity?.packageName
                if (!pkg.isNullOrBlank()) {
                    val td = taskInfo.taskDescription
                    @Suppress("DEPRECATION")
                    val tdIcon = td?.icon?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
                    val tdColor = td?.backgroundColor?.takeIf { it != 0 }
                        ?: td?.primaryColor?.takeIf { it != 0 }
                    if (tdIcon != null || tdColor != null) {
                        result[pkg] = AccessibleTaskMeta(tdIcon, tdColor)
                    }
                }
            }
        }
        return result
    }

    private fun queryAllLaunchableApps(pm: PackageManager): Map<String, ApplicationInfo> {
        val result = LinkedHashMap<String, ApplicationInfo>()

        val leanbackIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val flags = PackageManager.MATCH_ALL
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(leanbackIntent, PackageManager.ResolveInfoFlags.of(flags.toLong())) +
                pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(leanbackIntent, flags) +
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(launcherIntent, flags)
        }

        for (ri in resolveInfos) {
            val appInfo = ri.activityInfo?.applicationInfo ?: continue
            val pkg = appInfo.packageName ?: continue
            if (!result.containsKey(pkg)) {
                result[pkg] = appInfo
            }
        }
        return result
    }

    private fun buildRecentAppItem(
        pm: PackageManager,
        packageName: String,
        appInfo: ApplicationInfo,
        taskMeta: AccessibleTaskMeta?,
        isActiveForeground: Boolean,
        lastUsedMs: Long
    ): RecentAppItem {
        val label = runCatching { pm.getApplicationLabel(appInfo).toString() }
            .getOrDefault(packageName)

        // Prefer official Android TV 16:9 banner via getApplicationBanner / getActivityBanner
        val rawBanner: Drawable? = runCatching {
            pm.getApplicationBanner(packageName)
                ?: pm.getApplicationBanner(appInfo)
                ?: pm.getLeanbackLaunchIntentForPackage(packageName)?.component?.let {
                    pm.getActivityBanner(it)
                }
                ?: pm.getLaunchIntentForPackage(packageName)?.component?.let {
                    pm.getActivityBanner(it)
                }
        }.getOrNull()

        val rawIcon: Drawable? = runCatching { pm.getApplicationIcon(appInfo) }.getOrNull()

        // Keep bitmaps strictly bounded for 1.5 GB RAM Chromecast with Google TV HD
        val bannerBmp = rawBanner?.let { drawableToScaledBitmap(it, 640, 360) }
        val iconBmp = rawIcon?.let { drawableToScaledBitmap(it, 192, 192) }
            ?: taskMeta?.taskIcon?.let { scaleBitmapIfNeeded(it, 192, 192) }

        val isLandscapeBanner = bannerBmp != null && bannerBmp.width > bannerBmp.height

        val sampleSource = if (isLandscapeBanner) bannerBmp else (iconBmp ?: bannerBmp)
        val (topColor, bottomColor, badgeColor, isBright) = extractCardPalette(
            bitmap = sampleSource,
            isLandscapeBanner = isLandscapeBanner,
            fallbackTaskColor = taskMeta?.primaryColor
        )

        return RecentAppItem(
            packageName = packageName,
            appName = label,
            isActiveForeground = isActiveForeground,
            lastUsedMs = lastUsedMs,
            bannerBitmap = bannerBmp?.asImageBitmap(),
            iconBitmap = iconBmp?.asImageBitmap(),
            cardColorTop = topColor,
            cardColorBottom = bottomColor,
            iconBgColor = badgeColor,
            isBrightCard = isBright,
            isLandscapeBanner = isLandscapeBanner
        )
    }

    private fun drawableToScaledBitmap(drawable: Drawable, maxW: Int, maxH: Int): Bitmap? {
        return runCatching {
            if (drawable is BitmapDrawable) {
                val src = drawable.bitmap
                if (src != null && !src.isRecycled && src.width > 0 && src.height > 0) {
                    return@runCatching scaleBitmapIfNeeded(src, maxW, maxH)
                }
            }
            val intrinsicW = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxW
            val intrinsicH = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxH
            val scale = min(1f, min(maxW.toFloat() / intrinsicW, maxH.toFloat() / intrinsicH))
            val w = max(1, (intrinsicW * scale).toInt())
            val h = max(1, (intrinsicH * scale).toInt())
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            bitmap
        }.getOrNull()
    }

    private fun scaleBitmapIfNeeded(src: Bitmap, maxW: Int, maxH: Int): Bitmap {
        if (src.width <= maxW && src.height <= maxH) {
            return src.copy(src.config ?: Bitmap.Config.ARGB_8888, false) ?: src
        }
        val scale = min(maxW.toFloat() / src.width, maxH.toFloat() / src.height)
        val targetW = max(1, (src.width * scale).toInt())
        val targetH = max(1, (src.height * scale).toInt())
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private data class CardPalette(
        val top: Color,
        val bottom: Color,
        val badge: Color,
        val isBright: Boolean
    )

    private fun extractCardPalette(
        bitmap: Bitmap?,
        isLandscapeBanner: Boolean,
        fallbackTaskColor: Int?
    ): CardPalette {
        var r = 36
        var g = 34
        var b = 46
        var hasSample = false

        if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            val w = bitmap.width
            val h = bitmap.height
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            var count = 0

            val stepX = max(1, w / 8)
            val stepY = max(1, h / 8)
            for (y in 0 until h step stepY) {
                for (x in 0 until w step stepX) {
                    // For landscape banners, sample strictly from border edges so Fit matches seamlessly
                    val isEdge = y == 0 || y >= h - stepY || x == 0 || x >= w - stepX
                    if (isLandscapeBanner && !isEdge) continue
                    val px = bitmap.getPixel(x, y)
                    val a = AndroidColor.alpha(px)
                    if (a > 120) {
                        sumR += AndroidColor.red(px)
                        sumG += AndroidColor.green(px)
                        sumB += AndroidColor.blue(px)
                        count++
                    }
                }
            }

            if (count > 0) {
                r = (sumR / count).toInt().coerceIn(0, 255)
                g = (sumG / count).toInt().coerceIn(0, 255)
                b = (sumB / count).toInt().coerceIn(0, 255)
                hasSample = true
            }
        }

        if (!hasSample && fallbackTaskColor != null) {
            r = AndroidColor.red(fallbackTaskColor)
            g = AndroidColor.green(fallbackTaskColor)
            b = AndroidColor.blue(fallbackTaskColor)
            hasSample = true
        }

        if (!hasSample) {
            return CardPalette(
                top = Color(0xFF202028),
                bottom = Color(0xFF14141A),
                badge = Color(0xFF2C2C36),
                isBright = false
            )
        }

        val luma = 0.299f * r + 0.587f * g + 0.114f * b
        val isBright = luma > 185f

        if (isLandscapeBanner) {
            // Exact uniform edge color so Fit letterboxing disappears completely
            val edgeColor = Color(r, g, b)
            return CardPalette(
                top = edgeColor,
                bottom = edgeColor,
                badge = edgeColor,
                isBright = isBright
            )
        }

        // Clean dark frosted card tinted softly to the icon's dominant color
        val topR = (r * 0.28f + 22f).toInt().coerceIn(18, 92)
        val topG = (g * 0.28f + 22f).toInt().coerceIn(18, 92)
        val topB = (b * 0.28f + 26f).toInt().coerceIn(22, 102)

        val botR = (r * 0.14f + 12f).toInt().coerceIn(12, 56)
        val botG = (g * 0.14f + 12f).toInt().coerceIn(12, 56)
        val botB = (b * 0.14f + 16f).toInt().coerceIn(16, 64)

        return CardPalette(
            top = Color(topR, topG, topB),
            bottom = Color(botR, botG, botB),
            badge = Color(r, g, b),
            isBright = isBright
        )
    }

    fun launchApp(context: Context, packageName: String): Boolean {
        val pm = context.packageManager
        val intent = pm.getLeanbackLaunchIntentForPackage(packageName)
            ?: pm.getLaunchIntentForPackage(packageName)
            ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun softKillBackground(context: Context, packageName: String) {
        runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            am.killBackgroundProcesses(packageName)
        }
    }

    fun openUsageAccessSettings(context: Context) {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
