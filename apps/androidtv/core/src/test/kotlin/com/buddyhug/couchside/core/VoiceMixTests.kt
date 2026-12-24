package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.PitchDetector
import com.buddyhug.couchside.core.karaoke.VoiceEffects
import com.buddyhug.couchside.core.karaoke.VoiceMix
import com.buddyhug.couchside.core.karaoke.VoiceTune
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VoiceMixTests {
    private val rate = 48_000

    /** As loud as it was sent, with nothing added. */
    private val plain = VoiceMix(mic = 71, echo = 0, tune = VoiceTune.OFF)

    private fun tone(hz: Double, seconds: Double = 1.0, loud: Double = 0.4) =
        ShortArray((rate * seconds).toInt()) { (sin(2 * PI * hz * it / rate) * loud * 32767).toInt().toShort() }

    /** Through the effects 5 ms at a time, as the TV does it. */
    private fun through(sound: ShortArray, mix: VoiceMix): FloatArray {
        val effects = VoiceEffects(rate)
        val all = FloatArray(sound.size)
        val step = FloatArray(240)
        for (start in 0..sound.size - 240 step 240) {
            step.fill(0f)
            effects.add(sound, start, 1, 240, mix, step)
            step.copyInto(all, start)
        }
        return all
    }

    private fun pitch(sound: FloatArray): Double =
        PitchDetector.midiOf(PitchDetector(rate).pitchHz(sound.copyOfRange(sound.size - 4096, sound.size))!!)

    private fun steepest(sound: FloatArray) = (rate / 2 until sound.size).maxOf { abs(sound[it] - sound[it - 1]) }

    @Test
    fun `leaves the voice alone with everything off`() {
        val out = through(tone(446.0), plain)
        assertEquals(PitchDetector.midiOf(446.0), pitch(out), 0.03)
        assertEquals(0.4f, out.drop(rate / 2).maxOf { abs(it) }, 0.02f)
    }

    @Test
    fun `strong tuning lands on the note, from above and below, high and low`() {
        for ((sung, note) in listOf(446.0 to 69, 434.0 to 69, 113.0 to 45, 107.5 to 45, 700.0 to 77)) {
            assertEquals(note.toDouble(), pitch(through(tone(sung), plain.copy(tune = VoiceTune.STRONG))), 0.06, "$sung Hz")
        }
    }

    @Test
    fun `light tuning goes halfway`() {
        val sung = PitchDetector.midiOf(450.0)
        assertEquals(69 + (sung - 69) / 2, pitch(through(tone(450.0), plain.copy(tune = VoiceTune.LIGHT))), 0.06)
    }

    @Test
    fun `tuning doesn't click`() {
        for (hz in listOf(113.0, 225.0, 446.0)) {
            val bare = steepest(through(tone(hz), plain))
            assertTrue(steepest(through(tone(hz), plain.copy(tune = VoiceTune.STRONG))) < bare * 1.25f, "$hz Hz")
        }
    }

    @Test
    fun `echo comes back after the voice stops, and dies away`() {
        val sound = tone(300.0, 0.2) + ShortArray(rate * 3)
        val dry = through(sound, plain)
        val wet = through(sound, plain.copy(echo = 100))
        fun loudest(from: Double, to: Double, of: FloatArray) = ((rate * from).toInt() until (rate * to).toInt()).maxOf { abs(of[it]) }
        assertTrue(loudest(0.23, 0.4, dry) < 0.001f)
        assertTrue(loudest(0.23, 0.4, wet) > 0.08f)
        assertTrue(loudest(2.5, 3.0, wet) < 0.005f)
    }

    @Test
    fun `the mic's level goes from silence to twice as loud`() {
        assertEquals(0f, through(tone(300.0), plain.copy(mic = 0)).maxOf { abs(it) })
        assertEquals(0.8f, through(tone(300.0), plain.copy(mic = 100)).drop(rate / 2).maxOf { abs(it) }, 0.03f)
    }

    @Test
    fun `shouting is rounded off and never wraps`() {
        assertEquals(32767, VoiceEffects.sample(9f).toInt())
        assertEquals(-32767, VoiceEffects.sample(-9f).toInt())
        assertEquals(16383, VoiceEffects.sample(0.5f).toInt())
        assertTrue(VoiceEffects.sample(1f) > VoiceEffects.sample(0.9f))
    }

    @Test
    fun `reads one mic of two`() {
        val both = ShortArray(960) { if (it % 2 == 0) 0 else 10_000 }
        val left = FloatArray(480)
        val right = FloatArray(480)
        VoiceEffects(rate).add(both, 0, 2, 480, plain, left)
        VoiceEffects(rate).add(both, 1, 2, 480, plain, right)
        assertEquals(0f, left.max())
        assertTrue(right.max() > 0.05f)
    }
}
