package com.stario.launcher.controlpanel.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ControlPanelConfigTest {

    @Test
    fun defaultCollapsedGridHasEightOneUiTiles() {
        val active = QuickTileId.defaultActiveTiles
        assertTrue(active.size >= 8)
        assertEquals(
            listOf(
                QuickTileId.AUTO_ROTATE,
                QuickTileId.AIRPLANE_MODE,
                QuickTileId.FLASHLIGHT,
                QuickTileId.MOBILE_DATA,
                QuickTileId.HOTSPOT,
                QuickTileId.POWER_SAVING,
                QuickTileId.LOCATION,
                QuickTileId.SCREEN_RECORDER
            ),
            active.take(8)
        )
    }

    @Test
    fun serializerRoundTripPreservesConfig() = runBlocking {
        val original = ControlPanelConfig(
            overlayEnabled = true,
            pullDownStyle = PanelPullDownStyle.TOGETHER,
            triggerSide = TriggerSide.LEFT,
            triggerWidthFraction = 0.6f,
            triggerHeightDp = 32,
            extraDimIntensity = 70,
            redactLockscreenNotificationsWithPrivacy = false,
            activeTiles = listOf(QuickTileId.FLASHLIGHT, QuickTileId.AIRPLANE_MODE),
            availableTiles = listOf(QuickTileId.NFC, QuickTileId.DND),
            onboardingCompleted = true
        )

        val out = ByteArrayOutputStream()
        ControlPanelConfigSerializer.writeTo(original, out)
        val decoded = ControlPanelConfigSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))

        assertEquals(original, decoded)
    }
}
