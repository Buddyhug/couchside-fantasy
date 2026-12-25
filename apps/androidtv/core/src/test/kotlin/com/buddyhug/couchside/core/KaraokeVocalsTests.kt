package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeVocals
import com.buddyhug.couchside.core.karaoke.VocalMix
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class KaraokeVocalsTests {
    private fun mixed(percent: Int, vararg samples: Int): List<Int> {
        val input = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { input.putShort(it.toShort()) }
        input.flip()
        val output = ByteBuffer.allocate(samples.size).order(ByteOrder.LITTLE_ENDIAN)
        VocalMix.mix(input, output, percent)
        output.flip()
        return List(output.remaining() / 2) { output.short.toInt() }
    }

    @Test
    fun `says how much room splitting songs can take before it starts`() {
        assertEquals("Up to 80 MB", KaraokeVocals.room(1))
        assertEquals("Up to 960 MB", KaraokeVocals.room(12))
        assertEquals("Up to 25.6 GB", KaraokeVocals.room(320))
        assertEquals("Up to 0 MB", KaraokeVocals.room(-3))
    }

    @Test
    fun `turns the singer up and down under the same music`() {
        assertEquals(listOf(100, 200), mixed(0, 100, 200, 1000, -1000))
        assertEquals(listOf(400, -100), mixed(30, 100, 200, 1000, -1000))
        assertEquals(listOf(1100, -800, 5, 6), mixed(100, 100, 200, 1000, -1000, 5, 6, 0, 0))
    }

    @Test
    fun `loud parts stop at full scale instead of wrapping round`() {
        assertEquals(listOf(32767, -32768), mixed(100, 30000, -30000, 30000, -30000))
    }

    @Test
    fun `the level moves in steps and stays between 0 and 100`() {
        assertEquals(40, VocalMix.level(30, 1))
        assertEquals(0, VocalMix.level(5, -1))
        assertEquals(100, VocalMix.level(100, 1))
    }

    @Test
    fun `reads the split's state and says what matters`() {
        assertTrue(KaraokeVocals.decode("""{"state":"ready"}""")!!.ready)
        assertNull(KaraokeVocals.decode("""{"state":"off"}""")!!.line)
        assertEquals("Couldn't split the singer from the music: FFmpeg is not installed.", KaraokeVocals.decode("""{"state":"failed","problem":"FFmpeg is not installed."}""")!!.line)
        assertNull(KaraokeVocals.decode("nope"))
    }
}
