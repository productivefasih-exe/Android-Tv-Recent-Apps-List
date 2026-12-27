package com.example

import androidx.compose.ui.graphics.Color
import com.example.data.ClearedAppsStore
import com.example.data.RecentAppItem
import com.example.data.SafetyWhitelist
import com.example.ui.deck.DeckPhysicsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvSwitcherLogicTest {

    private fun fakeApp(index: Int, pkg: String = "com.streaming.app$index"): RecentAppItem {
        return RecentAppItem(
            packageName = pkg,
            appName = "App $index",
            isActiveForeground = false,
            lastUsedMs = 1000L + index,
            bannerBitmap = null,
            iconBitmap = null,
            cardColorTop = Color(0xFF222233),
            cardColorBottom = Color(0xFF111122),
            iconBgColor = Color(0xFF333344),
            isBrightCard = false
        )
    }

    @Test
    fun `safety whitelist blocks critical system, launcher, cast, button mappers, and self`() {
        val selfPkg = "com.aistudio.tvswitcher.r4k9mv"
        val protected = listOf(
            selfPkg,
            "com.android.systemui",
            "com.google.android.tvlauncher",
            "com.google.android.apps.tv.launcherx",
            "com.google.android.gms",
            "com.google.android.apps.mediashell",
            "flar2.homebutton",
            "com.tvquickactions.app",
            "dev.vodik7.tvquickactions",
            "com.android.tv.settings"
        )
        protected.forEach { pkg ->
            assertTrue("Expected $pkg to be protected", SafetyWhitelist.isProtected(pkg, selfPkg))
        }

        val allowed = listOf(
            "com.netflix.ninja",
            "com.google.android.youtube.tv",
            "com.spotify.tv.android",
            "com.disney.disneyplus"
        )
        allowed.forEach { pkg ->
            assertFalse("Expected $pkg to be killable", SafetyWhitelist.isProtected(pkg, selfPkg))
        }
    }

    @Test
    fun `cleared timestamps exclude stale events and only allow genuinely relaunched apps`() {
        val cleared = mapOf(
            "com.spotify.tv.android" to 5_000L,
            "com.google.android.youtube.tv" to 5_000L
        )
        // Old or equal timestamp stays excluded
        assertTrue(ClearedAppsStore.shouldExclude("com.spotify.tv.android", 4_999L, cleared))
        assertTrue(ClearedAppsStore.shouldExclude("com.spotify.tv.android", 5_000L, cleared))
        // Launched AFTER clear timestamp reappears
        assertFalse(ClearedAppsStore.shouldExclude("com.spotify.tv.android", 5_001L, cleared))
        // Never cleared app always appears
        assertFalse(ClearedAppsStore.shouldExclude("com.apple.atve.androidtv.appletv", 1_000L, cleared))
    }

    @Test
    fun `deck supports 20 apps, strict 16_9 aspect ratio, and auto-focuses active foreground index`() {
        val engine = DeckPhysicsEngine()
        engine.updateViewport(1920f, 1080f, 2f)
        val apps = (0 until 20).map { fakeApp(it) }

        engine.startOpeningEntry(
            items = apps,
            initialFocusIndex = 14,
            ramUsedGb = 1.12f,
            nowMs = 1000L
        )

        assertEquals(20, engine.cardSlots.size)
        assertEquals(14, engine.activeIndex)
        assertFalse(engine.showEmptyState)
        assertEquals(9f / 16f, engine.cardHeightPx / engine.cardWidthPx, 0.001f)

        // Far-left card beyond -5.5 offset should cleanly fade out so it does not clutter Trash
        val deepLeftPose = engine.computeSymmetricalPose(-6.0f, 0f, engine.cardWidthPx)
        assertEquals(0f, deepLeftPose.opacity, 0.001f)
    }

    @Test
    fun `clear all triggers exit wave and empties card slots`() {
        val engine = DeckPhysicsEngine()
        engine.updateViewport(1920f, 1080f, 2f)
        val apps = (0 until 5).map { fakeApp(it) }
        engine.startOpeningEntry(apps, initialFocusIndex = 2, ramUsedGb = 1.10f, nowMs = 1000L)

        val (removed, totalMs) = engine.startClearAllWave(nowMs = 1500L)
        assertEquals(5, removed.size)
        assertEquals(0, engine.cardSlots.size)
        assertEquals(5, engine.closingSlots.size)
        assertTrue(totalMs >= 400L)
        assertTrue(engine.isAnimatingBatch)
    }
}
