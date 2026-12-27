package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.example.data.SafetyWhitelist
import java.lang.ref.WeakReference

/**
 * Ultra-fast event-driven AccessibilityService for Android TV / Google TV Force Stop:
 *   App Info -> Force stop -> OK -> Back
 *
 * - Never acquires WindowManager, adds overlay views, or touches snapshots in [onServiceConnected].
 * - Covers System Settings behind a 100% opaque bright frosted [GradientDrawable] curtain
 *   (zero tiny stretched bitmaps, zero recycled-bitmap risk) only while a Force-Stop queue runs.
 */
class ForceStopAccessibilityService : AccessibilityService() {

    private enum class Step {
        IDLE,
        WAITING_APP_INFO,
        WAITING_CONFIRM_DIALOG,
        NAVIGATING_BACK
    }

    private val handler = Handler(Looper.getMainLooper())
    private var currentStep: Step = Step.IDLE
    private var activeRequest: ForceStopRequest? = null
    private var stepEnteredAtMs: Long = 0L

    private var windowManager: WindowManager? = null
    private var curtainOverlayView: FrameLayout? = null
    private var curtainPillView: LinearLayout? = null
    private var curtainLabelView: TextView? = null
    private var isDissolvingCurtain: Boolean = false

    // Strict 800ms anti-hang safety timeout per step
    private val watchdogRunnable = Runnable {
        try {
            if (currentStep != Step.IDLE) {
                finishCurrentAndAdvance(issueBack = currentStep != Step.NAVIGATING_BACK)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error in watchdogRunnable", e)
            forceCleanupAll(clearQueue = true)
        }
    }

    // Tight 100ms node-hydration retry if TV Settings fires window event before rows inflate
    private val hydrationRetryRunnable = Runnable {
        try {
            if (currentStep == Step.WAITING_APP_INFO || currentStep == Step.WAITING_CONFIRM_DIALOG) {
                evaluateActiveWindow()
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error in hydrationRetryRunnable", e)
        }
    }

    override fun onServiceConnected() {
        try {
            super.onServiceConnected()
            activeServiceRef = WeakReference(this)
            // Do NOT touch WindowManager, overlay views, or snapshots on bind.
            ForceStopQueue.attachService {
                handler.post {
                    try {
                        if (currentStep == Step.IDLE && ForceStopQueue.hasMorePending()) {
                            processNextRequest()
                        }
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error handling queued Force-Stop request", e)
                        forceCleanupAll(clearQueue = true)
                    }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error in onServiceConnected", e)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        try {
            if (currentStep == Step.IDLE || activeRequest == null) return
            val eventType = event?.eventType ?: return
            if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
                eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            ) {
                return
            }

            val pkgName = event.packageName?.toString()
            if (pkgName != null && pkgName !in SETTINGS_PACKAGES) {
                return
            }

            evaluateActiveWindow()
        } catch (e: Throwable) {
            Log.e(TAG, "Error in onAccessibilityEvent", e)
        }
    }

    override fun onInterrupt() {
        try {
            forceCleanupAll(clearQueue = true)
        } catch (e: Throwable) {
            Log.e(TAG, "Error in onInterrupt", e)
        }
    }

    override fun onDestroy() {
        try {
            forceCleanupAll(clearQueue = false)
        } catch (e: Throwable) {
            Log.e(TAG, "Error in onDestroy", e)
        } finally {
            activeServiceRef = null
            ForceStopQueue.detachService()
            super.onDestroy()
        }
    }

    private fun evaluateActiveWindow() {
        val req = activeRequest ?: return
        val root = findSettingsRoot() ?: return
        val now = System.currentTimeMillis()

        when (currentStep) {
            Step.WAITING_APP_INFO -> {
                val forceStopNode = findForceStopNode(root)
                if (forceStopNode != null) {
                    handler.removeCallbacks(hydrationRetryRunnable)
                    val clickable = findClickableAncestorOrSelf(forceStopNode)
                    val enabled = forceStopNode.isEnabled && (clickable?.isEnabled != false)
                    if (!enabled) {
                        // Already stopped / disabled: skip immediately and proceed cleanly
                        finishCurrentAndAdvance(issueBack = true)
                    } else if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                        transitionTo(Step.WAITING_CONFIRM_DIALOG)
                        handler.postDelayed(hydrationRetryRunnable, HYDRATION_DEBOUNCE_MS)
                    }
                } else if (now - stepEnteredAtMs < HYDRATION_DEBOUNCE_MS) {
                    handler.removeCallbacks(hydrationRetryRunnable)
                    handler.postDelayed(hydrationRetryRunnable, HYDRATION_DEBOUNCE_MS)
                }
            }

            Step.WAITING_CONFIRM_DIALOG -> {
                if (now - stepEnteredAtMs < HYDRATION_DEBOUNCE_MS) {
                    handler.removeCallbacks(hydrationRetryRunnable)
                    handler.postDelayed(hydrationRetryRunnable, HYDRATION_DEBOUNCE_MS)
                    return
                }

                val confirmNode = findConfirmDialogButton(root)
                if (confirmNode != null) {
                    handler.removeCallbacks(hydrationRetryRunnable)
                    val clickable = findClickableAncestorOrSelf(confirmNode)
                    if (clickable != null && clickable.isEnabled &&
                        clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    ) {
                        ForceStopQueue.markCompleted(req.packageName)
                        finishCurrentAndAdvance(issueBack = true)
                    }
                }
            }

            Step.NAVIGATING_BACK, Step.IDLE -> Unit
        }
    }

    private fun processNextRequest() {
        handler.removeCallbacks(watchdogRunnable)
        handler.removeCallbacks(hydrationRetryRunnable)

        val next = ForceStopQueue.pollNext(this)
        if (next == null) {
            activeRequest = null
            currentStep = Step.IDLE
            ForceStopQueue.markIdle()
            dissolveAndRemoveCurtain()
            return
        }

        val dynamicProtected = SafetyWhitelist.collectDynamicProtectedPackages(this)
        if (SafetyWhitelist.isProtected(next.packageName, packageName, dynamicProtected)) {
            processNextRequest()
            return
        }

        activeRequest = next
        val labelText = if (next.isBatchMode) {
            "Closing apps..."
        } else {
            "Closing ${resolveAppLabel(next.packageName)}..."
        }
        showOrUpdateOpaqueCurtain(labelText)

        if (ForceStopQueue.openAppInfo(this, next.packageName)) {
            transitionTo(Step.WAITING_APP_INFO)
            handler.postDelayed(hydrationRetryRunnable, HYDRATION_DEBOUNCE_MS)
        } else {
            processNextRequest()
        }
    }

    private fun transitionTo(step: Step) {
        currentStep = step
        stepEnteredAtMs = System.currentTimeMillis()
        handler.removeCallbacks(watchdogRunnable)
        handler.postDelayed(watchdogRunnable, STEP_TIMEOUT_MS)
    }

    private fun finishCurrentAndAdvance(issueBack: Boolean) {
        handler.removeCallbacks(watchdogRunnable)
        handler.removeCallbacks(hydrationRetryRunnable)
        currentStep = Step.NAVIGATING_BACK

        if (issueBack) {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
        activeRequest = null

        if (ForceStopQueue.hasMorePending()) {
            handler.postDelayed({
                try {
                    processNextRequest()
                } catch (e: Throwable) {
                    Log.e(TAG, "Error advancing to next Force-Stop app", e)
                    forceCleanupAll(clearQueue = true)
                }
            }, NEXT_APP_HANDOFF_MS)
        } else {
            processNextRequest()
        }
    }

    private fun findSettingsRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() in SETTINGS_PACKAGES) {
            return active
        }
        val windowList = windows ?: return active
        for (w in windowList) {
            val root = w.root ?: continue
            if (root.packageName?.toString() in SETTINGS_PACKAGES) {
                return root
            }
        }
        return active
    }

    private fun showOrUpdateOpaqueCurtain(labelText: String) {
        val wm = windowManager ?: (getSystemService(WINDOW_SERVICE) as? WindowManager)?.also {
            windowManager = it
        } ?: return

        isDissolvingCurtain = false

        val existing = curtainOverlayView
        if (existing != null) {
            existing.animate().cancel()
            existing.alpha = 1.0f
            curtainPillView?.animate()?.cancel()
            curtainPillView?.alpha = 1.0f
            curtainLabelView?.text = labelText
            return
        }

        try {
            // 100% opaque dark-luminous frosted radial gradient (zero Settings bleed-through, zero Bitmap)
            val backdropGradient = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    0xFF2B243E.toInt(),
                    0xFF1D1B2C.toInt(),
                    0xFF0E0D15.toInt()
                )
            ).apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = 1100f
                setGradientCenter(0.52f, 0.46f)
            }

            val container = FrameLayout(this).apply {
                background = backdropGradient
                alpha = 1.0f
            }

            val pillBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(54, 255, 255, 255))
                setStroke(dp(1f).toInt().coerceAtLeast(1), Color.argb(110, 255, 255, 255))
            }

            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg
                val hPad = dp(24f).toInt()
                val vPad = dp(13f).toInt()
                setPadding(hPad, vPad, hPad, vPad)
                elevation = dp(12f)
            }
            curtainPillView = pill

            val spinner = ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
                isIndeterminate = true
                indeterminateDrawable?.setTint(Color.WHITE)
                val size = dp(18f).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginEnd = dp(12f).toInt()
                }
            }

            val label = TextView(this).apply {
                text = labelText
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            }
            curtainLabelView = label

            pill.addView(spinner)
            pill.addView(label)

            val pillParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            container.addView(pill, pillParams)

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )

            wm.addView(container, lp)
            curtainOverlayView = container
        } catch (e: Throwable) {
            Log.e(TAG, "Error showing Force-Stop curtain", e)
            removeCurtainImmediately()
        }
    }

    private fun dissolveAndRemoveCurtain() {
        val overlay = curtainOverlayView ?: return
        if (isDissolvingCurtain) return
        isDissolvingCurtain = true

        try {
            overlay.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            curtainPillView?.animate()
                ?.alpha(0f)
                ?.setDuration(140L)
                ?.setInterpolator(DecelerateInterpolator())
                ?.start()

            overlay.animate()
                .alpha(0f)
                .setDuration(CURTAIN_FADE_DURATION_MS)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    removeCurtainImmediately()
                }
                .start()
        } catch (e: Throwable) {
            Log.e(TAG, "Error dissolving Force-Stop curtain", e)
            removeCurtainImmediately()
        }
    }

    private fun removeCurtainImmediately() {
        isDissolvingCurtain = false
        val view = curtainOverlayView
        curtainOverlayView = null
        curtainPillView = null
        curtainLabelView = null

        if (view != null) {
            try {
                view.animate().cancel()
                view.visibility = View.GONE
                view.background = null
                view.setLayerType(View.LAYER_TYPE_NONE, null)
                if (view.isAttachedToWindow) {
                    try {
                        windowManager?.removeViewImmediate(view)
                    } catch (_: Throwable) {
                        runCatching { windowManager?.removeView(view) }
                    }
                }
            } catch (_: Throwable) {
                runCatching { windowManager?.removeView(view) }
            }
        }
    }

    private fun forceCleanupAll(clearQueue: Boolean) {
        try {
            handler.removeCallbacksAndMessages(null)
            currentStep = Step.IDLE
            activeRequest = null
            if (clearQueue) {
                ForceStopQueue.clearAll()
            } else {
                ForceStopQueue.markIdle()
            }
        } finally {
            removeCurtainImmediately()
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, PackageManager.MATCH_ALL)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
    }

    private fun dp(value: Float): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value,
            resources.displayMetrics
        )
    }

    private fun findForceStopNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        for (id in FORCE_STOP_VIEW_IDS) {
            val byId = root.findAccessibilityNodeInfosByViewId(id)
            if (!byId.isNullOrEmpty()) {
                return byId.first()
            }
        }
        for (label in FORCE_STOP_TEXTS) {
            val matches = root.findAccessibilityNodeInfosByText(label)
            val exact = matches?.firstOrNull { node ->
                node.text?.toString()?.trim()?.equals(label, ignoreCase = true) == true
            }
            if (exact != null) return exact
        }
        return null
    }

    private fun findConfirmDialogButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val button1 = root.findAccessibilityNodeInfosByViewId("android:id/button1")
        if (!button1.isNullOrEmpty()) {
            return button1.first()
        }

        for (okLabel in CONFIRM_OK_TEXTS) {
            val matches = root.findAccessibilityNodeInfosByText(okLabel)
            val exact = matches?.firstOrNull { node ->
                node.text?.toString()?.trim()?.equals(okLabel, ignoreCase = true) == true
            }
            if (exact != null) return exact
        }

        val isConfirmPromptVisible = CONFIRM_PROMPT_SNIPPETS.any { snippet ->
            !root.findAccessibilityNodeInfosByText(snippet).isNullOrEmpty()
        }
        if (isConfirmPromptVisible) {
            val matches = root.findAccessibilityNodeInfosByText("Force stop")
            val dialogAction = matches?.lastOrNull { node ->
                node.text?.toString()?.trim()?.equals("Force stop", ignoreCase = true) == true &&
                    findClickableAncestorOrSelf(node)?.isEnabled == true
            }
            if (dialogAction != null) return dialogAction
        }

        return null
    }

    private fun findClickableAncestorOrSelf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 5) {
            if (current.isClickable) return current
            current = current.parent
            depth++
        }
        return node
    }

    companion object {
        private const val TAG = "TVSwitcher"
        private const val STEP_TIMEOUT_MS = 1800L
        private const val HYDRATION_DEBOUNCE_MS = 100L
        private const val NEXT_APP_HANDOFF_MS = 50L
        private const val CURTAIN_FADE_DURATION_MS = 220L

        @Volatile
        private var activeServiceRef: WeakReference<ForceStopAccessibilityService>? = null

        fun isConnected(): Boolean =
            activeServiceRef?.get() != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R

        /**
         * Captures the current screen behind TV Switcher on API 30+ when cross-window
         * blur is unavailable. Safe no-op returning null if the service isn't connected.
         */
        fun captureScreenSnapshot(onResult: (Bitmap?) -> Unit) {
            val service = activeServiceRef?.get()
            if (service == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                onResult(null)
                return
            }
            try {
                service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hwBuffer = screenshot.hardwareBuffer
                            val bitmap = try {
                                val wrapped = Bitmap.wrapHardwareBuffer(hwBuffer, screenshot.colorSpace)
                                wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                            } catch (e: Throwable) {
                                Log.e(TAG, "Failed wrapping screenshot buffer", e)
                                null
                            } finally {
                                runCatching { hwBuffer.close() }
                            }
                            onResult(bitmap)
                        }

                        override fun onFailure(errorCode: Int) {
                            Log.w(TAG, "takeScreenshot failed with errorCode=$errorCode")
                            onResult(null)
                        }
                    }
                )
            } catch (e: Throwable) {
                Log.e(TAG, "Error requesting screenshot", e)
                onResult(null)
            }
        }

        private val SETTINGS_PACKAGES = setOf(
            "com.android.tv.settings",
            "com.android.settings"
        )

        private val FORCE_STOP_VIEW_IDS = listOf(
            "com.android.settings:id/force_stop_button",
            "com.android.tv.settings:id/force_stop_button"
        )

        private val FORCE_STOP_TEXTS = listOf(
            "Force stop",
            "Force Stop"
        )

        private val CONFIRM_OK_TEXTS = listOf(
            "OK",
            "Confirm"
        )

        private val CONFIRM_PROMPT_SNIPPETS = listOf(
            "misbehave",
            "Force stop?",
            "If you force stop"
        )
    }
}
