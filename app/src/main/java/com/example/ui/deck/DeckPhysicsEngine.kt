package com.example.ui.deck

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.data.RecentAppItem
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

object DeckTiming {
    const val LONG_PRESS_THRESHOLD_MS = 450L
    const val DOUBLE_DOWN_WINDOW_MS = 450L

    // Critically-damped silky Apple tvOS glide for normal navigation (zero wobble/overshoot)
    const val NAV_STIFFNESS = 0.145f
    const val NAV_DAMPING = 0.44f

    // Livelier elastic spring engaged STRICTLY on sudden mid-motion direction reversal
    const val REVERSAL_STIFFNESS = 0.16f
    const val REVERSAL_DAMPING = 0.68f

    // Opening entry, Back dismiss, & Clear All timing constants (exact parity with prototype)
    const val ENTRY_BLUR_DURATION_MS = 250L
    const val DISMISS_BLUR_DELAY_MS = 170L
    const val DISMISS_BLUR_DURATION_MS = 240L
    const val ENTRY_CARD_STAGGER_MS = 40L
    const val ENTRY_CHROME_DELAY_MS = 190L
    const val CLEAR_ALL_STAGGER_MS = 55L
    const val CLEAR_ALL_CARD_DURATION_MS = 380L
    const val CLEAR_ALL_MIDWAY_MS = 190L
    const val EXIT_BLUR_DURATION_MS = 260L
}

enum class StagePhase { ENTER, DISMISS }

class SpringChannel(
    var value: Float,
    var target: Float = value,
    var velocity: Float = 0f
) {
    fun snap(newValue: Float) {
        value = newValue
        target = newValue
        velocity = 0f
    }

    fun step(dtScale: Float, stiffness: Float, damping: Float): Boolean {
        val force = (target - value) * stiffness
        velocity = (velocity + force * dtScale) * damping.toDouble().pow(dtScale.toDouble()).toFloat()
        value += velocity * dtScale
        if (abs(target - value) < 0.0008f && abs(velocity) < 0.0012f) {
            value = target
            velocity = 0f
            return false
        }
        return true
    }
}

@Stable
class CardPhysicsSlot(
    val item: RecentAppItem,
    initialOffset: Float,
    animateEntry: Boolean,
    entryDelayMs: Long
) {
    val offsetSpring = SpringChannel(initialOffset)
    val pressSpring = SpringChannel(1f)
    val iconSpring = SpringChannel(1f)
    val entryYSpring = SpringChannel(if (animateEntry) 120f else 0f, target = 0f)
    val entryScaleSpring = SpringChannel(if (animateEntry) 0.92f else 1f, target = 1f)
    val entryOpacitySpring = SpringChannel(if (animateEntry) 0f else 1f, target = 1f)

    var stagePhase: StagePhase = StagePhase.ENTER
    var stageDelayMs: Long = entryDelayMs

    // Render properties read inside Modifier.graphicsLayer (zero recomposition per frame)
    var renderX by mutableFloatStateOf(0f)
    var renderY by mutableFloatStateOf(0f)
    var renderScaleX by mutableFloatStateOf(1f)
    var renderScaleY by mutableFloatStateOf(1f)
    var renderRotationZ by mutableFloatStateOf(0f)
    var renderOpacity by mutableFloatStateOf(if (animateEntry) 0f else 1f)
    var renderBrightness by mutableFloatStateOf(1f)
    var renderCardPressScale by mutableFloatStateOf(1f)
    var renderLogoScale by mutableFloatStateOf(1f)
    var renderZIndex by mutableFloatStateOf(100f)
}

@Stable
class ClosingCardSlot(
    val item: RecentAppItem,
    val startTimeMs: Long,
    val delayMs: Long,
    val durationMs: Long,
    val startX: Float,
    val startScale: Float,
    val startOpacity: Float,
    val zIndex: Float
) {
    var renderX by mutableFloatStateOf(startX)
    var renderY by mutableFloatStateOf(0f)
    var renderScale by mutableFloatStateOf(startScale)
    var renderOpacity by mutableFloatStateOf(startOpacity)
}

data class SymmetricalPose(
    val x: Float,
    val scale: Float,
    val opacity: Float,
    val brightness: Float
)

@Stable
class DeckPhysicsEngine {

    val cardSlots = mutableStateListOf<CardPhysicsSlot>()
    val closingSlots = mutableStateListOf<ClosingCardSlot>()

    var activeIndex by mutableIntStateOf(-1)
    var isAnimatingBatch by mutableStateOf(false)
    var isLaunching by mutableStateOf(false)
    var chromeVisible by mutableStateOf(false)
    var showEmptyState by mutableStateOf(false)

    // Render state for container & global elements
    var backdropAlpha by mutableFloatStateOf(0f)
    var nudgeOffsetX by mutableFloatStateOf(0f)
    var trashX by mutableFloatStateOf(-400f)
    var trashY by mutableFloatStateOf(0f)
    var trashOpacity by mutableFloatStateOf(1f)
    var trashScale by mutableFloatStateOf(1f)
    var animatedRamUsedGb by mutableFloatStateOf(0f)

    // Viewport metrics updated from BoxWithConstraints
    var viewportWidthPx: Float = 1920f
    var viewportHeightPx: Float = 1080f
    var densityScale: Float = 2f
    var cardWidthPx: Float = 690f
    var cardHeightPx: Float = 420f

    // Internal springs
    private val trashShiftSpring = SpringChannel(0f)
    private val trashXSpring = SpringChannel(-400f)
    private val trashScaleSpring = SpringChannel(1f)
    private val trashEntryYSpring = SpringChannel(0f)
    private val trashEntryOpacitySpring = SpringChannel(1f)
    private var trashExitActive = false
    private var trashExitStartMs = 0L
    private var trashExitDurationMs = 240L
    private var trashExitStartX = 0f

    private val nudgeSpring = SpringChannel(0f)
    private val ramSpring = SpringChannel(0f)
    private val reversalWobbleSpring = SpringChannel(0f)

    // Backdrop animation channel
    private var backdropAnimActive = false
    private var backdropFrom = 0f
    private var backdropTo = 1f
    private var backdropStartMs = 0L
    private var backdropDurationMs = DeckTiming.ENTRY_BLUR_DURATION_MS

    // Motion & reversal tracking
    private var lastMoveDirection = 0
    private var lastMoveTimeMs = 0L
    private var reversalModeActive = false
    private var stageTransitionStartMs = 0L
    private var lastFrameNanos = 0L

    // Press anticipation tracking
    var pressActive = false
        private set
    var pressStartMs = 0L
        private set
    var pressIndex = -1
        private set

    fun updateViewport(widthPx: Float, heightPx: Float, density: Float) {
        if (widthPx <= 0f || heightPx <= 0f) return
        viewportWidthPx = widthPx
        viewportHeightPx = heightPx
        densityScale = density

        val minCard = 320f * density
        val maxCard = 520f * density
        cardWidthPx = (widthPx * 0.36f).coerceIn(minCard, maxCard)
        cardHeightPx = cardWidthPx * (9f / 16f)
    }

    fun startOpeningEntry(
        items: List<RecentAppItem>,
        initialFocusIndex: Int,
        ramUsedGb: Float,
        nowMs: Long
    ) {
        cancelPressAnticipation()
        isAnimatingBatch = false
        isLaunching = false
        lastMoveDirection = 0
        lastMoveTimeMs = 0L
        reversalModeActive = false
        reversalWobbleSpring.snap(0f)
        trashExitActive = false

        activeIndex = if (items.isEmpty()) -1 else initialFocusIndex.coerceIn(0, items.lastIndex)
        showEmptyState = items.isEmpty()

        stageTransitionStartMs = nowMs
        closingSlots.clear()
        cardSlots.clear()

        items.forEachIndexed { idx, item ->
            cardSlots.add(
                CardPhysicsSlot(
                    item = item,
                    initialOffset = (idx - activeIndex).toFloat(),
                    animateEntry = true,
                    entryDelayMs = idx * DeckTiming.ENTRY_CARD_STAGGER_MS
                )
            )
        }

        ramSpring.snap(ramUsedGb)
        animatedRamUsedGb = ramUsedGb

        if (activeIndex == -1 && items.isNotEmpty()) {
            val gap = max(26f * densityScale, cardWidthPx * 0.056f)
            val firstRightX = cardWidthPx * 0.98f + gap
            val desiredNextX = (32f + 36f) * densityScale + (cardWidthPx * 0.96f) / 2f
            trashShiftSpring.snap(desiredNextX - firstRightX)
        } else {
            trashShiftSpring.snap(0f)
        }

        if (items.isNotEmpty()) {
            val firstPose = computeSymmetricalPose(
                offset = (0 - activeIndex).toFloat(),
                trashShiftX = trashShiftSpring.value,
                cardW = cardWidthPx
            )
            val firstLeftEdge = firstPose.x - (cardWidthPx * firstPose.scale) / 2f
            val initTrashX = max(
                -viewportWidthPx / 2f + 56f * densityScale,
                firstLeftEdge - (32f + 36f) * densityScale
            )
            trashXSpring.snap(initTrashX)
            trashX = initTrashX
        }

        trashScaleSpring.snap(if (activeIndex == -1) 1.10f else 1f)
        trashEntryYSpring.value = 120f
        trashEntryYSpring.target = 0f
        trashEntryYSpring.velocity = 0f
        trashEntryOpacitySpring.value = 0f
        trashEntryOpacitySpring.target = 1f
        trashEntryOpacitySpring.velocity = 0f

        backdropAlpha = 0f
        animateBackdropTo(1f, DeckTiming.ENTRY_BLUR_DURATION_MS, nowMs)
        stepFrame(nowMs, dtScale = 1f)
    }

    fun updateRamTarget(newUsedGb: Float) {
        ramSpring.snap(newUsedGb)
        animatedRamUsedGb = newUsedGb
    }

    fun handleDirectionalMove(newDirection: Int, targetIndex: Int, nowMs: Long) {
        val velAbs = getActiveMotionVelocityAbs()
        val activelyMoving = velAbs > 0.08f ||
            (lastMoveDirection != 0 && nowMs - lastMoveTimeMs < 350L && velAbs > 0.008f)

        val isReversal = lastMoveDirection != 0 &&
            newDirection != lastMoveDirection &&
            activelyMoving

        if (isReversal) {
            reversalModeActive = true
            reversalWobbleSpring.velocity +=
                newDirection * min(1.05f, max(0.58f, velAbs * 5.6f))
        } else {
            reversalModeActive = false
            reversalWobbleSpring.snap(0f)
        }

        lastMoveDirection = newDirection
        lastMoveTimeMs = nowMs
        activeIndex = targetIndex
    }

    fun triggerEdgeBounce(direction: Int) {
        nudgeSpring.velocity += direction * 24f * densityScale
    }

    fun startPressAnticipation(idx: Int, nowMs: Long) {
        if (idx !in cardSlots.indices || isAnimatingBatch || isLaunching) return
        cancelPressAnticipation()
        pressActive = true
        pressIndex = idx
        pressStartMs = nowMs
        cardSlots[idx].pressSpring.target = 0.90f
    }

    fun cancelPressAnticipation() {
        if (!pressActive) return
        if (pressIndex in cardSlots.indices) {
            cardSlots[pressIndex].pressSpring.target = 1.0f
        }
        pressActive = false
        pressIndex = -1
    }

    fun triggerQuickLaunchBounce(idx: Int) {
        if (idx !in cardSlots.indices) return
        isLaunching = true
        val slot = cardSlots[idx]
        slot.pressSpring.value = 0.91f
        slot.pressSpring.velocity = 0.085f
        slot.pressSpring.target = 1.06f

        slot.iconSpring.value = 0.86f
        slot.iconSpring.velocity = 0.14f
        slot.iconSpring.target = 1.0f
    }

    fun closeSingleCard(idx: Int, nowMs: Long): RecentAppItem? {
        if (idx !in cardSlots.indices || isAnimatingBatch || isLaunching) return null
        cancelPressAnticipation()

        val slot = cardSlots.removeAt(idx)
        val pose = computeSymmetricalPose(
            offset = slot.offsetSpring.value,
            trashShiftX = trashShiftSpring.value,
            cardW = cardWidthPx
        )

        closingSlots.add(
            ClosingCardSlot(
                item = slot.item,
                startTimeMs = nowMs,
                delayMs = 0L,
                durationMs = 360L,
                startX = pose.x,
                startScale = pose.scale,
                startOpacity = pose.opacity,
                zIndex = 130f
            )
        )

        if (cardSlots.isEmpty()) {
            activeIndex = -1
            showEmptyState = true
        } else if (activeIndex >= cardSlots.size) {
            activeIndex = cardSlots.lastIndex
        }

        return slot.item
    }

    fun startClearAllWave(nowMs: Long): Pair<List<RecentAppItem>, Long> {
        cancelPressAnticipation()
        isAnimatingBatch = true
        val removed = cardSlots.map { it.item }
        val waveCount = cardSlots.size

        cardSlots.forEachIndexed { i, slot ->
            val pose = computeSymmetricalPose(
                offset = slot.offsetSpring.value,
                trashShiftX = trashShiftSpring.value,
                cardW = cardWidthPx
            )
            closingSlots.add(
                ClosingCardSlot(
                    item = slot.item,
                    startTimeMs = nowMs,
                    delayMs = i * DeckTiming.CLEAR_ALL_STAGGER_MS,
                    durationMs = DeckTiming.CLEAR_ALL_CARD_DURATION_MS,
                    startX = pose.x,
                    startScale = pose.scale,
                    startOpacity = pose.opacity,
                    zIndex = (130 - i).toFloat()
                )
            )
        }

        trashExitActive = true
        trashExitStartMs = nowMs
        trashExitDurationMs = 240L
        trashExitStartX = if (activeIndex == -1) 0f else -viewportWidthPx * 0.30f

        cardSlots.clear()
        activeIndex = -1

        val totalMs = max(
            DeckTiming.CLEAR_ALL_CARD_DURATION_MS + max(0, waveCount - 1) * DeckTiming.CLEAR_ALL_STAGGER_MS,
            DeckTiming.CLEAR_ALL_MIDWAY_MS + DeckTiming.EXIT_BLUR_DURATION_MS
        ) + 20L

        return removed to totalMs
    }

    fun beginBackdropDissipation(durationMs: Long, nowMs: Long) {
        animateBackdropTo(0f, durationMs, nowMs)
    }

    fun startReverseDismiss(nowMs: Long): Long {
        cancelPressAnticipation()
        isAnimatingBatch = true
        chromeVisible = false
        stageTransitionStartMs = nowMs

        trashEntryYSpring.target = 120f
        trashEntryOpacitySpring.target = 0f

        cardSlots.forEachIndexed { idx, slot ->
            slot.stagePhase = StagePhase.DISMISS
            slot.stageDelayMs = idx * DeckTiming.ENTRY_CARD_STAGGER_MS
            slot.entryYSpring.target = 120f
            slot.entryScaleSpring.target = 0.92f
            slot.entryOpacitySpring.target = 0f
        }

        return max(
            DeckTiming.DISMISS_BLUR_DELAY_MS + DeckTiming.DISMISS_BLUR_DURATION_MS,
            max(0, cardSlots.size - 1) * DeckTiming.ENTRY_CARD_STAGGER_MS + 320L
        )
    }

    fun computeSymmetricalPose(
        offset: Float,
        trashShiftX: Float,
        cardW: Float
    ): SymmetricalPose {
        if (offset < 0f) {
            val leftStep = cardW * 0.21f
            val scale = max(0.76f, 1f + offset * 0.06f)
            // Keep exact 0.25 floor for the 3-4 visible stack cards, then gracefully fade out
            // deeper cards when 10–20+ apps are open so far-left cards don't clutter Trash.
            val baseOpacity = max(0.25f, 1f + offset * 0.22f)
            val opacity = if (offset < -3.5f) {
                val tailFade = ((offset + 5.5f) / 2.0f).coerceIn(0f, 1f)
                baseOpacity * tailFade
            } else {
                baseOpacity
            }
            val brightness = max(0.55f, 1f + offset * 0.20f)
            return SymmetricalPose(
                x = offset * leftStep + trashShiftX,
                scale = scale,
                opacity = opacity,
                brightness = brightness
            )
        }

        val gap = max(26f * densityScale, cardW * 0.056f)
        val firstRightX = cardW * 0.98f + gap
        val rightStep = cardW * 0.96f + gap
        val x = (if (offset <= 1f) offset * firstRightX else firstRightX + (offset - 1f) * rightStep) + trashShiftX

        val t = min(1f, offset)
        val scale = 1f - t * 0.04f
        val opacity = 1f - t * 0.08f
        val brightness = 1f - t * 0.05f

        return SymmetricalPose(
            x = x,
            scale = scale,
            opacity = opacity,
            brightness = brightness
        )
    }

    fun advanceFrame(frameTimeNanos: Long, wallNowMs: Long) {
        val rawDt = if (lastFrameNanos == 0L) {
            0.016f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.036f)
        }
        lastFrameNanos = frameTimeNanos
        stepFrame(wallNowMs, rawDt * 60f)
    }

    private fun stepFrame(nowMs: Long, dtScale: Float) {
        // 0. Smooth backdrop progression
        if (backdropAnimActive) {
            val t = ((nowMs - backdropStartMs).toFloat() / backdropDurationMs.toFloat()).coerceIn(0f, 1f)
            val eased = 1f - (1f - t).pow(3)
            backdropAlpha = backdropFrom + (backdropTo - backdropFrom) * eased
            if (t >= 1f) {
                backdropAlpha = backdropTo
                backdropAnimActive = false
            }
        }

        // 1. Trash shift & focus scale springs
        if (activeIndex == -1 && cardSlots.isNotEmpty()) {
            val gap = max(26f * densityScale, cardWidthPx * 0.056f)
            val firstRightX = cardWidthPx * 0.98f + gap
            val desiredNextX = (32f + 36f) * densityScale + (cardWidthPx * 0.96f) / 2f
            trashShiftSpring.target = desiredNextX - firstRightX
        } else {
            trashShiftSpring.target = 0f
        }
        trashShiftSpring.step(dtScale, DeckTiming.NAV_STIFFNESS, DeckTiming.NAV_DAMPING)

        trashScaleSpring.target = if (activeIndex == -1) 1.10f else 1f
        trashScaleSpring.step(dtScale, 0.18f, 0.48f)
        trashScale = trashScaleSpring.value

        trashEntryYSpring.step(dtScale, 0.145f, 0.48f)
        trashEntryOpacitySpring.step(dtScale, 0.24f, 0.46f)

        // 2. Clean horizontal edge bound nudge
        nudgeSpring.step(dtScale, 0.18f, 0.54f)
        nudgeOffsetX = nudgeSpring.value

        // 3. Reversal-only water-balloon wobble spring
        reversalWobbleSpring.step(dtScale, 0.18f, 0.72f)

        // 4. RAM pill spring
        ramSpring.step(dtScale, 0.12f, 0.76f)
        animatedRamUsedGb = ramSpring.value

        // 5. Per-card stack springs + staggered entry/dismiss + reversal-only bounce
        var leftmostEdgeX = -cardWidthPx / 2f
        var anyCardMoving = false
        val navStiff = if (reversalModeActive) DeckTiming.REVERSAL_STIFFNESS else DeckTiming.NAV_STIFFNESS
        val navDamp = if (reversalModeActive) DeckTiming.REVERSAL_DAMPING else DeckTiming.NAV_DAMPING

        val wobbleMag = if (reversalModeActive) abs(reversalWobbleSpring.value) else 0f
        val stretchX = 1f + min(0.055f, wobbleMag * 0.055f)
        val squashY = 1f / sqrt(stretchX)
        val tiltDeg = if (reversalModeActive) (reversalWobbleSpring.value * 1.2f).coerceIn(-1.2f, 1.2f) else 0f

        for (idx in cardSlots.indices) {
            val slot = cardSlots[idx]
            slot.offsetSpring.target = (idx - activeIndex).toFloat()
            if (slot.offsetSpring.step(dtScale, navStiff, navDamp)) {
                anyCardMoving = true
            }
            slot.pressSpring.step(dtScale, 0.22f, 0.48f)
            slot.iconSpring.step(dtScale, 0.24f, 0.62f)

            val stageElapsed = nowMs - stageTransitionStartMs - slot.stageDelayMs
            if (stageElapsed >= 0L) {
                slot.entryYSpring.step(dtScale, 0.145f, 0.48f)
                slot.entryScaleSpring.step(dtScale, 0.145f, 0.48f)
                val opStiff = if (slot.stagePhase == StagePhase.DISMISS) 0.18f else 0.34f
                val opDamp = if (slot.stagePhase == StagePhase.DISMISS) 0.48f else 0.42f
                slot.entryOpacitySpring.step(dtScale, opStiff, opDamp)
            }

            val pose = computeSymmetricalPose(slot.offsetSpring.value, trashShiftSpring.value, cardWidthPx)
            if (idx == 0) {
                leftmostEdgeX = pose.x - (cardWidthPx * pose.scale) / 2f
            }

            slot.renderX = pose.x
            slot.renderY = slot.entryYSpring.value * densityScale
            slot.renderScaleX = pose.scale * slot.entryScaleSpring.value * stretchX
            slot.renderScaleY = pose.scale * slot.entryScaleSpring.value * squashY
            slot.renderRotationZ = tiltDeg * 0.7f
            slot.renderOpacity = (pose.opacity * slot.entryOpacitySpring.value).coerceIn(0f, 1f)
            slot.renderBrightness = pose.brightness
            slot.renderCardPressScale = slot.pressSpring.value
            slot.renderLogoScale = slot.iconSpring.value
            slot.renderZIndex = 100f + idx
        }

        if (!anyCardMoving) {
            lastMoveDirection = 0
            reversalModeActive = false
            reversalWobbleSpring.snap(0f)
        }

        // 6. Closing cards upward wave glide & fade
        for (i in closingSlots.indices.reversed()) {
            val c = closingSlots[i]
            val elapsed = nowMs - c.startTimeMs - c.delayMs
            if (elapsed < 0L) continue

            val t = (elapsed.toFloat() / c.durationMs.toFloat()).coerceIn(0f, 1f)
            val liftEase = t * t * (0.45f + 0.55f * t)
            c.renderX = c.startX
            c.renderY = -viewportHeightPx * 1.1f * liftEase
            c.renderScale = c.startScale * (1f - 0.08f * t)
            val fadeT = ((t - 0.14f) / 0.86f).coerceAtLeast(0f)
            c.renderOpacity = (c.startOpacity * (1f - fadeT)).coerceAtLeast(0f)

            if (t >= 1f) {
                closingSlots.removeAt(i)
            }
        }

        // 7. Far-left circular Trash / Clear All positioning
        if (trashExitActive) {
            val t = ((nowMs - trashExitStartMs).toFloat() / trashExitDurationMs.toFloat()).coerceIn(0f, 1f)
            val easeOut = 1f - (1f - t).pow(3)
            trashX = trashExitStartX
            trashY = -36f * densityScale * easeOut
            trashOpacity = (1f - t * 1.35f).coerceAtLeast(0f)
            if (t >= 1f) {
                trashExitActive = false
            }
        } else if (cardSlots.isEmpty()) {
            trashOpacity = 0f
        } else {
            val targetTrashX = max(
                -viewportWidthPx / 2f + 56f * densityScale,
                leftmostEdgeX - (32f + 36f) * densityScale
            )
            trashXSpring.target = targetTrashX
            trashXSpring.step(dtScale, 0.16f, 0.48f)
            val maxAllowedTrashX = leftmostEdgeX - (32f + 36f) * densityScale
            if (activeIndex != -1 && trashXSpring.value > maxAllowedTrashX) {
                trashXSpring.value = maxAllowedTrashX
                if (trashXSpring.velocity > 0f) trashXSpring.velocity = 0f
            }
            trashX = trashXSpring.value
            trashY = trashEntryYSpring.value * densityScale
            trashOpacity = trashEntryOpacitySpring.value.coerceIn(0f, 1f)
        }
    }

    private fun animateBackdropTo(toValue: Float, durationMs: Long, nowMs: Long) {
        backdropFrom = backdropAlpha
        backdropTo = toValue
        backdropStartMs = nowMs
        backdropDurationMs = max(16L, durationMs)
        backdropAnimActive = true
    }

    private fun getActiveMotionVelocityAbs(): Float {
        var maxVel = 0f
        for (i in cardSlots.indices) {
            val v = abs(cardSlots[i].offsetSpring.velocity)
            if (v > maxVel) maxVel = v
        }
        return maxVel
    }
}
