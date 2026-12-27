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
 * Generates lightweight static frosted snapshot textures (192x108 scaled on GPU)
 * with zero per-frame live blur passes on 1.5 GB RAM Chromecast HD hardware.
 */
object FrostedSnapshotBackdrop {

    @Volatile
    var lastAccentTop: Color = Color(0xFF4A3E60)
        private set

    @Volatile
    var lastAccentBottom: Color = Color(0xFF12121A)
        private set

    fun createStaticFrostedBitmap(
        accentTop: Color = lastAccentTop,
        accentBottom: Color = lastAccentBottom,
        fullyOpaque: Boolean = false
    ): Bitmap {
        lastAccentTop = accentTop
        lastAccentBottom = accentBottom

        val w = 192
        val h = 108
        val bmp = Bitmap.createBitmap(
            w,
            h,
            if (fullyOpaque) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bmp)

        // When used as the Force-Stop curtain, draw a 100% opaque base (#0D0D10) so
        // ZERO pixels from System Settings can ever bleed through behind it.
        if (fullyOpaque) {
            canvas.drawColor(android.graphics.Color.rgb(13, 13, 16))
        } else {
            canvas.drawColor(android.graphics.Color.argb(214, 18, 18, 28))
        }

        val accentArgb = accentTop.copy(alpha = if (fullyOpaque) 0.42f else 0.28f).toArgb()
        val secondaryArgb = accentBottom.copy(alpha = if (fullyOpaque) 0.30f else 0.18f).toArgb()

        // Center luminous frosted bloom matching index.html radial-gradient(52% 46%)
        val centerGlow = RadialGradient(
            w * 0.52f,
            h * 0.46f,
            w * 0.68f,
            intArrayOf(
                android.graphics.Color.argb(if (fullyOpaque) 150 else 112, 118, 102, 152),
                accentArgb,
                android.graphics.Color.argb(if (fullyOpaque) 220 else 145, 18, 18, 28)
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = centerGlow }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        // Bright frosted sheen on upper-right edge
        val secondaryGlow = RadialGradient(
            w * 0.78f,
            h * 0.28f,
            w * 0.52f,
            intArrayOf(
                secondaryArgb,
                android.graphics.Color.argb(if (fullyOpaque) 72 else 56, 255, 255, 255),
                android.graphics.Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.shader = secondaryGlow
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)

        if (fullyOpaque) {
            // Subtle uniform bright frosted tint veil across entire curtain
            canvas.drawColor(android.graphics.Color.argb(26, 255, 255, 255))
        }

        // Lightweight deterministic frosted micro-grain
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
    ): ImageBitmap = createStaticFrostedBitmap(accentTop, accentBottom, fullyOpaque = false).asImageBitmap()
}
