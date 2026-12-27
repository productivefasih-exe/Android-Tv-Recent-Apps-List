package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.accessibility.ForceStopQueue
import com.example.data.ClearedAppsStore
import com.example.data.PermissionStatus
import com.example.data.RamSnapshot
import com.example.data.RecentAppItem
import com.example.data.RecentAppsRepository
import com.example.data.SafetyWhitelist
import com.example.ui.components.StackBlur
import com.example.ui.deck.DeckPhysicsEngine
import com.example.ui.deck.DeckTiming
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

data class SwitcherUiState(
    val isLoading: Boolean = true,
    val ramSnapshot: RamSnapshot = RamSnapshot(usedGb = 0f, totalGb = 0f, availableGb = 0f),
    val permissions: PermissionStatus = PermissionStatus(hasUsageStats = false, hasAccessibility = false),
    val isCrossWindowBlurEnabled: Boolean = false,
    val isAwaitingBackdropScreenshot: Boolean = false,
    val backdropScreenshot: Bitmap? = null,
    val freedGb: Float = 0f,
    val toastMessage: String? = null,
    val shouldFinishActivity: Boolean = false
)

class SwitcherViewModel(application: Application) : AndroidViewModel(application) {

    val physics = DeckPhysicsEngine()

    private val _uiState = MutableStateFlow(
        SwitcherUiState(ramSnapshot = RecentAppsRepository.readMemoryInfo(application))
    )
    val uiState: StateFlow<SwitcherUiState> = _uiState.asStateFlow()

    private var initialUsedGb: Float = _uiState.value.ramSnapshot.usedGb
    private var lastArrowDownMs: Long = 0L
    private var toastJob: Job? = null
    private var ramPollingJob: Job? = null
    private var ramRefreshAfterStopJob: Job? = null
    private var chromeTimerJob: Job? = null
    private var batchFinishJob: Job? = null
    private var wasForceStopRunning: Boolean = false

    init {
        refreshApps(preferredActivePackage = null)
        startRamPolling()
        observeForceStopProgress()
    }

    fun setCrossWindowBlurEnabled(enabled: Boolean) {
        if (_uiState.value.isCrossWindowBlurEnabled != enabled) {
            _uiState.value = _uiState.value.copy(isCrossWindowBlurEnabled = enabled)
        }
    }

    fun setAwaitingBackdropScreenshot(awaiting: Boolean) {
        if (_uiState.value.isAwaitingBackdropScreenshot != awaiting) {
            _uiState.value = _uiState.value.copy(isAwaitingBackdropScreenshot = awaiting)
        }
    }

    fun processAndSetBackdropScreenshot(rawBitmap: Bitmap) {
        viewModelScope.launch {
            val processed = withContext(Dispatchers.Default) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        // On API 31+, downscale moderately (1/2 size) to save RAM while RenderEffect
                        // applies a native 45px Gaussian blur smoothly on GPU.
                        val targetW = max(64, rawBitmap.width / 2)
                        val targetH = max(64, rawBitmap.height / 2)
                        Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true)
                    } else {
                        // On API 29-30, run fast lightweight StackBlur on ~1/6 downscaled bitmap
                        StackBlur.downscaleAndBlur(rawBitmap, downscaleFactor = 6, radius = 18)
                    }
                }.getOrNull()
            }
            _uiState.value = _uiState.value.copy(
                isAwaitingBackdropScreenshot = false,
                backdropScreenshot = processed
            )
        }
    }

    fun clearBackdropScreenshot() {
        _uiState.value = _uiState.value.copy(
            isAwaitingBackdropScreenshot = false,
            backdropScreenshot = null
        )
    }

    fun refreshApps(preferredActivePackage: String?) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            val result = RecentAppsRepository.discoverRecentApps(ctx, preferredActivePackage)
            initialUsedGb = result.ramSnapshot.usedGb

            _uiState.value = _uiState.value.copy(
                isLoading = false,
                ramSnapshot = result.ramSnapshot,
                permissions = result.permissions,
                freedGb = 0f
            )

            val now = SystemClock.uptimeMillis()
            physics.chromeVisible = false
            physics.startOpeningEntry(
                items = result.apps,
                initialFocusIndex = result.initialFocusIndex,
                ramUsedGb = result.ramSnapshot.usedGb,
                nowMs = now
            )

            chromeTimerJob?.cancel()
            chromeTimerJob = viewModelScope.launch {
                delay(DeckTiming.ENTRY_CHROME_DELAY_MS)
                if (!physics.isAnimatingBatch) {
                    physics.chromeVisible = true
                }
            }
        }
    }

    fun refreshPermissionsAndMemory() {
        val ctx = getApplication<Application>()
        val prevPerms = _uiState.value.permissions
        val perms = RecentAppsRepository.checkPermissions(ctx)
        val ram = RecentAppsRepository.readMemoryInfo(ctx)
        _uiState.value = _uiState.value.copy(
            permissions = perms,
            ramSnapshot = ram
        )
        physics.updateRamTarget(ram.usedGb)
        if (!prevPerms.hasUsageStats && perms.hasUsageStats) {
            refreshApps(preferredActivePackage = null)
        }
    }

    fun onDpadLeft() {
        if (physics.isAnimatingBatch || physics.isLaunching || physics.cardSlots.isEmpty()) return
        physics.cancelPressAnticipation()
        val now = SystemClock.uptimeMillis()
        if (physics.activeIndex > -1) {
            physics.handleDirectionalMove(-1, physics.activeIndex - 1, now)
        } else {
            physics.triggerEdgeBounce(-1)
        }
    }

    fun onDpadRight() {
        if (physics.isAnimatingBatch || physics.isLaunching || physics.cardSlots.isEmpty()) return
        physics.cancelPressAnticipation()
        val now = SystemClock.uptimeMillis()
        if (physics.activeIndex < physics.cardSlots.lastIndex) {
            physics.handleDirectionalMove(1, physics.activeIndex + 1, now)
        } else {
            physics.triggerEdgeBounce(1)
        }
    }

    fun onDpadUp() {
        if (physics.isAnimatingBatch || physics.isLaunching) return
        physics.cancelPressAnticipation()
        val idx = physics.activeIndex
        if (idx in physics.cardSlots.indices) {
            closeSingleAppAt(idx)
        }
    }

    fun onDpadDown() {
        if (physics.isAnimatingBatch || physics.isLaunching || physics.cardSlots.isEmpty()) return
        physics.cancelPressAnticipation()
        val now = SystemClock.uptimeMillis()
        if (now - lastArrowDownMs <= DeckTiming.DOUBLE_DOWN_WINDOW_MS) {
            lastArrowDownMs = 0L
            triggerClearAll()
        } else {
            lastArrowDownMs = now
        }
    }

    fun onSelectDown() {
        if (physics.isAnimatingBatch || physics.isLaunching) return
        if (physics.cardSlots.isEmpty()) return
        if (physics.activeIndex in physics.cardSlots.indices) {
            physics.startPressAnticipation(physics.activeIndex, SystemClock.uptimeMillis())
        }
    }

    fun onSelectUp() {
        if (physics.isAnimatingBatch || physics.isLaunching) return
        val ctx = getApplication<Application>()

        if (physics.cardSlots.isEmpty()) {
            onBackPressed()
            return
        }

        if (physics.activeIndex == -1) {
            physics.cancelPressAnticipation()
            triggerClearAll()
            return
        }

        val elapsed = SystemClock.uptimeMillis() - physics.pressStartMs
        val idx = physics.pressIndex
        val wasPressActive = physics.pressActive
        physics.cancelPressAnticipation()

        if (wasPressActive && elapsed >= DeckTiming.LONG_PRESS_THRESHOLD_MS) {
            return
        }

        val targetIndex = if (idx in physics.cardSlots.indices) idx else physics.activeIndex
        val slot = physics.cardSlots.getOrNull(targetIndex) ?: return
        launchAppItem(ctx, targetIndex, slot.item)
    }

    fun onCardClicked(idx: Int) {
        if (physics.isAnimatingBatch || physics.isLaunching) return
        if (idx !in physics.cardSlots.indices) return
        if (physics.activeIndex != idx) {
            val dir = if (idx > physics.activeIndex) 1 else -1
            physics.handleDirectionalMove(dir, idx, SystemClock.uptimeMillis())
        } else {
            val ctx = getApplication<Application>()
            launchAppItem(ctx, idx, physics.cardSlots[idx].item)
        }
    }

    fun onTrashClicked() {
        if (physics.isAnimatingBatch || physics.isLaunching || physics.cardSlots.isEmpty()) return
        if (physics.activeIndex != -1) {
            physics.handleDirectionalMove(-1, -1, SystemClock.uptimeMillis())
        } else {
            triggerClearAll()
        }
    }

    fun onBackPressed() {
        if (physics.isAnimatingBatch || physics.isLaunching) return
        chromeTimerJob?.cancel()
        batchFinishJob?.cancel()

        val now = SystemClock.uptimeMillis()
        val totalDismissMs = physics.startReverseDismiss(now)

        batchFinishJob = viewModelScope.launch {
            delay(DeckTiming.DISMISS_BLUR_DELAY_MS)
            physics.beginBackdropDissipation(
                durationMs = DeckTiming.DISMISS_BLUR_DURATION_MS,
                nowMs = SystemClock.uptimeMillis()
            )
            val remaining = (totalDismissMs - DeckTiming.DISMISS_BLUR_DELAY_MS).coerceAtLeast(16L)
            delay(remaining)
            physics.isAnimatingBatch = false
            _uiState.value = _uiState.value.copy(shouldFinishActivity = true)
        }
    }

    fun openUsageSettings() {
        RecentAppsRepository.openUsageAccessSettings(getApplication())
    }

    fun openAccessibilitySettings() {
        RecentAppsRepository.openAccessibilitySettings(getApplication())
    }

    private fun launchAppItem(ctx: Application, idx: Int, item: RecentAppItem) {
        physics.triggerQuickLaunchBounce(idx)
        showToast(ctx.getString(R.string.launching_format, item.appName))

        viewModelScope.launch {
            delay(200L)
            RecentAppsRepository.launchApp(ctx, item.packageName)
            delay(240L)
            physics.isLaunching = false
            _uiState.value = _uiState.value.copy(shouldFinishActivity = true)
        }
    }

    private fun closeSingleAppAt(idx: Int) {
        val ctx = getApplication<Application>()
        val dynamicProtected = SafetyWhitelist.collectDynamicProtectedPackages(ctx)
        val item = physics.cardSlots.getOrNull(idx)?.item ?: return

        if (SafetyWhitelist.isProtected(item.packageName, ctx.packageName, dynamicProtected)) {
            showToast(ctx.getString(R.string.protected_app_toast, item.appName))
            return
        }

        val now = SystemClock.uptimeMillis()
        val removed = physics.closeSingleCard(idx, now) ?: return

        ClearedAppsStore.recordCleared(ctx, removed.packageName)

        if (RecentAppsRepository.isAccessibilityServiceEnabled(ctx)) {
            ForceStopQueue.enqueue(ctx, listOf(removed.packageName), isBatchMode = false)
        } else {
            RecentAppsRepository.softKillBackground(ctx, removed.packageName)
            showToast(ctx.getString(R.string.force_stopping_format, removed.appName))
            scheduleRealRamRefresh(delayMs = 500L)
        }
    }

    private fun triggerClearAll() {
        if (physics.cardSlots.isEmpty() || physics.isAnimatingBatch || physics.isLaunching) return
        val ctx = getApplication<Application>()
        chromeTimerJob?.cancel()
        batchFinishJob?.cancel()

        val now = SystemClock.uptimeMillis()
        val (removedItems, totalMs) = physics.startClearAllWave(now)

        val packages = removedItems.map { it.packageName }
        ClearedAppsStore.recordClearedBatch(ctx, packages)

        if (RecentAppsRepository.isAccessibilityServiceEnabled(ctx)) {
            ForceStopQueue.enqueue(ctx, packages, isBatchMode = true)
        } else {
            packages.forEach { RecentAppsRepository.softKillBackground(ctx, it) }
            scheduleRealRamRefresh(delayMs = 500L)
        }

        batchFinishJob = viewModelScope.launch {
            delay(DeckTiming.CLEAR_ALL_MIDWAY_MS)
            physics.chromeVisible = false
            physics.beginBackdropDissipation(
                durationMs = DeckTiming.EXIT_BLUR_DURATION_MS,
                nowMs = SystemClock.uptimeMillis()
            )
            val remaining = (totalMs - DeckTiming.CLEAR_ALL_MIDWAY_MS).coerceAtLeast(16L)
            delay(remaining)

            updateRealMemoryNow(ctx)
            physics.isAnimatingBatch = false
            physics.showEmptyState = true
            physics.beginBackdropDissipation(0L, SystemClock.uptimeMillis())
        }
    }

    private fun scheduleRealRamRefresh(delayMs: Long) {
        ramRefreshAfterStopJob?.cancel()
        ramRefreshAfterStopJob = viewModelScope.launch {
            delay(delayMs)
            updateRealMemoryNow(getApplication())
        }
    }

    private fun updateRealMemoryNow(ctx: Application) {
        val updatedRam = RecentAppsRepository.readMemoryInfo(ctx)
        val freed = (initialUsedGb - updatedRam.usedGb).coerceAtLeast(0f)
        _uiState.value = _uiState.value.copy(
            ramSnapshot = updatedRam,
            freedGb = freed
        )
        physics.updateRamTarget(updatedRam.usedGb)
    }

    private fun startRamPolling() {
        ramPollingJob?.cancel()
        ramPollingJob = viewModelScope.launch {
            val ctx = getApplication<Application>()
            while (true) {
                delay(1500L)
                val ram = RecentAppsRepository.readMemoryInfo(ctx)
                val perms = RecentAppsRepository.checkPermissions(ctx)
                _uiState.value = _uiState.value.copy(
                    ramSnapshot = ram,
                    permissions = perms
                )
                physics.updateRamTarget(ram.usedGb)
            }
        }
    }

    private fun observeForceStopProgress() {
        viewModelScope.launch {
            ForceStopQueue.progress.collect { prog ->
                if (prog.isRunning) {
                    wasForceStopRunning = true
                } else if (wasForceStopRunning) {
                    wasForceStopRunning = false
                    scheduleRealRamRefresh(delayMs = 500L)
                } else if (prog.lastStoppedPackage != null) {
                    scheduleRealRamRefresh(delayMs = 500L)
                }
            }
        }
    }

    private fun showToast(message: String) {
        toastJob?.cancel()
        _uiState.value = _uiState.value.copy(toastMessage = message)
        toastJob = viewModelScope.launch {
            delay(1500L)
            _uiState.value = _uiState.value.copy(toastMessage = null)
        }
    }
}
