package com.example.data

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager

/**
 * Strict Safety Whitelist preventing Force Stop on critical Android TV / Google TV
 * components, launchers, button mappers, Cast services, and TV Switcher itself.
 */
object SafetyWhitelist {

    private val STATIC_PROTECTED_PACKAGES: Set<String> = setOf(
        // Core Android & System UI
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.tv.settings",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.providers.tv",
        "com.android.providers.settings",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.android.inputdevices",
        "com.android.keychain",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.bluetooth",
        "com.android.networkstack",

        // Google TV & Android TV Launchers
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.leanbacklauncher",
        "com.google.android.tvrecommendations",
        "com.spocky.projengmenu",
        "com.wolf.google.tv.launcher",
        "com.flauncher.app",
        "me.efesser.flauncher",

        // Google Play Services & Core TV Framework
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.vending",
        "com.google.android.katniss",
        "com.google.android.tts",
        "com.google.android.webview",
        "com.google.android.ext.services",
        "com.google.android.ext.shared",
        "com.google.android.backdrop",
        "com.google.android.tungsten.setupwraith",
        "com.google.android.tv.remote.service",
        "com.google.android.athome.tv.service",

        // Chromecast Built-in / Cast Receiver
        "com.google.android.apps.mediashell",
        "com.google.android.cast.receiver",

        // Popular Android TV Button Mapper & Key Remapper Apps
        "flar2.homebutton",
        "com.irishin.buttonsremapper",
        "io.github.sds100.keymapper",
        "com.tvquickactions.app",
        "dev.vodik7.tvquickactions",
        "dev.vodik7.tvquickactions.free",
        "com.buttonmapper.pro"
    )

    private val PROTECTED_PREFIXES: List<String> = listOf(
        "com.android.internal.",
        "com.android.providers.",
        "com.google.android.overlay.",
        "com.android.cts."
    )

    /**
     * Collects dynamic protected packages on-device (self, active HOME launcher,
     * active AccessibilityServices, and active InputMethodServices).
     */
    fun collectDynamicProtectedPackages(context: Context): Set<String> {
        val protected = HashSet<String>(16)
        protected.add(context.packageName)

        val pm = context.packageManager

        // Protect all HOME launcher packages
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homeResolves = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        homeResolves.forEach { info ->
            info.activityInfo?.packageName?.let { protected.add(it) }
        }

        // Protect all currently enabled AccessibilityService host packages (e.g., button mappers)
        val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.forEach { serviceInfo ->
                serviceInfo.resolveInfo?.serviceInfo?.packageName?.let { protected.add(it) }
            }

        // Protect all enabled Input Method (keyboard/remote IME) packages
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.enabledInputMethodList?.forEach { imeInfo ->
            protected.add(imeInfo.packageName)
        }

        return protected
    }

    fun isProtected(
        packageName: String,
        selfPackageName: String? = null,
        dynamicProtected: Set<String> = emptySet()
    ): Boolean {
        if (packageName.isBlank()) return true
        if (selfPackageName != null && packageName == selfPackageName) return true
        if (packageName in STATIC_PROTECTED_PACKAGES) return true
        if (packageName in dynamicProtected) return true
        return PROTECTED_PREFIXES.any { packageName.startsWith(it) }
    }
}
