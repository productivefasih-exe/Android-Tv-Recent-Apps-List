package com.example.data

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap

data class RecentAppItem(
    val packageName: String,
    val appName: String,
    val isActiveForeground: Boolean,
    val lastUsedMs: Long,
    val bannerBitmap: ImageBitmap?,
    val iconBitmap: ImageBitmap?,
    val cardColorTop: Color,
    val cardColorBottom: Color,
    val iconBgColor: Color,
    val isBrightCard: Boolean,
    val isLandscapeBanner: Boolean = false
)

data class RamSnapshot(
    val usedGb: Float,
    val totalGb: Float,
    val availableGb: Float
)

data class PermissionStatus(
    val hasUsageStats: Boolean,
    val hasAccessibility: Boolean
)
