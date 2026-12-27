package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb

/**
 * Generates a single lightweight static bright frosted snapshot texture on launch
 * or curtain creation (192x108 scaled smoothly on GPU) so zero per-frame live blur
 * passes run on 1.5 GB RAM Chromecast HD hardware.
 */
object FrostedSnapshotBackdrop {

    fun createStaticFrostedBitmap(
        accentTop: Color = Color(0xFF4A3E60),
        accentBottom: Color = Color(0xFF12121A)
    ): Bitmap {
        val w = 192
        val h = 108
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // Bright frosted translucent glass base matching the Recent Apps overlay
        canvas.drawColor(android.graphics.Color.argb(214, 18, 18, 28))

        val accentArgb = accentTop.copy(alpha = 0.28f).toArgb()
        val secondaryArgb = accentBottom.copy(alpha = 0.18f).toArgb()

        // Center luminous frosted bloom matching index.html radial-gradient(52% 46%)
        val centerGlow = RadialGradient(
            w * 0.52f,
            h * 0.46f,
            w * 0.68f,
            intArrayOf(
                android.graphics.Color.argb(112, 118, 102, 152),
                accentArgb,
                android.graphics.Color.argb(145, 18, 18, 28)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = centerGlow }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        // Subtle warm-cool frosted highlight on upper-right edge
        val secondaryGlow = RadialGradient(
            w * 0.78f,
            h * 0.28f,
            w * 0.48f,
            intArrayOf(
                secondaryArgb,
                android.graphics.Color.argb(56, 255, 255, 255),
                android.graphics.Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.shader = secondaryGlow
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        // Lightweight deterministic frosted micro-frost dither (zero runtime allocations)
        val grainPaint = Paint()
        var seed = 0x9E3779B9.toInt()
        for (y in 0 until h step 2) {
            for (x in 0 until w step 2) {
                seed = seed * 1664525 + 1013904223
                val alpha = ((seed ushr 24) and 0x0F)
                grainPaint.color = android.graphics.Color.argb(alpha, 255, 255, 255)
                canvas.drawPoint(x.toFloat(), y.toFloat(), grainPaint)
            }
        }

        return bmp
    }

    fun createStaticFrostedSnapshot(
        accentTop: Color = Color(0xFF4A3E60),
        accentBottom: Color = Color(0xFF12121A)
    ): ImageBitmap = createStaticFrostedBitmap(accentTop, accentBottom).asImageBitmap()
}
