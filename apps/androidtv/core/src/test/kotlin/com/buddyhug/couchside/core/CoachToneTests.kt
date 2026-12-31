package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.karaoke.CoachEar
import com.buddyhug.couchside.core.karaoke.CoachFault
import com.buddyhug.couchside.core.karaoke.CoachNote
import com.buddyhug.couchside.core.karaoke.CoachProgress
import com.buddyhug.couchside.core.karaoke.CoachSound
import com.buddyhug.couchside.core.karaoke.CoachSummary
import com.buddyhug.couchside.core.karaoke.CoachTake
import com.buddyhug.couchside.core.karaoke.Drill
import com.buddyhug.couchside.core.karaoke.DrillKind
import com.buddyhug.couchside.core.karaoke.ToneAsk
import com.buddyhug.couchside.core.karaoke.ToneTake
import com.buddyhug.couchside.core.karaoke.VoiceMeter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** The singing coach's tone exercises, sung as sound: made-up voices go through [VoiceMeter], as the mic's do. */
class CoachToneTests {
    private val rate = 44_100
    private val hop = 1_024
    private val window = 2_048

    /** A voice at one moment. [db] is louder or softer, [ring] tilts it up from 1 to 3 kHz, in dB. */
    private class Sung(val midi: Double, val db: Double = 0.0, val ring: Double = 0.0)

    private fun gain(db: Double) = 10.0.pow(db / 20)

    /** Sings [drill] with [voice] giving each moment, null for silence, with a little breath in it. */
    private fun sing(drill: Drill, normal: ToneTake? = null, voice: (Double) -> Sung?): CoachTake {
        val breath = Random(4)
        var turn = 0.0
        val sound = FloatArray((rate * (drill.lengthMs + 1_500) / 1000).toInt()) { i ->
            val now = voice(i * 1000.0 / rate)
            if (now == null) 0f else {
                val hz = 440 * 2.0.pow((now.midi - 69) / 12)
                turn += hz / rate
                var sum = 0.0
                for (h in 1..18) sum += sin(2 * PI * h * turn) / h.toDouble().pow(1.3) * gain(now.ring * ((h * hz - 1_000) / 2_000).coerceIn(0.0, 1.0))
                ((sum * 0.12 + (breath.nextDouble() - 0.5) * 0.004) * gain(now.db)).toFloat()
            }
        }
        val meter = VoiceMeter(rate)
        val ear = CoachEar(drill, normal)
        var end = window
        while (end <= sound.size) {
            val ms = 5_000 + end * 1000L / rate
            if (ear.done(ms)) break
            ear.hear(ms, meter.read(sound.copyOfRange(end - window, end)))
            end += hop
        }
        return ear.take()
    }

    private fun drill(kind: DrillKind, ms: Long, ask: ToneAsk? = null) = Drill(kind, 0, listOf(CoachNote(0, ms, 57)), ask)

    @Test
    fun `reads loudness and brightness, which don't hang on each other`() {
        val note = drill(DrillKind.BRIGHT, 3_000, ToneAsk.NORMAL)
        val plain = sing(note) { Sung(57.0) }.tone!!
        val loud = sing(note) { Sung(57.0, db = 10.0) }.tone!!
        val bright = sing(note) { Sung(57.0, ring = 6.0) }.tone!!
        assertEquals(10.0, loud.loud - plain.loud, 0.3)
        assertEquals(0.0, loud.ring - plain.ring, 0.3)
        assertEquals(4.0, bright.ring - plain.ring, 1.0)
        // A little higher or lower isn't another color.
        for (midi in listOf(56.7, 56.85, 57.15, 57.3)) assertEquals(plain.ring, sing(note) { Sung(midi) }.tone!!.ring, 0.8)
        assertNull(VoiceMeter(rate).read(FloatArray(window)).midi)
    }

    @Test
    fun `a long note, held, faded, uneven or cut short`() {
        val note = drill(DrillKind.LONG, 6_000)
        val good = sing(note) { Sung(57.0, db = 0.8 * sin(it / 500)) }
        assertNull(good.fault)
        assertTrue(good.tone!!.heldMs > 5_800, "${good.tone}")
        assertEquals("Held for 6.0 seconds", good.detail)
        assertEquals(CoachFault.FADED, sing(note) { Sung(57.0, db = -14 * it / 6_000) }.fault)
        assertEquals(CoachFault.UNEVEN, sing(note) { Sung(57.0, db = 6 * sin(2 * PI * it / 1_500)) }.fault)
        assertEquals(CoachFault.SINK, sing(note) { Sung(57.0 - it / 6_000) }.fault)
        val short = sing(note) { if (it < 4_000) Sung(57.0) else null }
        assertEquals(CoachFault.SHORT, short.fault)
        assertEquals(4_000.0, short.tone!!.heldMs.toDouble(), 80.0)
        assertEquals(CoachFault.NOT_HEARD, sing(note) { null }.fault)
    }

    @Test
    fun `a swell gets loud and soft again on one note`() {
        val note = drill(DrillKind.SWELL, 6_000)
        fun hill(ms: Double) = sin(PI * (ms / 6_000).coerceAtMost(1.0))
        val good = sing(note) { Sung(57.0, db = -16 + 16 * hill(it)) }
        assertNull(good.fault, "${good.tone}")
        assertTrue(abs(good.tone!!.movedCents) < 5)
        assertEquals(CoachFault.NO_SWELL, sing(note) { Sung(57.0, db = -3 + 3 * hill(it)) }.fault)
        assertEquals(CoachFault.UP_WITH_LOUD, sing(note) { Sung(57.0 + 0.6 * hill(it), db = -16 + 16 * hill(it)) }.fault)
        assertEquals(CoachFault.DOWN_WITH_LOUD, sing(note) { Sung(57.0 - 0.6 * hill(it), db = -16 + 16 * hill(it)) }.fault)
        // Louder and louder, and never back.
        assertEquals(CoachFault.NO_SWELL, sing(note) { Sung(57.0, db = -10 + 10 * it / 6_000) }.fault)
    }

    @Test
    fun `vibrato by its speed, width and evenness`() {
        val note = drill(DrillKind.VIBRATO, 4_500)
        fun wave(hz: Double, wide: Double = 0.5) = sing(note) { Sung(57 + wide * sin(2 * PI * hz * it / 1000)) }
        for (hz in listOf(4.8, 5.5, 6.5)) {
            val take = wave(hz)
            assertNull(take.fault, "$hz: ${take.tone}")
            assertEquals(hz, take.tone!!.waveHz, 0.25)
            assertEquals(50.0, take.tone.waveCents, 10.0)
        }
        assertEquals(CoachFault.NO_WAVE, wave(5.5, wide = 0.05).fault)
        assertEquals(CoachFault.SLOW_WAVE, wave(3.6).fault)
        assertEquals(CoachFault.FAST_WAVE, wave(8.4).fault)
        val steps = Random(3).let { r -> List(80) { r.nextDouble() - 0.5 } }
        assertEquals(CoachFault.ROUGH_WAVE, sing(note) { Sung(57 + 1.4 * steps[(it / 90).toInt()]) }.fault)
    }

    @Test
    fun `brighter and warmer are measured from their own sound`() {
        val own = sing(drill(DrillKind.BRIGHT, 3_000, ToneAsk.NORMAL)) { Sung(57.0) }
        assertNull(own.fault)
        fun ask(ask: ToneAsk, voice: Sung) = sing(drill(DrillKind.BRIGHT, 3_000, ask), own.tone) { voice }
        assertEquals("Yes, that's brighter.", ask(ToneAsk.BRIGHTER, Sung(57.0, ring = 6.0)).said)
        assertEquals("Yes, that's warmer.", ask(ToneAsk.WARMER, Sung(57.0, ring = -6.0)).said)
        assertEquals(CoachFault.NOT_BRIGHTER, ask(ToneAsk.BRIGHTER, Sung(57.0)).fault)
        assertEquals(CoachFault.NOT_WARMER, ask(ToneAsk.WARMER, Sung(57.0, ring = 6.0)).fault)
        assertEquals(CoachFault.ONLY_LOUDER, ask(ToneAsk.BRIGHTER, Sung(57.0, db = 9.0, ring = 6.0)).fault)
        assertEquals(CoachFault.ONLY_SOFTER, ask(ToneAsk.WARMER, Sung(57.0, db = -9.0, ring = -6.0)).fault)
        // An octave up is the note, but not the same sound.
        assertEquals(CoachFault.OTHER_NOTE, ask(ToneAsk.BRIGHTER, Sung(69.0, ring = 6.0)).fault)
    }

    @Test
    fun `the coach's own swell and vibrato are what it asks for`() {
        for (kind in listOf(DrillKind.SWELL, DrillKind.VIBRATO)) {
            val note = drill(kind, if (kind == DrillKind.SWELL) 6_000 else 4_500)
            val pcm = CoachSound.pcm(note, rate)
            val meter = VoiceMeter(rate)
            val ear = CoachEar(note)
            for (end in window..pcm.size step hop) ear.hear(5_000 + end * 1000L / rate, meter.read(FloatArray(window) { pcm[end - window + it] / 32768f }))
            val take = ear.take()
            assertNull(take.fault, "$kind: ${take.tone}")
        }
        // Nobody has to listen to all of a long note.
        assertEquals(2 * rate, CoachSound.pcm(drill(DrillKind.LONG, 15_000), rate).size)
    }

    @Test
    fun `a session warms up, compares, and picks what's needed most`() {
        val first = Drill.picked(CoachProgress())
        assertEquals(listOf(DrillKind.SLIDE, DrillKind.MATCH), first.take(2))
        assertEquals(2, first.drop(2).count { it.tone })
        assertEquals(6, first.size)
        fun takes(kind: DrillKind, on: Int) = List(3) { i -> if (kind.tone) CoachTake(kind, 0, 0, 0, if (i * 34 < on) null else CoachFault.FADED, ToneTake(heldMs = 5_000)) else CoachTake(kind, on, 20, 0, null) }
        val went = mapOf(DrillKind.HOLD to 90, DrillKind.STEPS to 40, DrillKind.JUMP to 95, DrillKind.BLIND to 50, DrillKind.LONG to 0, DrillKind.SWELL to 100, DrillKind.VIBRATO to 100, DrillKind.BRIGHT to 30)
        val known = CoachProgress().after(went.flatMap { (kind, on) -> takes(kind, on) }, at = 1, session = false)
        assertEquals(listOf(DrillKind.STEPS, DrillKind.BLIND, DrillKind.LONG, DrillKind.BRIGHT), Drill.picked(known).drop(2))
        assertEquals(5_000, known.longestMs)
        // What goes badly isn't all there ever is.
        var on = known
        val seen = mutableSetOf<DrillKind>()
        for (day in 2L..9) {
            val today = Drill.picked(on)
            seen += today
            on = on.after(today.flatMap { takes(it, went[it] ?: 80) }, at = day, session = true)
        }
        assertEquals(DrillKind.exercises.toSet(), seen)
        // The three colors are on one note.
        val colors = Drill.session(listOf(DrillKind.BRIGHT), CoachProgress(), Random(1))
        assertEquals(ToneAsk.entries, colors.map { it.ask })
        assertEquals(1, colors.map { it.notes }.toSet().size)
    }

    @Test
    fun `what was kept before tone came still reads, and a tone exercise by itself has no pitch to report`() {
        val old = BridgeProtocol.json.decodeFromString(CoachProgress.serializer(), """{"range":{"low":44,"high":66},"levels":{"MATCH":2},"sessions":[{"at":5,"off":30,"onNote":70}]}""")
        assertEquals(2, old.level(DrillKind.MATCH))
        val takes = listOf(CoachTake(DrillKind.LONG, 0, 0, 0, CoachFault.FADED, ToneTake(heldMs = 7_240)))
        val said = CoachSummary.of(takes)!!
        assertNull(said.pitch)
        assertEquals("Long note: you held a note for 7.2 seconds.", said.well)
        assertEquals(old.sessions, old.after(takes, 6, session = true).sessions)
    }
}
