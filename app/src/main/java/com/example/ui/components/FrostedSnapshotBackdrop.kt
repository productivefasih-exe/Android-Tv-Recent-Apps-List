package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Lightweight scrim paired with real Android 12+ (API 31+) window-level blur
 * (`FLAG_BLUR_BEHIND` + `blurBehindRadius = 40` + `setBackgroundBlurRadius(40)`).
 *
 * - When real cross-window blur is active: uses only a subtle `#26000000` scrim
 *   so the actual live screen behind blurs smoothly with zero fake painted blobs.
 * - When unavailable (API < 31 or GPU compositor disabled blur): falls back to
 *   a clean subtle dark translucent scrim (`#88101018`) for legible contrast.
 */
@Composable
fun FrostedBackdropLayer(
    isCrossWindowBlurEnabled: Boolean,
    backdropAlpha: Float,
    modifier: Modifier = Modifier
) {
    val scrimColor = if (isCrossWindowBlurEnabled) {
        Color(0x26000000)
    } else {
        Color(0x88101018)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = backdropAlpha.coerceIn(0f, 1f) }
            .background(scrimColor)
    )
}
