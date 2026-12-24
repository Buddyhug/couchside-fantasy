package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeWords
import com.buddyhug.couchside.core.karaoke.PitchDetector
import com.buddyhug.couchside.core.karaoke.SingScorer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.sin

/** Sing mode: notes from the bridge, pitch from the mic, and the score. */
class KaraokeSingTests {
    private val rate = 44_100

    private fun tone(hz: Double, n: Int = 2048, loud: Double = 0.5) =
        FloatArray(n) { i -> (loud * (sin(2 * PI * hz * i / rate) + 0.3 * sin(4 * PI * hz * i / rate))).toFloat() }

    @Test
    fun `hears the pitch of a voice-like tone and nothing in silence`() {
        val yin = PitchDetector(rate)
        for (hz in listOf(98.0, 220.0, 261.63, 440.0, 880.0)) {
            val heard = yin.pitchHz(tone(hz))
            assertNotNull(heard, "at $hz Hz")
            assertEquals(hz, heard!!, hz * 0.01, "at $hz Hz")
        }
        assertNull(yin.pitchHz(FloatArray(2048)))
        assertNull(yin.pitchHz(tone(220.0, loud = 0.001)))
        assertEquals(69.0, PitchDetector.midiOf(440.0), 1e-9)
        assertEquals(60.0, PitchDetector.midiOf(261.63), 0.01)
    }

    private val notes = KaraokeNotes.decode(
        """{"found":true,"duet":false,"lines":[{"startMs":1000,"endMs":3000,"notes":[
            {"startMs":1000,"durMs":1000,"pitch":60,"text":"We","kind":"normal"},
            {"startMs":2000,"durMs":500,"pitch":64,"text":" left","kind":"golden"},
            {"startMs":2500,"durMs":500,"pitch":50,"text":" oh","kind":"freestyle"}]}]}""",
    )!!

    @Test
    fun `scores time on pitch in any octave, golden notes double, freestyle free`() {
        // 1000 ms normal + 500 ms golden x2 = 2000 to earn.
        assertEquals(2000, notes.totalWeight)
        val scorer = SingScorer(notes)
        var ms = 1000L
        while (ms < 2000) {
            ms += 40
            scorer.hear(ms, 48.2) // an octave down, 20 cents off: counts
        }
        assertEquals(4800, scorer.score)
        assertEquals(60.2, scorer.shownPitch!!, 0.001)
        while (ms < 2500) {
            ms += 40
            scorer.hear(ms, 66.5) // 2.5 semitones off the golden note: no
        }
        while (ms < 3000) {
            ms += 40
            scorer.hear(ms, 40.0) // freestyle
        }
        assertEquals(4800, scorer.score)
        assertTrue(scorer.hits.containsKey(0 to 0))
        assertEquals("Good singer", SingScorer.rating(scorer.score))
    }

    @Test
    fun `semitones off folds octaves, and the line on screen moves on`() {
        assertEquals(1.0, SingScorer.semitonesOff(71.0, 60), 1e-9)
        assertEquals(0.0, SingScorer.semitonesOff(84.0, 60), 1e-9)
        assertEquals(6.0, SingScorer.semitonesOff(66.0, 60), 1e-9)
        assertEquals(0, notes.lineAt(0))
        assertEquals(0, notes.lineAt(5000))
    }

    @Test
    fun `words setting cycles and reads old values as both`() {
        assertEquals(KaraokeWords.LINE, KaraokeWords.NOTES.next())
        assertEquals(KaraokeWords.NOTES, KaraokeWords.BOTH.next())
        assertEquals(KaraokeWords.BOTH, KaraokeWords.of(null))
        assertTrue(KaraokeWords.BOTH.onNotes && KaraokeWords.BOTH.asLine)
    }
}
