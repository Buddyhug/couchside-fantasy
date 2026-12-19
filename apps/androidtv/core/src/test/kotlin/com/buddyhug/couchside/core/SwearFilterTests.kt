package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeSettings
import com.buddyhug.couchside.core.fantasy.ChatMessage
import com.buddyhug.couchside.core.fantasy.SwearFilter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SwearFilterTest {
    @Test
    fun `masks profanity when enabled and leaves it alone when disabled`() {
        val raw = "What a fucking bullshit call, WTF!"
        assertEquals(raw, SwearFilter.clean(raw, enabled = false))
        assertEquals("What a **** **** call, ****!", SwearFilter.clean(raw, enabled = true))
    }

    @Test
    fun `never censors normal football talk`() {
        val football = "Great pass on grass, class play, tight end got sacked on kickoff!"
        assertEquals(football, SwearFilter.clean(football, enabled = true))
    }

    @Test
    fun `cleans chat message lists and persists setting`() {
        val msgs = listOf(ChatMessage("1", "L1", "u1", "Mike", "Taco", "Damn, that sucked!", "2026-12-20T18:30:00Z"))
        assertEquals("****, that sucked!", SwearFilter.clean(msgs, enabled = true).first().text)

        val saved = BridgeSettings(swearFilter = true, toastSpot = com.buddyhug.couchside.core.fantasy.ToastSpot.BottomRight).toJson()
        val loaded = BridgeSettings.fromJson(saved)
        assertTrue(loaded.swearFilter)
        assertEquals(com.buddyhug.couchside.core.fantasy.ToastSpot.BottomRight, loaded.toastSpot)
        assertFalse(BridgeSettings.fromJson("{}").swearFilter)
        assertEquals(com.buddyhug.couchside.core.fantasy.ToastSpot.TopCenter, BridgeSettings.fromJson("{}").toastSpot)
    }
}
