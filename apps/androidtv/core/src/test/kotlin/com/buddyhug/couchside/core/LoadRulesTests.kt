package com.buddyhug.couchside.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LoadRulesTests {
    private val balanced = BufferLimits.of(BufferProfile.BALANCED)
    private fun sec(seconds: Double) = (seconds * 1_000_000).toLong()
    private fun LoadRules.loads(seconds: Double, bytes: Int = 0, speed: Float = 1f) = keepLoading(sec(seconds), bytes, speed)
    private fun LoadRules.starts(seconds: Double, atMs: Long, bytes: Int = 0, speed: Float = 1f, afterStall: Boolean = false, liveOffset: Double? = null) =
        mayStart(sec(seconds), bytes, speed, afterStall, liveOffset?.let(::sec), atMs)

    @Test
    fun `it fills to the most it keeps, then waits until it's under the least`() {
        val rules = LoadRules(balanced)
        assertTrue(rules.loads(0.0))
        assertTrue(rules.loads(20.0))
        assertFalse(rules.loads(30.0))
        assertFalse(rules.loads(16.0), "still over the least it keeps")
        assertTrue(rules.loads(14.9))
        assertTrue(rules.loads(16.0), "once it loads, it fills up again")
    }

    @Test
    fun `memory stops it, however little that is in time`() {
        val rules = LoadRules(balanced)
        assertFalse(rules.loads(4.0, bytes = balanced.targetBytes))
        assertTrue(rules.loads(4.0, bytes = balanced.targetBytes - 1))
        assertFalse(rules.loads(20.0, bytes = balanced.targetBytes))
    }

    @Test
    fun `a movie played faster keeps more of it ahead`() {
        val rules = LoadRules(balanced)
        assertFalse(rules.loads(30.0))
        assertFalse(rules.loads(20.0))
        assertTrue(rules.loads(20.0, speed = 1.5f), "15 s at one and a half times is 22.5 s of it")
        assertFalse(rules.loads(30.0, speed = 4f), "and never more than the most it keeps")
    }

    @Test
    fun `a preview that goes full screen loads on, and back in the preview it stops`() {
        val rules = LoadRules(BufferLimits.SMALL)
        assertTrue(rules.loads(8.0 - 0.1))
        assertFalse(rules.loads(15.0))
        rules.limits = balanced
        assertTrue(rules.loads(14.0))
        assertTrue(rules.loads(25.0))
        rules.limits = BufferLimits.SMALL
        assertFalse(rules.loads(25.0))
        assertFalse(rules.loads(9.0))
        assertTrue(rules.loads(7.9))
    }

    @Test
    fun `it starts with what the setting says, and with more after running dry`() {
        val rules = LoadRules(balanced)
        assertFalse(rules.starts(2.9, atMs = 0))
        assertTrue(rules.starts(3.0, atMs = 0))
        assertFalse(rules.starts(5.9, atMs = 0, afterStall = true))
        assertTrue(rules.starts(6.0, atMs = 0, afterStall = true))
        assertTrue(rules.starts(0.2, atMs = 0, bytes = balanced.targetBytes), "no room for more")
        assertTrue(rules.starts(1.5, atMs = 0, liveOffset = 3.0), "half of how far behind live it means to be")
        assertFalse(rules.starts(3.0, atMs = 0, speed = 1.5f), "3 s at one and a half times is 2 s to play")
    }

    @Test
    fun `a stream that comes in fast starts with a second of it`() {
        val rules = LoadRules(balanced).apply { fillsUp = true }
        rules.restart()
        assertFalse(rules.starts(1.0, atMs = 1_000), "nothing is known to have come in")
        rules.arrived(1_000)
        rules.arrived(1_400) // More of it: the first is what counts.
        assertFalse(rules.starts(0.9, atMs = 1_100), "under a second is never enough")
        assertTrue(rules.starts(1.0, atMs = 1_500), "a second of it in half a second")
        assertFalse(rules.starts(1.0, atMs = 1_501), "any slower waits for the full 3 s")
        assertTrue(rules.starts(3.0, atMs = 9_000))
    }

    @Test
    fun `a stall, a raw live stream and the Steady setting always wait their full time`() {
        fun fast(limits: BufferLimits, fillsUp: Boolean) = LoadRules(limits).apply {
            this.fillsUp = fillsUp
            restart()
            arrived(0)
        }
        assertFalse(fast(balanced, fillsUp = true).starts(5.0, atMs = 10, afterStall = true))
        assertFalse(fast(balanced, fillsUp = false).starts(2.9, atMs = 10))
        assertFalse(fast(BufferLimits.of(BufferProfile.STEADY), fillsUp = true).starts(4.9, atMs = 10))
        assertTrue(fast(BufferLimits.SMALL, fillsUp = true).starts(1.0, atMs = 10))
    }

    @Test
    fun `a jump measures how fast it comes in afresh`() {
        val rules = LoadRules(balanced).apply { fillsUp = true }
        rules.arrived(0)
        assertFalse(rules.starts(1.2, atMs = 60_000))
        rules.restart()
        rules.arrived(60_000)
        assertTrue(rules.starts(1.2, atMs = 60_300))
    }

    @Test
    fun `every setting starts before it stops loading`() {
        for (limits in BufferProfile.entries.map(BufferLimits::of) + BufferLimits.SMALL) {
            assertTrue(limits.startMs <= limits.afterStallMs)
            assertTrue(limits.afterStallMs <= limits.minMs)
            assertTrue(limits.minMs < limits.maxMs)
            assertTrue(LoadRules.QUICK_START_US <= limits.startMs * 1_000L)
        }
        assertEquals(BufferProfile.BALANCED.targetBufferBytes, balanced.targetBytes)
    }

    @Test
    fun `fast live TS is explicit and changes only balanced startup`() {
        val rules = LoadRules(balanced)
        assertEquals(3000, rules.startupMs())
        rules.fastLiveTs = true
        assertFalse(rules.starts(0.599, 0))
        assertTrue(rules.starts(0.600, 0))
        assertFalse(rules.starts(5.999, 0, afterStall = true))
        assertTrue(rules.starts(6.0, 0, afterStall = true))
        assertFalse(rules.starts(0.9, 0, speed = 2f))
        assertTrue(rules.loads(14.99))
        assertFalse(rules.loads(30.0))
        rules.fillsUp = true
        assertFalse(rules.starts(0.6, 0))
        rules.fillsUp = false
        for (limits in listOf(BufferLimits.SMALL, BufferLimits.of(BufferProfile.LOW_LATENCY), BufferLimits.of(BufferProfile.STEADY))) {
            rules.limits = limits
            assertEquals(limits.startMs, rules.startupMs())
        }
        rules.limits = balanced
        rules.fastLiveTs = false
        assertFalse(rules.starts(2.999, 0))
    }
}
