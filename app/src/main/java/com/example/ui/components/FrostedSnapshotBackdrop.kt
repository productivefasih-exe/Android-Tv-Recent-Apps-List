package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.widget.ImageView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import kotlin.math.max

/**
 * Guaranteed smooth frosted blur backdrop on BOTH Chromecast with Google TV and Android phones:
 *
 * 1. Primary (API 31+ when `isCrossWindowBlurEnabled == true`):
 *    Renders only a subtle `#33000000` scrim over Android's live native window blur.
 *
 * 2. Fallback (when `isCrossWindowBlurEnabled == false` and live screenshot captured):
 *    Displays the captured screenshot inside a full-screen [ImageView]:
 *      - API 31+: native `RenderEffect.createBlurEffect(45f, 45f, CLAMP)`
 *      - API 29-30: pre-blurred downscaled [StackBlur] bitmap with bilinear filtering
 *    topped with a light `#38000000` scrim.
 *
 * 3. Safety fallback (no cross-window blur and Accessibility screenshot unavailable):
 *    Renders an opaque soft multi-radial frosted glass surface so sharp icons behind
 *    never bleed through raw without blur.
 */
@Composable
fun FrostedBackdropLayer(
    isCrossWindowBlurEnabled: Boolean,
    isAwaitingScreenshot: Boolean,
    backdropScreenshot: Bitmap?,
    backdropAlpha: Float,
    modifier: Modifier = Modifier
) {
    if (isAwaitingScreenshot) return

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = backdropAlpha.coerceIn(0f, 1f) }
    ) {
        when {
            isCrossWindowBlurEnabled -> {
                // Live OS cross-window blur is active behind this window — light scrim only
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x33000000))
                )
            }

            backdropScreenshot != null && !backdropScreenshot.isRecycled -> {
                // Real captured screenshot blurred smoothly in ImageView
                AndroidView(
                    factory = { context ->
                        ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            isClickable = false
                            isFocusable = false
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                setRenderEffect(
                                    RenderEffect.createBlurEffect(45f, 45f, Shader.TileMode.CLAMP)
                                )
                            }
                        }
                    },
                    update = { imageView ->
                        if (imageView.tag !== backdropScreenshot) {
                            imageView.setImageBitmap(backdropScreenshot)
                            imageView.tag = backdropScreenshot
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x38000000))
                )
            }

            else -> {
                // Neither cross-window blur nor Accessibility screenshot is available yet:
                // opaque soft frosted backdrop so sharp icons underneath never peek through raw.
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val maxDim = max(w, h)
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF1F1B2E),
                                Color(0xFF151320),
                                Color(0xFF211B30)
                            ),
                            start = Offset.Zero,
                            end = Offset(w, h)
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF6B5B8E).copy(alpha = 0.42f),
                                Color.Transparent
                            ),
                            center = Offset(w * 0.52f, h * 0.42f),
                            radius = maxDim * 0.55f
                        ),
                        radius = maxDim * 0.55f,
                        center = Offset(w * 0.52f, h * 0.42f)
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF4A6FA5).copy(alpha = 0.34f),
                                Color.Transparent
                            ),
                            center = Offset(w * 0.20f, h * 0.65f),
                            radius = maxDim * 0.48f
                        ),
                        radius = maxDim * 0.48f,
                        center = Offset(w * 0.20f, h * 0.65f)
                    )
                }
            }
        }
    }
}
