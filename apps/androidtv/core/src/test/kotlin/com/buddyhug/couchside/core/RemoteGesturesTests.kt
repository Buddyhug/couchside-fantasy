package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemoteGesturesTest {
    @Test
    fun `two presses inside the window are a double, a third starts over`() {
        val d = DoublePressDetector(280)
        assertFalse(d.press(23, 1000))
        assertTrue(d.press(23, 1200))
        assertFalse(d.press(23, 1300))
    }

    @Test
    fun `presses further apart than the window are two singles`() {
        val d = DoublePressDetector(280)
        assertFalse(d.press(23, 1000))
        assertFalse(d.press(23, 1400))
    }

    @Test
    fun `different keys never make a double`() {
        val d = DoublePressDetector(280)
        assertFalse(d.press(23, 1000))
        assertFalse(d.press(4, 1100))
    }

    @Test
    fun `holding up or down jumps ten channels every sixth repeat, after the first step`() {
        assertEquals(0, RemoteGestures.holdJump(0, up = true))
        assertEquals(10, RemoteGestures.holdJump(1, up = true))
        assertEquals(0, RemoteGestures.holdJump(2, up = true))
        assertEquals(0, RemoteGestures.holdJump(6, up = true))
        assertEquals(-10, RemoteGestures.holdJump(7, up = false))
    }

    @Test
    fun `recall swaps between the last two channels`() {
        val r = ChannelRecall<String>()
        assertNull(r.recall())
        r.visit("a")
        assertNull(r.recall())
        r.visit("b")
        assertEquals("a", r.recall())
        r.visit("a")
        assertEquals("b", r.recall())
        r.visit("a")
        assertEquals("b", r.recall())
    }

    @Test
    fun `one channel up or down opens at once`() {
        val hops = ChannelHops()
        assertEquals(0L, hops.waitMs(10_000))
        assertEquals(0L, hops.waitMs(12_000))
        assertEquals(0L, hops.waitMs(12_000 + ChannelHops.RUN_MS + 1))
    }

    @Test
    fun `a run through the channels opens the one it stops on`() {
        val hops = ChannelHops()
        assertEquals(0L, hops.waitMs(10_000))
        // Held: the first jump comes about half a second in, then one every 300 ms.
        assertEquals(ChannelHops.REST_MS, hops.waitMs(10_500))
        assertEquals(ChannelHops.REST_MS, hops.waitMs(10_800))
        assertEquals(ChannelHops.REST_MS, hops.waitMs(11_100))
        assertTrue(ChannelHops.REST_MS > 300, "a held key's next jump comes before the last one opens")
        // Rested: the next press opens at once again.
        assertEquals(0L, hops.waitMs(13_000))
    }
}
