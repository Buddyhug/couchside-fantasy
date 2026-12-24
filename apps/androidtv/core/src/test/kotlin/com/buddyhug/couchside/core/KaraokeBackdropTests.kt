package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeBackdrop
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class KaraokeBackdropTests {
    @Test
    fun `reads the bridge's answer`() {
        assertEquals(KaraokeBackdrop(own = true, startMs = -1500), KaraokeBackdrop.decode("""{"own":true,"startMs":-1500,"loops":[]}"""))
        assertTrue(KaraokeBackdrop.decode("""{"own":false,"startMs":0,"loops":[]}""")!!.isEmpty)
        assertFalse(KaraokeBackdrop.decode("""{"own":false,"loops":["a"]}""")!!.isEmpty)
        assertNull(KaraokeBackdrop.decode("nope"))
    }

    @Test
    fun `keeps its own video in step with the song`() {
        assertEquals(12_000L, KaraokeBackdrop(own = true, startMs = 2_000).videoAt(10_000))
        assertNull(KaraokeBackdrop(own = true, startMs = -1_500).videoAt(1_000))
        assertEquals(500L, KaraokeBackdrop(own = true, startMs = -1_500).videoAt(2_000))
        assertTrue(KaraokeBackdrop.isApart(10_000, 10_700))
        assertFalse(KaraokeBackdrop.isApart(10_000, 10_300))
    }
}
