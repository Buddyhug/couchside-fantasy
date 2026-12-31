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
import com.buddyhug.couchside.core.karaoke.PitchDetector
import com.buddyhug.couchside.core.karaoke.RangeFinder
import com.buddyhug.couchside.core.karaoke.VoiceRange
import com.buddyhug.couchside.core.karaoke.VoiceSound
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/** The singing coach: the range, the exercises, and what it says about a try. */
class CoachTests {
    private val hop = 23L
    private val hold = Drill(DrillKind.HOLD, 0, listOf(CoachNote(0, 4_000, 57)))
    private val jump = Drill(DrillKind.JUMP, 1, listOf(CoachNote(0, 1_400, 55), CoachNote(1_400, 1_400, 67)))

    /** Sings [drill] from the clock time 5,000 with [voice] giving the pitch at each moment, null for silence. */
    private fun sing(drill: Drill, voice: (Long) -> Double?): CoachTake {
        val ear = CoachEar(drill)
        var ms = 0L
        while (ms <= drill.lengthMs + 100 && !ear.done(5_000 + ms)) {
            ear.hear(5_000 + ms, VoiceSound(voice(ms)))
            ms += hop
        }
        return ear.take()
    }

    @Test
    fun `a steady note is right on it, in any octave`() {
        for (octave in listOf(-12, 0, 12)) {
            val take = sing(hold) { 57.05 + octave }
            assertNull(take.fault)
            assertTrue(take.onNote >= 95, "${take.onNote}")
            assertEquals(5, take.off)
            assertEquals("Right on it!", take.said)
        }
    }

    @Test
    fun `vibrato around the note is on the note`() {
        val take = sing(hold) { 57 + 0.8 * sin(2 * PI * 5.5 * it / 1000) }
        assertNull(take.fault)
        assertTrue(take.onNote >= 90, "${take.onNote}")
    }

    @Test
    fun `says what went wrong`() {
        assertEquals(CoachFault.LOW, sing(hold) { 56.5 }.fault)
        assertEquals(CoachFault.HIGH, sing(hold) { 57.5 }.fault)
        assertEquals(CoachFault.SINK, sing(hold) { 57.1 - it / 4_000.0 }.fault)
        assertEquals(CoachFault.RISE, sing(hold) { 56.9 + it / 4_000.0 }.fault)
        assertEquals(CoachFault.SCOOP, sing(hold) { if (it < 220) 55.5 + it / 220.0 * 1.2 else 57.0 }.fault)
        assertEquals(CoachFault.SHAKY, sing(hold) { 57 + 0.6 * sin(2 * PI * it / 1_300) }.fault)
        assertEquals(CoachFault.SHORT, sing(hold) { if (it < 1_800) 57.0 else null }.fault)
        assertEquals(CoachFault.NOT_HEARD, sing(hold) { null }.fault)
        assertEquals(CoachFault.LOST, sing(hold) { 61.0 }.fault)
    }

    @Test
    fun `a jump of an octave has to be sung`() {
        assertNull(sing(jump) { if (it < 1_450) 55.0 else 67.0 }.fault)
        assertEquals(CoachFault.TOP_LOW, sing(jump) { if (it < 1_450) 55.0 else 66.3 }.fault)
        // Longer on the high note than the low one, which was right.
        assertEquals(CoachFault.TOP_LOW, sing(jump) { if (it < 1_300) 55.0 else 66.45 }.fault)
        assertEquals(CoachFault.LOW, sing(jump) { if (it < 1_450) 54.45 else 66.45 }.fault)
        // Staying on the low note isn't the high one an octave down.
        assertTrue(sing(jump) { 55.0 }.onNote <= 55)
    }

    @Test
    fun `starts with the singer, not with a cough, and ends when they stop`() {
        val ear = CoachEar(hold)
        ear.hear(1_000, VoiceSound(57.0))
        ear.hear(1_023, VoiceSound(null))
        assertNull(ear.at(1_100))
        for (i in 0..20) ear.hear(3_000 + i * hop, VoiceSound(57.0))
        assertEquals(500, ear.at(3_500))
        assertFalse(ear.done(3_600))
        assertTrue(ear.done(5_100))
    }

    @Test
    fun `finds a range from slides, without the odd slip of an octave`() {
        val finder = RangeFinder()
        assertNull(finder.range)
        var midi = 57.0
        while (midi > 43) { finder.hear(midi); midi -= 0.1 }
        finder.hear(31.0)
        finder.hear(31.0)
        finder.hear(null)
        midi = 57.0
        while (midi < 67) { finder.hear(midi); midi += 0.1 }
        assertEquals(VoiceRange(44, 66), finder.range)
        assertEquals("G#2 to F#4", finder.range!!.label)
        assertNull(RangeFinder().apply { repeat(200) { hear(57.0) } }.range)
    }

    @Test
    fun `every exercise stays inside the voice`() {
        for (range in listOf(VoiceRange(45, 50), VoiceRange(44, 66), VoiceRange(55, 79))) for (level in 0..Drill.TOP_LEVEL) for (kind in DrillKind.exercises) {
            repeat(40) {
                val drill = Drill.of(kind, range, level, Random(it))
                assertTrue(drill.lowest >= range.low && drill.highest <= range.high, "$kind at $level in $range: $drill")
                assertTrue(drill.notes.zipWithNext().all { (a, b) -> a.endMs == b.startMs })
            }
        }
    }

    @Test
    fun `the coach's own notes are in tune, to a few cents`() {
        val rate = 44_100
        val yin = PitchDetector(rate)
        for (midi in listOf(45, 57, 69, 76)) {
            val pcm = CoachSound.pcm(Drill(DrillKind.MATCH, 0, listOf(CoachNote(0, 1_000, midi))), rate)
            val hz = yin.pitchHz(FloatArray(2048) { pcm[20_000 + it] / 32768f })!!
            assertTrue(abs(PitchDetector.midiOf(hz) - midi) < 0.05, "$midi heard as ${PitchDetector.midiOf(hz)}")
            assertTrue(pcm.maxOf { abs(it.toInt()) } in 10_000..32_000)
            assertTrue(abs(pcm.first().toInt()) < 50 && abs(pcm.last().toInt()) < 700)
        }
    }

    @Test
    fun `levels follow how it goes, and a session is kept`() {
        fun takes(kind: DrillKind, on: Int, fault: CoachFault? = null) = List(3) { CoachTake(kind, on, 100 - on, 0, fault) }
        val all = takes(DrillKind.SLIDE, 90) + takes(DrillKind.MATCH, 90) + takes(DrillKind.HOLD, 50, CoachFault.SINK)
        val after = CoachProgress().after(all, at = 7, session = true)
        assertEquals(1, after.level(DrillKind.MATCH))
        assertEquals(0, after.level(DrillKind.HOLD))
        assertEquals(0, after.level(DrillKind.SLIDE))
        // Sessions are compared by their single notes, which are in all of them.
        assertEquals(10, after.sessions.single().off)
        val said = CoachSummary.of(all)!!
        assertEquals(DrillKind.MATCH, said.best)
        assertEquals(CoachFault.SINK, said.work)
        assertEquals(0, after.after(takes(DrillKind.MATCH, 10), 8, session = false).level(DrillKind.MATCH))
        assertEquals(1, after.after(takes(DrillKind.MATCH, 60), 8, session = false).sessions.size)
        assertNull(CoachSummary.of(takes(DrillKind.MATCH, 0, CoachFault.NOT_HEARD)))
        val json = BridgeProtocol.json
        assertEquals(after, json.decodeFromString(CoachProgress.serializer(), json.encodeToString(CoachProgress.serializer(), after)))
    }
}
