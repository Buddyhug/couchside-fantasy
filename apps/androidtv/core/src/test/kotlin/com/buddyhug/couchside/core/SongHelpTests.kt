package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.karaoke.CoachEar
import com.buddyhug.couchside.core.karaoke.CoachFault
import com.buddyhug.couchside.core.karaoke.CoachProgress
import com.buddyhug.couchside.core.karaoke.CoachSound
import com.buddyhug.couchside.core.karaoke.CoachSummary
import com.buddyhug.couchside.core.karaoke.CoachTake
import com.buddyhug.couchside.core.karaoke.Drill
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.NoteLine
import com.buddyhug.couchside.core.karaoke.SongEar
import com.buddyhug.couchside.core.karaoke.SongHelp
import com.buddyhug.couchside.core.karaoke.SongTip
import com.buddyhug.couchside.core.karaoke.SungNote
import com.buddyhug.couchside.core.karaoke.VoiceSound
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The singing coach after a song: its tip, the hardest line, and practice on it. */
class SongHelpTests {
    /** Four lines of a made-up song, 4 s each: short notes, a gap, a high one and a long last one. */
    private val song = KaraokeNotes(found = true, lines = List(4) { l ->
        val from = 1_000L + l * 4_000
        val notes = listOf(60 to 300L, 62 to 300L, 64 to 300L, 67 to 600L, 64 to 900L).let { tune ->
            var at = from
            tune.mapIndexed { i, (pitch, dur) -> SungNote(at, dur, pitch, "w$i ").also { at += dur + if (i == 2) 200 else 0 } }
        }
        NoteLine(from, notes.last().endMs, notes)
    })

    /** Sings the song with [voice] giving the pitch for a line, a note and a time, or null for silence, [late] ms behind. */
    private fun sing(notes: KaraokeNotes = song, late: Long = 0, voice: (Int, SungNote, Long) -> Double?): SongHelp? {
        val ear = SongEar(notes)
        for (ms in 0L..18_000 step 23) {
            val at = ms - late
            val line = notes.lines.indexOfFirst { at in it.startMs until it.endMs }
            val note = notes.lines.getOrNull(line)?.notes?.firstOrNull { at in it.startMs until it.endMs }
            ear.hear(ms, note?.let { voice(line, it, at) })
        }
        return ear.help()
    }

    @Test
    fun `sung well, in any octave and a little late, there's nothing to practice`() {
        for (octave in listOf(-12, 0, 12)) for (late in listOf(0L, 120L)) {
            val help = sing(late = late) { _, note, _ -> note.pitch + octave + 0.1 }!!
            assertEquals(SongTip.GOOD, help.tip)
            assertNull(help.hardest)
        }
    }

    @Test
    fun `finds the hardest line, in the octave it was sung in`() {
        val help = sing { line, note, _ -> note.pitch - 12 + if (line == 2 && note.pitch > 62) -2.0 else 0.0 }!!
        assertEquals(song.lines[2], help.hardest!!.line)
        assertEquals(-12, help.hardest!!.shift)
        // A line nobody sang isn't the hardest one: they were resting, or it was somebody else's.
        val rested = sing { line, note, _ -> if (line == 1) null else note.pitch + if (line == 3 && note.pitch > 62) -2.0 else 0.0 }!!
        assertEquals(song.lines[3], rested.hardest!!.line)
    }

    @Test
    fun `says the one thing that matters most`() {
        assertEquals(SongTip.TOP_LOW, sing { _, note, _ -> note.pitch - if (note.pitch == 67) 0.7 else 0.0 }!!.tip)
        assertEquals(SongTip.LOW, sing { _, note, _ -> note.pitch - 0.5 }!!.tip)
        assertEquals(SongTip.HIGH, sing { _, note, _ -> note.pitch + 0.5 }!!.tip)
        assertEquals(SongTip.ENDS, sing { _, note, at -> if (note.durMs == 900L && at > note.startMs + 300) null else note.pitch.toDouble() }!!.tip)
        assertEquals(SongTip.AWAY, sing { _, _, _ -> 57.0 }!!.tip)
    }

    @Test
    fun `says nothing when hardly anything was sung, or nothing has a tune`() {
        assertNull(sing { _, _, _ -> null })
        assertNull(sing { line, note, _ -> if (line == 0) note.pitch.toDouble() else null })
        val rap = song.copy(lines = song.lines.map { l -> l.copy(notes = l.notes.map { it.copy(kind = "rap") }) })
        assertNull(sing(rap) { _, note, _ -> note.pitch.toDouble() })
        assertNull(SongEar(KaraokeNotes()).apply { hear(100, 60.0) }.help())
    }

    private fun practise(drill: Drill, voice: (Long) -> Double?): CoachTake {
        val ear = CoachEar(drill)
        var ms = 0L
        while (ms <= drill.lengthMs + 100 && !ear.done(5_000 + ms)) {
            ear.hear(5_000 + ms, VoiceSound(voice(ms)))
            ms += 23
        }
        return ear.take()
    }

    @Test
    fun `practices the line slowly, then as in the song`() {
        val line = sing { line, note, _ -> note.pitch - 12 + if (line == 2) -2.0 * (note.pitch - 60) / 4 else 0.0 }!!.hardest!!
        val drills = line.drills()
        assertEquals(listOf(true, true, false, false, false), drills.map { it.line!!.slow })
        val quick = drills.last()
        assertEquals(2_600, quick.lengthMs)
        assertEquals(3_900, drills.first().lengthMs)
        assertEquals(listOf(48, 50, 52, 55, 52), quick.notes.map { it.midi })
        assertEquals("w0 w1 w2 w3 w4", quick.about)
        // The gap in it is quiet.
        val pcm = CoachSound.pcm(quick, 48_000)
        assertEquals(0, pcm[48 * 1_000].toInt())

        fun tune(ms: Long, d: Drill) = d.notes[d.noteAt(ms.coerceAtLeast(0))].takeIf { ms < it.endMs }?.midi?.toDouble()
        for (drill in listOf(drills.first(), quick)) {
            for (behind in listOf(0L, 100L)) {
                val good = practise(drill) { tune(it - behind, drill) }
                assertNull(good.fault, "$behind: $good")
                assertTrue(good.onNote >= 85, "$good")
            }
            assertEquals(CoachFault.LOW, practise(drill) { ms -> tune(ms, drill)?.minus(0.5) }.fault)
            assertEquals(CoachFault.TOP_LOW, practise(drill) { ms -> tune(ms, drill)?.let { if (it == 55.0) 54.2 else it } }.fault)
            assertEquals(CoachFault.SHORT, practise(drill) { ms -> if (ms < 700) tune(ms, drill) else null }.fault)
        }
        // It's the song's, so the exercises' levels and sessions stay as they are.
        val takes = drills.map { d -> practise(d) { tune(it, d) } }
        val first = practise(drills[0]) { drills[0].notes[0].midi.toDouble() }
        val said = CoachSummary.of(listOf(first) + takes.drop(1))!!.well
        assertTrue(said.startsWith("Your hardest line: you went from ${first.onNote}% on its notes to "), said)
        assertEquals(CoachProgress(), CoachProgress().after(takes, 9, session = false))
    }
}
