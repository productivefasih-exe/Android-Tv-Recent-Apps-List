package com.example.ui.components

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.max

/**
 * Hardware-accelerated Apple tvOS luminous frosted glass backdrop matching the prototype.
 *
 * - API 31+ (Android 12+): renders a full-resolution vector luminous ambient TV layer
 *   blurred natively via [AndroidRenderEffect.createBlurEffect] (radius 35f, CLAMP),
 *   topped with the prototype's translucent frosted glass vignette & bright sheen.
 * - API 29-30: renders smooth full-resolution radial frosted glass gradients
 *   with zero low-res stretched bitmaps or pixel tearing.
 */
@Composable
fun FrostedBackdropLayer(
    accentTop: Color,
    accentBottom: Color,
    backdropAlpha: Float,
    modifier: Modifier = Modifier
) {
    val clampedAlpha = backdropAlpha.coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = clampedAlpha }
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Full-resolution luminous ambient backdrop blurred on GPU with native RenderEffect
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 0.86f
                        renderEffect = AndroidRenderEffect
                            .createBlurEffect(35f, 35f, Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
            ) {
                val w = size.width
                val h = size.height
                val maxDim = max(w, h)

                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF27223A),
                            Color(0xFF1D1B2C),
                            Color(0xFF2B213A)
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h)
                    )
                )

                // Soft luminous ambient glows matching prototype .tv-backdrop
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFE8A8CE).copy(alpha = 0.62f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.56f, h * 0.36f),
                        radius = maxDim * 0.48f
                    ),
                    radius = maxDim * 0.48f,
                    center = Offset(w * 0.56f, h * 0.36f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFEEBAB2).copy(alpha = 0.52f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.48f, h * 0.68f),
                        radius = maxDim * 0.44f
                    ),
                    radius = maxDim * 0.44f,
                    center = Offset(w * 0.48f, h * 0.68f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF7C94EC).copy(alpha = 0.58f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.24f, h * 0.58f),
                        radius = maxDim * 0.48f
                    ),
                    radius = maxDim * 0.48f,
                    center = Offset(w * 0.24f, h * 0.58f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFA876E0).copy(alpha = 0.52f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.84f, h * 0.72f),
                        radius = maxDim * 0.42f
                    ),
                    radius = maxDim * 0.42f,
                    center = Offset(w * 0.84f, h * 0.72f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentTop.copy(alpha = 0.34f),
                            accentBottom.copy(alpha = 0.14f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.52f, h * 0.46f),
                        radius = maxDim * 0.50f
                    ),
                    radius = maxDim * 0.50f,
                    center = Offset(w * 0.52f, h * 0.46f)
                )
            }

            // Prototype .switcher-overlay frosted glass tint + luminous highlight
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                Color(0x284A3E60),
                                Color(0x6612121A)
                            )
                        )
                    )
                    .background(Color(0x14FFFFFF))
            )
        } else {
            // API 29-30: Smooth full-resolution radial frosted glass gradients (zero pixel tearing)
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val maxDim = max(w, h)

                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF27223A).copy(alpha = 0.92f),
                            Color(0xFF1D1B2C).copy(alpha = 0.92f),
                            Color(0xFF2B213A).copy(alpha = 0.92f)
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h)
                    )
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFFE8A8CE).copy(alpha = 0.32f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.56f, h * 0.38f),
                        radius = maxDim * 0.52f
                    ),
                    radius = maxDim * 0.52f,
                    center = Offset(w * 0.56f, h * 0.38f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF7C94EC).copy(alpha = 0.30f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.24f, h * 0.58f),
                        radius = maxDim * 0.50f
                    ),
                    radius = maxDim * 0.50f,
                    center = Offset(w * 0.24f, h * 0.58f)
                )

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentTop.copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        center = Offset(w * 0.52f, h * 0.46f),
                        radius = maxDim * 0.52f
                    ),
                    radius = maxDim * 0.52f,
                    center = Offset(w * 0.52f, h * 0.46f)
                )

                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0x24FFFFFF),
                            Color(0x5C12121A)
                        ),
                        center = Offset(w * 0.52f, h * 0.46f),
                        radius = maxDim * 0.72f
                    )
                )
            }
        }
    }
}
