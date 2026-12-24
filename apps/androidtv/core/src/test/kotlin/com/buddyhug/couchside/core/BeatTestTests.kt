package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.BeatTest
import com.buddyhug.couchside.core.karaoke.HitFinder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** How late the speakers are, from presses made along to a beat. */
class BeatTestTests {
    private fun taps(vararg late: Int) = late.mapIndexed { i, ms -> (i + 2) * BeatTest.BEAT_MS + ms }

    @Test
    fun `takes the middle of the presses, whatever the first two and a slip do`() {
        assertEquals(120, BeatTest.delay(taps(700, 400, 110, 130, 120, 100, 140, 120, 600, 120)))
        assertEquals(700, BeatTest.delay(taps(0, 0, 690, 700, 710, 700, 700, 705, 695, 700)))
    }

    @Test
    fun `an early press is no delay, and uneven or few presses give nothing`() {
        assertEquals(0, BeatTest.delay(taps(0, 0, -40, -30, -20, -60, -10, -30, -40, -30)))
        assertNull(BeatTest.delay(taps(0, 0, 10, 700, 300, 550, 120, 800, 400, 250)))
        assertNull(BeatTest.delay(taps(0, 0, 100, 100, 100)))
        assertEquals(BeatTest.MAX_MS, BeatTest.clamp(5_000))
    }

    @Test
    fun `finds where each clap starts, once, over a noisy room`() {
        val finder = HitFinder(1_000)
        val heard = ShortArray(3_000) { i -> if (i % 1000 in 300..380) 20_000 else if (i % 2 == 0) 400 else -400 }
        val hits = (0 until 3).mapNotNull { b -> finder.find(heard.copyOfRange(b * 1000, (b + 1) * 1000), 1000)?.let { b * 1000 + it } }
        assertEquals(listOf(300, 1300, 2300), hits)
        assertNull(HitFinder(1_000).find(ShortArray(1000) { 300 }, 1000))
    }

    @Test
    fun `ticks once a beat`() {
        val wav = BeatTest.wav()
        fun loud(ms: Int): Boolean = (0 until 441).any { i -> wav[44 + (ms * 441 / 10 + i) * 2 + 1].toInt() !in -4..4 }
        assertTrue(loud(0) && loud(1000) && loud(39_000))
        assertTrue(!loud(500) && !loud(990))
    }
}
