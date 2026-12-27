package com.example.ui

import android.os.SystemClock
import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.example.R
import com.example.data.RecentAppItem
import com.example.ui.components.FrostedBackdropLayer
import com.example.ui.components.StaggeredLetterReveal
import com.example.ui.deck.CardPhysicsSlot
import com.example.ui.deck.ClosingCardSlot
import com.example.ui.deck.DeckPhysicsEngine
import com.example.ui.deck.DeckTiming
import com.example.ui.theme.EmeraldCheck
import com.example.ui.theme.EmeraldGlow
import java.util.Locale

private val TvSpringEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
fun SwitcherScreen(
    uiState: SwitcherUiState,
    physics: DeckPhysicsEngine,
    onDpadLeft: () -> Unit,
    onDpadRight: () -> Unit,
    onDpadUp: () -> Unit,
    onDpadDown: () -> Unit,
    onSelectDown: () -> Unit,
    onSelectUp: () -> Unit,
    onBack: () -> Unit,
    onCardClick: (Int) -> Unit,
    onTrashClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)

    // 60/120fps physics ticker synced to display VSync
    LaunchedEffect(physics) {
        while (true) {
            withFrameNanos { frameNanos ->
                physics.advanceFrame(frameNanos, SystemClock.uptimeMillis())
            }
        }
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val chromeBudgetMs = 1500 - DeckTiming.ENTRY_CHROME_DELAY_MS.toInt()
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { keyEvent ->
                val native = keyEvent.nativeKeyEvent
                when (native.keyCode) {
                    AndroidKeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (keyEvent.type == KeyEventType.KeyDown) onDpadLeft()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (keyEvent.type == KeyEventType.KeyDown) onDpadRight()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_UP -> {
                        if (keyEvent.type == KeyEventType.KeyDown) onDpadUp()
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (keyEvent.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                            onDpadDown()
                        }
                        true
                    }
                    AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                    AndroidKeyEvent.KEYCODE_ENTER,
                    AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> {
                        if (keyEvent.type == KeyEventType.KeyDown && native.repeatCount == 0) {
                            onSelectDown()
                        } else if (keyEvent.type == KeyEventType.KeyUp) {
                            onSelectUp()
                        }
                        true
                    }
                    AndroidKeyEvent.KEYCODE_BACK,
                    AndroidKeyEvent.KEYCODE_ESCAPE -> {
                        if (keyEvent.type == KeyEventType.KeyDown) onBack()
                        true
                    }
                    else -> false
                }
            }
            .focusable()
    ) {
        val viewportWidthPx = with(density) { maxWidth.toPx() }
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        LaunchedEffect(viewportWidthPx, viewportHeightPx, density.density) {
            physics.updateViewport(viewportWidthPx, viewportHeightPx, density.density)
        }

        // 1. Hardware-accelerated luminous frosted glass backdrop
        val effectiveBackdropAlpha = if (physics.showEmptyState && physics.cardSlots.isEmpty()) {
            0.90f
        } else {
            physics.backdropAlpha.coerceIn(0f, 1f)
        }
        FrostedBackdropLayer(
            accentTop = uiState.backdropAccentTop,
            accentBottom = uiState.backdropAccentBottom,
            backdropAlpha = effectiveBackdropAlpha
        )

        // 2. Main overlay padding matching HTML prototype: 44dp top, 68dp sides, 36dp bottom
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 68.dp, end = 68.dp, top = 44.dp, bottom = 36.dp)
        ) {
            // Header: Staggered "Recent Apps" + Glassy RAM Pill
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .zIndex(140f)
            ) {
                StaggeredLetterReveal(
                    text = stringResource(R.string.title_recent_apps),
                    visible = physics.chromeVisible,
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White.copy(alpha = 0.94f),
                    maxSpanMs = chromeBudgetMs,
                    charDurationMs = 420
                )

                RamCapsulePill(
                    usedGb = physics.animatedRamUsedGb,
                    totalGb = uiState.ramSnapshot.totalGb,
                    visible = physics.chromeVisible
                )
            }

            // Deck Stage (full-bleed horizontal overflow across edges)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                // Nudge Layer for edge bounce & deck stack
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = physics.nudgeOffsetX
                        }
                ) {
                    // Far-Left Circular Frosted Trash / Clear All Button
                    TrashClearAllSlot(
                        physics = physics,
                        isFocused = physics.activeIndex == -1 && physics.cardSlots.isNotEmpty(),
                        onClick = onTrashClick
                    )

                    // Active Stacked App Cards
                    val cardWidthDp = with(density) { physics.cardWidthPx.toDp() }
                    val cardHeightDp = with(density) { physics.cardHeightPx.toDp() }

                    physics.cardSlots.forEachIndexed { idx, slot ->
                        StackedAppCardSlot(
                            slot = slot,
                            isFocused = idx == physics.activeIndex,
                            cardWidthDp = cardWidthDp,
                            cardHeightDp = cardHeightDp,
                            onClick = { onCardClick(idx) }
                        )
                    }

                    // Upward-gliding Closing Cards (single close & Clear All exit wave)
                    physics.closingSlots.forEach { closingSlot ->
                        ClosingAppCardView(
                            slot = closingSlot,
                            cardWidthDp = cardWidthDp,
                            cardHeightDp = cardHeightDp
                        )
                    }
                }

                // Minimalist "No Recent Apps" Empty State
                EmptyStateOverlay(
                    visible = physics.showEmptyState && physics.cardSlots.isEmpty(),
                    freedGb = uiState.freedGb,
                    idleGb = uiState.ramSnapshot.usedGb,
                    onCloseClick = onBack
                )
            }

            // Footer Hint
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .zIndex(140f)
            ) {
                StaggeredLetterReveal(
                    text = stringResource(R.string.footer_hint_close),
                    visible = physics.chromeVisible && physics.cardSlots.isNotEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.68f),
                    maxSpanMs = chromeBudgetMs,
                    charDurationMs = 380
                )
            }
        }

        // Transient Launch / Protected Toast
        AnimatedVisibility(
            visible = uiState.toastMessage != null,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 84.dp)
                .zIndex(160f)
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                color = Color.White.copy(alpha = 0.18f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f))
            ) {
                Text(
                    text = uiState.toastMessage.orEmpty(),
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun RamCapsulePill(
    usedGb: Float,
    totalGb: Float,
    visible: Boolean
) {
    val alphaAnim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = if (visible) tween(340, delayMillis = 110, easing = TvSpringEasing) else tween(220),
        label = "ramAlpha"
    )
    val slideY by animateFloatAsState(
        targetValue = if (visible) 0f else -8f,
        animationSpec = if (visible) tween(380, delayMillis = 110, easing = TvSpringEasing) else tween(240),
        label = "ramSlide"
    )
    val density = LocalDensity.current
    val ratio = if (totalGb > 0f) (usedGb / totalGb).coerceIn(0f, 1f) else 0f
    val ramText = remember(usedGb, totalGb) {
        String.format(Locale.US, "RAM %.2f GB used of %.2f GB", usedGb, totalGb)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .height(46.dp)
            .graphicsLayer {
                alpha = alphaAnim
                translationY = with(density) { slideY.dp.toPx() }
            }
            .clip(RoundedCornerShape(50))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.22f),
                        Color.White.copy(alpha = 0.10f)
                    )
                )
            )
            .border(1.dp, Color.White.copy(alpha = 0.42f), RoundedCornerShape(50))
            .padding(horizontal = 22.dp)
            .testTag("ram_pill")
    ) {
        Text(
            text = ramText,
            color = Color.White.copy(alpha = 0.96f),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
            maxLines = 1
        )

        Box(
            modifier = Modifier
                .width(118.dp)
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.26f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        scaleX = ratio
                    }
                    .clip(RoundedCornerShape(50))
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun TrashClearAllSlot(
    physics: DeckPhysicsEngine,
    isFocused: Boolean,
    onClick: () -> Unit
) {
    val labelAlpha by animateFloatAsState(
        targetValue = if (isFocused) 1f else 0f,
        animationSpec = tween(220, easing = TvSpringEasing),
        label = "trashLabelAlpha"
    )
    val labelOffsetY by animateFloatAsState(
        targetValue = if (isFocused) 0f else -8f,
        animationSpec = tween(260, easing = TvSpringEasing),
        label = "trashLabelY"
    )
    val density = LocalDensity.current

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .zIndex(120f)
            .graphicsLayer {
                translationX = physics.trashX
                translationY = physics.trashY
                alpha = physics.trashOpacity
            }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(64.dp)
                    .graphicsLayer {
                        scaleX = physics.trashScale
                        scaleY = physics.trashScale
                    }
                    .clip(CircleShape)
                    .background(
                        if (isFocused) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.12f)
                    )
                    .border(
                        width = 1.5.dp,
                        color = if (isFocused) Color.White.copy(alpha = 0.86f) else Color.White.copy(alpha = 0.25f),
                        shape = CircleShape
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick
                    )
                    .testTag("clear_all_button")
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_trash),
                    contentDescription = stringResource(R.string.clear_all_label),
                    tint = if (isFocused) Color.White else Color.White.copy(alpha = 0.88f),
                    modifier = Modifier.size(22.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.clear_all_label),
                color = Color.White.copy(alpha = 0.96f),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.graphicsLayer {
                    alpha = labelAlpha
                    translationY = with(density) { labelOffsetY.dp.toPx() }
                }
            )
        }
    }
}

@Composable
private fun StackedAppCardSlot(
    slot: CardPhysicsSlot,
    isFocused: Boolean,
    cardWidthDp: Dp,
    cardHeightDp: Dp,
    onClick: () -> Unit
) {
    val density = LocalDensity.current

    Box(
        modifier = Modifier
            .width(cardWidthDp)
            .height(cardHeightDp)
            .zIndex(slot.renderZIndex)
            .graphicsLayer {
                translationX = slot.renderX
                translationY = slot.renderY
                scaleX = slot.renderScaleX
                scaleY = slot.renderScaleY
                rotationZ = slot.renderRotationZ
                alpha = slot.renderOpacity
            }
    ) {
        // Small Rounded Icon + Title Above Card: updated immediately (0ms delay) on focus change
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset { IntOffset(x = with(density) { 4.dp.roundToPx() }, y = with(density) { (-40).dp.roundToPx() }) }
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(38.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        if (isFocused) {
                            slot.item.iconBgColor.copy(alpha = 0.44f)
                        } else {
                            slot.item.iconBgColor.copy(alpha = 0.24f)
                        }
                    )
                    .border(
                        width = 1.dp,
                        color = if (isFocused) Color.White.copy(alpha = 0.48f) else Color.White.copy(alpha = 0.24f),
                        shape = RoundedCornerShape(7.dp)
                    )
                    .padding(4.dp)
            ) {
                val miniIcon = slot.item.iconBitmap ?: slot.item.bannerBitmap
                if (miniIcon != null) {
                    Image(
                        bitmap = miniIcon,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            if (isFocused) {
                Text(
                    text = slot.item.appName,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Main App Card Surface with permanent 24.dp rounded corners and instant hover shadow
        AppCardBody(
            item = slot.item,
            isFocused = isFocused,
            pressScale = slot.renderCardPressScale,
            logoScale = slot.renderLogoScale,
            brightness = slot.renderBrightness,
            onClick = onClick
        )
    }
}

@Composable
private fun ClosingAppCardView(
    slot: ClosingCardSlot,
    cardWidthDp: Dp,
    cardHeightDp: Dp
) {
    Box(
        modifier = Modifier
            .width(cardWidthDp)
            .height(cardHeightDp)
            .zIndex(slot.zIndex)
            .graphicsLayer {
                translationX = slot.renderX
                translationY = slot.renderY
                scaleX = slot.renderScale
                scaleY = slot.renderScale
                alpha = slot.renderOpacity
            }
    ) {
        AppCardBody(
            item = slot.item,
            isFocused = false,
            pressScale = 1f,
            logoScale = 1f,
            brightness = 1f,
            onClick = {}
        )
    }
}

@Composable
private fun AppCardBody(
    item: RecentAppItem,
    isFocused: Boolean,
    pressScale: Float,
    logoScale: Float,
    brightness: Float,
    onClick: () -> Unit
) {
    val cardShape = RoundedCornerShape(24.dp)
    val borderColor = if (isFocused) Color.White.copy(alpha = 0.52f) else Color.White.copy(alpha = 0.16f)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            // Instantaneous rounded drop-shadow drawn directly behind every card (0ms lag)
            .drawBehind {
                val radiusPx = 24.dp.toPx()
                val layers = if (isFocused) 5 else 3
                val maxSpread = if (isFocused) 26.dp.toPx() else 12.dp.toPx()
                val yOffsetStep = if (isFocused) 3.dp.toPx() else 1.5.dp.toPx()
                val baseAlpha = if (isFocused) 0.15f else 0.09f

                for (i in layers downTo 1) {
                    val t = i.toFloat() / layers.toFloat()
                    val spread = maxSpread * t
                    val dy = yOffsetStep * i
                    val layerAlpha = baseAlpha * (1f - t * 0.55f)
                    drawRoundRect(
                        color = Color.Black.copy(alpha = layerAlpha),
                        topLeft = Offset(-spread * 0.5f, -spread * 0.25f + dy),
                        size = Size(size.width + spread, size.height + spread),
                        cornerRadius = CornerRadius(radiusPx + spread * 0.35f, radiusPx + spread * 0.35f)
                    )
                }
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(cardShape)
                .background(
                    Brush.linearGradient(
                        colors = listOf(item.cardColorTop, item.cardColorBottom)
                    )
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick
                )
                .testTag("app_card_${item.packageName}")
        ) {
            // Uncropped 16:9 TV Banner (ContentScale.Fit so Spotify & TV logos are never cut off)
            // or centered square/round Icon over matched dominant-color frosted backdrop.
            val banner = item.bannerBitmap
            val icon = item.iconBitmap
            if (banner != null && item.isLandscapeBanner) {
                Image(
                    bitmap = banner,
                    contentDescription = item.appName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(cardShape)
                        .graphicsLayer {
                            scaleX = logoScale
                            scaleY = logoScale
                        }
                )
            } else {
                val centeredAsset = icon ?: banner
                if (centeredAsset != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(
                                        item.iconBgColor.copy(alpha = 0.28f),
                                        Color.White.copy(alpha = 0.08f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )

                    Image(
                        bitmap = centeredAsset,
                        contentDescription = item.appName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(44.dp)
                            .graphicsLayer {
                                scaleX = logoScale
                                scaleY = logoScale
                            }
                    )
                } else {
                    Text(
                        text = item.appName,
                        color = if (item.isBrightCard) Color(0xFF14141F) else Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Specular top-left glass sheen matching .app-card::before
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.12f),
                                Color.Transparent,
                                Color(0xFF786EA0).copy(alpha = 0.12f)
                            )
                        )
                    )
            )

            // Depth dimming for back-stacked cards
            if (brightness < 0.995f) {
                val dimAlpha = (1f - brightness).coerceIn(0f, 0.45f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = dimAlpha))
                )
            }

            // Crisp rounded inner rim drawn last inside clipped bounds
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(1.dp, borderColor, cardShape)
            )
        }
    }
}

@Composable
private fun EmptyStateOverlay(
    visible: Boolean,
    freedGb: Float,
    idleGb: Float,
    onCloseClick: () -> Unit
) {
    val alphaAnim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(340, easing = TvSpringEasing),
        label = "emptyAlpha"
    )
    val scaleAnim by animateFloatAsState(
        targetValue = if (visible) 1f else 0.96f,
        animationSpec = tween(380, easing = TvSpringEasing),
        label = "emptyScale"
    )
    val density = LocalDensity.current

    if (alphaAnim <= 0.01f && !visible) return

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .graphicsLayer {
                alpha = alphaAnim
                scaleX = scaleAnim
                scaleY = scaleAnim
                translationY = with(density) { ((1f - alphaAnim) * 18f).dp.toPx() }
            }
            .testTag("empty_state")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(68.dp)
                .clip(CircleShape)
                .background(EmeraldGlow.copy(alpha = 0.16f))
                .border(1.5.dp, EmeraldGlow.copy(alpha = 0.56f), CircleShape)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = EmeraldCheck,
                modifier = Modifier.size(30.dp)
            )
        }

        Text(
            text = stringResource(R.string.empty_title),
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold
        )

        val subtitle = if (freedGb >= 0.01f) {
            stringResource(R.string.empty_freed_format, freedGb, idleGb)
        } else {
            stringResource(R.string.empty_idle_format, idleGb)
        }

        Text(
            text = subtitle,
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 14.5.sp,
            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
        )

        Surface(
            shape = RoundedCornerShape(50),
            color = Color.White.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.34f)),
            modifier = Modifier
                .padding(top = 4.dp)
                .minimumInteractiveComponentSize()
                .clickable(onClick = onCloseClick)
                .testTag("close_switcher_button")
        ) {
            Text(
                text = stringResource(R.string.action_close_switcher),
                color = Color.White.copy(alpha = 0.96f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
            )
        }
    }
}
