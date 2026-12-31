package com.buddyhug.couchside.core.karaoke

import kotlin.math.abs
import kotlin.math.roundToInt

/** Where the coach's opinion of a sung song starts. All guesses until real singers have tried them: change them here. */
object SongLimits {
    /** A line heard for less than this share of its notes wasn't really sung. */
    const val SUNG = 0.3

    /** A line on its notes this much of the time, out of 100, needs no practice. */
    const val GOOD = 85

    /** Off by this much, in cents, over the whole song. */
    const val LEAN = 30.0

    /** High notes this much lower than the rest, in cents. */
    const val TOP = 25.0

    /** This far off, in cents, the tune itself got away. */
    const val AWAY = 150.0

    /** Lines whose last note stopped early, as a share of those with a last note long enough to tell. */
    const val ENDS = 0.5
}

/** The one thing to say after a song. */
enum class SongTip(val said: String, val advice: String) {
    ENDS("Your lines stopped early.", "Breathe in before each line, and keep the last word going right to its end."),
    TOP_LOW("Your high notes landed low.", "Think of each high note just before you get there, and give it more air."),
    LOW("You sang a little low.", "Listen for the tune in your head first, then aim a touch higher."),
    HIGH("You sang a little high.", "Ease off and sing it softer. Pushing makes notes go high."),
    AWAY("Some of the tune got away.", "Take it one line at a time, slowly, and it will stick."),
    GOOD("You were on the notes nearly all the way.", "Next time, turn the singer down and carry it yourself."),
}

/** A line of a song to practice, [shift] semitones from where it's written: the octave it was sung in. */
data class SongLine(val line: NoteLine, val shift: Int, val onNote: Int) {
    /** Twice slowly, then three times as fast as in the song. */
    fun drills(): List<Drill> = List(2) { drill(SLOWLY) } + List(3) { drill(1.0) }

    private fun drill(slower: Double): Drill {
        val from = line.notes.first().startMs
        fun at(ms: Long) = ((ms - from) * slower).toLong()
        return Drill(
            DrillKind.LINE,
            level = 0,
            notes = line.notes.map { CoachNote(at(it.startMs), at(it.endMs) - at(it.startMs), it.pitch + shift) },
            line = DrillLine(line.text, line.notes.map { it.text.replace("~", "").trim() }, slow = slower > 1),
        )
    }

    private companion object {
        const val SLOWLY = 1.5
    }
}

/** What the coach says after a song: a tip, and the line that needs practice most, if any does. */
data class SongHelp(val tip: SongTip, val hardest: SongLine?)

/** Listens to one singer through a whole song, for what to say about it afterwards. */
class SongEar(private val notes: KaraokeNotes) {
    private class Sound(val ms: Long, val midi: Double)

    private val heard = List(notes.lines.size) { mutableListOf<Sound>() }

    /** The mic heard [midi], or nothing, when the song was at [ms]. */
    fun hear(ms: Long, midi: Double?) {
        if (midi == null) return
        // Someone a moment behind is still on the line before.
        val at = notes.lines.indexOfLast { ms >= it.startMs - SLACK_MS }
        if (at >= 0 && ms <= notes.lines[at].endMs + SLACK_MS) heard[at] += Sound(ms, midi)
    }

    /** One moment of a line: which note it was on, how far off it in cents, and how long it lasted. */
    private class Off(val note: Int, val cents: Double, val lasted: Long)

    private class Sung(val line: NoteLine, val shift: Int, val offs: List<Off>, val onNote: Int, val lastMs: Long)

    private fun sung(line: NoteLine, sounds: List<Sound>): Sung? {
        // Only lines with a tune all through: nothing spoken, nothing free.
        if (line.notes.size < 2 || line.notes.any { it.kind != "normal" && it.kind != "golden" }) return null
        val asked = line.notes.sumOf { it.durMs }
        if (asked < LEAST_MS || sounds.size < 4) return null
        val shift = (median(sounds.map { s -> s.midi - near(line, s.ms).minBy { abs(line.notes[it].startMs - s.ms) }.let { line.notes[it].pitch } }) / 12).roundToInt() * 12
        val offs = sounds.mapIndexedNotNull { i, s ->
            val best = near(line, s.ms).minBy { abs(s.midi - shift - line.notes[it].pitch) }
            Off(best, (s.midi - shift - line.notes[best].pitch) * 100, if (i == 0) 0 else (s.ms - sounds[i - 1].ms).coerceIn(0, 60))
        }
        if (offs.sumOf { it.lasted } < asked * SongLimits.SUNG) return null
        // As close as the song's own score asks for.
        val on = (100.0 * offs.filter { abs(it.cents) <= 100 }.sumOf { it.lasted } / asked).roundToInt().coerceIn(0, 100)
        return Sung(line, shift, offs, on, sounds.last().ms)
    }

    /** The notes that could be meant at [ms]: a little early or late is still on time. */
    private fun near(line: NoteLine, ms: Long): List<Int> =
        listOf(ms - SLACK_MS, ms, ms + SLACK_MS).map { at -> line.notes.indexOfLast { at >= it.startMs }.coerceAtLeast(0) }.distinct()

    /** Null when too little was sung to say anything. */
    fun help(): SongHelp? {
        val lines = notes.lines.mapIndexedNotNull { i, line -> sung(line, heard[i]) }
        if (lines.size < 2) return null
        val hardest = lines.minBy { it.onNote }.takeIf { it.onNote < SongLimits.GOOD }
        return SongHelp(tip(lines, hardest != null), hardest?.let { SongLine(it.line, it.shift, it.onNote) })
    }

    private fun tip(lines: List<Sung>, more: Boolean): SongTip {
        val all = lines.flatMap { it.offs }.map { it.cents }
        val lean = median(all)
        val away = median(all.map { abs(it) })
        val tops = mutableListOf<Double>()
        val rest = mutableListOf<Double>()
        for (sung in lines) for (off in sung.offs) {
            val high = sung.line.highest - sung.line.lowest >= WIDE && sung.line.notes[off.note].pitch >= sung.line.highest - 1
            (if (high) tops else rest) += off.cents
        }
        val ends = lines.filter { it.line.notes.last().durMs >= LONG_MS }
        val early = ends.count { sung -> sung.line.notes.last().let { sung.lastMs < it.startMs + it.durMs / 2 } }
        return when {
            away > SongLimits.AWAY -> SongTip.AWAY
            tops.size >= ENOUGH && rest.size >= ENOUGH && median(tops) < -SongLimits.LEAN && median(tops) < median(rest) - SongLimits.TOP -> SongTip.TOP_LOW
            lean < -SongLimits.LEAN -> SongTip.LOW
            lean > SongLimits.LEAN -> SongTip.HIGH
            ends.size >= 2 && early >= ends.size * SongLimits.ENDS -> SongTip.ENDS
            more && lines.map { it.onNote }.average() < SongLimits.GOOD -> SongTip.AWAY
            else -> SongTip.GOOD
        }
    }

    private companion object {
        /** This early or late is on time: mics and speakers have delays of their own. */
        const val SLACK_MS = 150L
        const val LEAST_MS = 800L
        const val LONG_MS = 500L

        /** Semitones from a line's lowest note to its highest for it to have high notes. */
        const val WIDE = 4

        /** Sounds, 23 ms each, to say something about. */
        const val ENOUGH = 20
    }
}
