package com.example.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

private val TvSpringCurve = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * Staggered left-to-right baseline character reveal matching the prototype's
 * 1.5s total completion budget (ENTRY_CHROME_DELAY_MS + letter cascade).
 */
@Composable
fun StaggeredLetterReveal(
    text: String,
    visible: Boolean,
    style: TextStyle,
    color: Color,
    maxSpanMs: Int,
    charDurationMs: Int,
    modifier: Modifier = Modifier
) {
    val chars = remember(text) { text.toCharArray().map { if (it == ' ') "\u00A0" else it.toString() } }
    val count = max(1, chars.size - 1)
    val availableSpan = max(0, maxSpanMs - charDurationMs)
    val stepMs = if (chars.size > 1) min(46, floor(availableSpan.toFloat() / count).toInt()) else 0
    val travelPx = with(LocalDensity.current) { 10.dp.toPx() }

    Row(
        modifier = modifier.semantics { contentDescription = text }
    ) {
        chars.forEachIndexed { index, ch ->
            val progress by animateFloatAsState(
                targetValue = if (visible) 1f else 0f,
                animationSpec = if (visible) {
                    tween(
                        durationMillis = charDurationMs,
                        delayMillis = index * stepMs,
                        easing = TvSpringCurve
                    )
                } else {
                    tween(
                        durationMillis = 220,
                        delayMillis = 0,
                        easing = TvSpringCurve
                    )
                },
                label = "charReveal_$index"
            )

            Text(
                text = ch,
                style = style,
                color = color,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    alpha = progress
                    translationY = (1f - progress) * travelPx
                }
            )
        }
    }
}
