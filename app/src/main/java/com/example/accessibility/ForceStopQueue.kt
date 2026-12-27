package com.example.accessibility

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.example.data.RecentAppsRepository
import com.example.data.SafetyWhitelist
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

data class ForceStopRequest(
    val packageName: String,
    val isBatchMode: Boolean
)

data class ForceStopProgress(
    val isRunning: Boolean = false,
    val currentPackage: String? = null,
    val remainingCount: Int = 0,
    val lastStoppedPackage: String? = null,
    val completedCount: Int = 0
)

/**
 * Coordinates single-app and batch Clear All Force-Stop requests between the UI
 * and [ForceStopAccessibilityService], enforcing [SafetyWhitelist] on every entry.
 */
object ForceStopQueue {

    private val lock = Any()
    private val pendingQueue = ArrayDeque<ForceStopRequest>()

    private val _progress = MutableStateFlow(ForceStopProgress())
    val progress: StateFlow<ForceStopProgress> = _progress.asStateFlow()

    @Volatile
    private var serviceCallback: (() -> Unit)? = null

    fun attachService(onQueueUpdated: () -> Unit) {
        serviceCallback = onQueueUpdated
    }

    fun detachService() {
        serviceCallback = null
    }

    fun enqueue(
        context: Context,
        packages: List<String>,
        isBatchMode: Boolean = packages.size > 1
    ) {
        val dynamicProtected = SafetyWhitelist.collectDynamicProtectedPackages(context)
        val filtered = packages.distinct().filter { pkg ->
            !SafetyWhitelist.isProtected(pkg, context.packageName, dynamicProtected)
        }
        if (filtered.isEmpty()) return

        // Persist cleared timestamps immediately so old UsageStatsManager events never resurrect them
        com.example.data.ClearedAppsStore.recordClearedBatch(context, filtered)

        // Immediate silent background trim
        filtered.forEach { pkg -> RecentAppsRepository.softKillBackground(context, pkg) }

        if (!RecentAppsRepository.isAccessibilityServiceEnabled(context)) {
            return
        }

        val shouldKick = synchronized(lock) {
            val wasIdle = pendingQueue.isEmpty() && !_progress.value.isRunning
            filtered.forEach { pkg ->
                val alreadyQueued = pendingQueue.any { it.packageName == pkg }
                if (!alreadyQueued && _progress.value.currentPackage != pkg) {
                    pendingQueue.addLast(ForceStopRequest(pkg, isBatchMode))
                }
            }
            _progress.value = _progress.value.copy(
                remainingCount = pendingQueue.size + if (_progress.value.currentPackage != null) 1 else 0
            )
            wasIdle
        }

        if (shouldKick) {
            serviceCallback?.invoke()
        }
    }

    fun pollNext(context: Context): ForceStopRequest? {
        val dynamicProtected = SafetyWhitelist.collectDynamicProtectedPackages(context)
        return synchronized(lock) {
            var next: ForceStopRequest? = null
            while (pendingQueue.isNotEmpty()) {
                val candidate = pendingQueue.removeFirst()
                if (!SafetyWhitelist.isProtected(candidate.packageName, context.packageName, dynamicProtected)) {
                    next = candidate
                    break
                }
            }
            _progress.value = _progress.value.copy(
                isRunning = next != null,
                currentPackage = next?.packageName,
                remainingCount = pendingQueue.size + if (next != null) 1 else 0
            )
            next
        }
    }

    fun hasMorePending(): Boolean = synchronized(lock) { pendingQueue.isNotEmpty() }

    fun markCompleted(packageName: String) {
        synchronized(lock) {
            _progress.value = _progress.value.copy(
                lastStoppedPackage = packageName,
                completedCount = _progress.value.completedCount + 1
            )
        }
    }

    fun markIdle() {
        synchronized(lock) {
            _progress.value = _progress.value.copy(
                isRunning = false,
                currentPackage = null,
                remainingCount = pendingQueue.size
            )
        }
    }

    fun clearAll() {
        synchronized(lock) {
            pendingQueue.clear()
            _progress.value = ForceStopProgress()
        }
    }

    fun openAppInfo(context: Context, packageName: String): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
