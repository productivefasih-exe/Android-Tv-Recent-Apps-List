package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val TvDarkColorScheme = darkColorScheme(
    primary = GlassWhite,
    onPrimary = ObsidianVoid,
    secondary = EmeraldCheck,
    onSecondary = ObsidianVoid,
    background = Color.Transparent,
    onBackground = GlassWhite,
    surface = FrostedTintOuter,
    onSurface = GlassWhite,
    surfaceVariant = FrostedTintCenter,
    onSurfaceVariant = GlassMuted
)

@Composable
fun TvSwitcherTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TvDarkColorScheme,
        typography = TvSwitcherTypography,
        content = content
    )
}
