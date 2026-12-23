package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class IslandTransparencyTests {
    @Test
    fun `solid by default`() {
        assertEquals(1f, BridgeSettings().islandBackdropAlpha, 0.001f)
    }

    @Test
    fun `steps through the levels and wraps to solid`() {
        var s = BridgeSettings()
        val seen = mutableListOf(s.islandTransparency)
        repeat(4) {
            s = s.copy(islandTransparency = s.nextIslandTransparency())
            seen += s.islandTransparency
        }
        assertEquals(listOf(0, 20, 40, 60, 0), seen)
    }

    @Test
    fun `a saved value out of range is held to the limit`() {
        assertEquals(0.4f, BridgeSettings(islandTransparency = 100).islandBackdropAlpha, 0.001f)
        assertEquals(1f, BridgeSettings(islandTransparency = -5).islandBackdropAlpha, 0.001f)
    }

    @Test
    fun `an older saved file without the setting reads as solid`() {
        assertEquals(0, BridgeSettings.fromJson("{}").islandTransparency)
    }
}
