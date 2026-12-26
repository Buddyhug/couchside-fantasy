package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.VoiceDot
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VoiceDotTests {
    /** Moves [dot] a picture at a time from [from] to [to], hearing [pitch] all along, or nothing since [lastHeard]. */
    private fun VoiceDot.play(from: Long, to: Long, pitch: Float?, lastHeard: Long? = null) {
        for (ms in from..to step 16) move(ms, lastHeard ?: ms, pitch)
    }

    @Test
    fun `it isn't anywhere until something is heard`() {
        val dot = VoiceDot()
        dot.play(0, 500, null)
        assertNull(dot.now)
        dot.move(516, 510, 60f)
        assertEquals(60f, dot.now?.pitch)
    }

    @Test
    fun `it glides to a new pitch without passing it`() {
        val dot = VoiceDot()
        dot.play(0, 400, 60f)
        dot.play(416, 432, 63f)
        val midway = dot.now!!.pitch
        assertTrue(midway > 60f && midway < 63f, "$midway")
        dot.play(448, 800, 63f)
        assertEquals(63f, dot.now!!.pitch, 0.05f)
        assertTrue(dot.tail.zipWithNext().all { (a, b) -> b.pitch >= a.pitch - 0.001f && b.pitch <= 63f })
    }

    @Test
    fun `it goes straight to a pitch far off`() {
        val dot = VoiceDot()
        dot.play(0, 400, 60f)
        dot.move(416, 416, 70f)
        assertEquals(70f, dot.now!!.pitch)
    }

    @Test
    fun `it stays where it was, dimmer, when nobody sings`() {
        val dot = VoiceDot()
        dot.play(0, 400, 60f)
        assertEquals(1f, dot.now!!.glow, 0.01f)
        dot.play(416, 2_000, 60f, lastHeard = 400)
        assertEquals(60f, dot.now!!.pitch)
        assertTrue(dot.now!!.glow < 0.01f)
    }

    @Test
    fun `its tail is short, and gone when the song starts over`() {
        val dot = VoiceDot()
        dot.play(0, 5_000, 60f)
        assertTrue(dot.tail.first().ms >= dot.now!!.ms - VoiceDot.TAIL_MS)
        assertTrue(dot.tail.size > 30)
        dot.move(100, 100, 62f)
        assertEquals(1, dot.tail.size)
        assertEquals(62f, dot.now!!.pitch)
    }
}
