package com.buddyhug.couchside.core.karaoke

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/** The notes a singer reaches without strain, as MIDI numbers. */
@Serializable
data class VoiceRange(val low: Int, val high: Int) {
    val span: Int get() = high - low

    /** "G2 to E4" */
    val label: String get() = "${noteName(low)} to ${noteName(high)}"

    companion object {
        /** Before anyone's range is known: notes most voices have, in one octave or another. */
        val COMMON = VoiceRange(50, 64)

        private val NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

        /** "A4" for 69. */
        fun noteName(midi: Int): String = NAMES[Math.floorMod(midi, 12)] + (Math.floorDiv(midi, 12) - 1)
    }
}

/** Finds a singer's range as they slide down and up. Only notes they pass through or stay on count, not one odd sound. */
class RangeFinder {
    private val counts = IntArray(128)
    private var last: Double? = null
    private var joined = 0

    /** What the mic heard, a MIDI number, or null for silence. */
    fun hear(midi: Double?) {
        val before = last
        last = midi
        if (midi == null || midi < 0 || midi > 126) {
            joined = 0
            return
        }
        // A detector's slip to the octave below or above is a jump. A voice slides.
        joined = if (before != null && abs(midi - before) < SLIDE) joined + 1 else 0
        if (joined >= JOINED) counts[midi.roundToInt()]++
    }

    /** The range so far, less its outermost notes, which are seldom comfortable. Null until enough was sung. */
    val range: VoiceRange?
        get() {
            val low = counts.indexOfFirst { it >= HELD }
            val high = counts.indexOfLast { it >= HELD }
            if (low < 0 || high - low < LEAST + 2) return null
            return VoiceRange(low + 1, high - 1)
        }

    private companion object {
        /** Semitones between two sounds, 23 ms apart, that are still one slide. */
        const val SLIDE = 2.5
        const val JOINED = 4
        const val HELD = 2

        /** Fewer notes than this isn't a range anyone has: they didn't slide far. */
        const val LEAST = 5
    }
}

/** One thing to sing: from [startMs] for [durMs], at [midi], or sliding from there to [toMidi]. */
data class CoachNote(val startMs: Long, val durMs: Long, val midi: Int, val toMidi: Int = midi) {
    val endMs: Long get() = startMs + durMs

    fun at(ms: Long): Double = midi + (toMidi - midi) * ((ms - startMs).toDouble() / durMs).coerceIn(0.0, 1.0)
}

/** The coach's exercises. */
enum class DrillKind(val label: String, val about: String, val tries: Int) {
    SLIDE("Warm up", "Follow the curve with your voice, like a slow siren.", 2),
    MATCH("Match the note", "Listen, then sing the same note.", 4),
    HOLD("Hold it", "Sing the note and keep it still until the end.", 3),
    STEPS("Steps", "Sing the notes one after another, as you heard them.", 3),
    JUMP("Jumps", "Two notes far apart. Go straight to the second one.", 3),
    BLIND("Eyes closed", "Your dot hides while you sing. Trust your ear.", 3),
}

/** One try at an exercise: the coach plays [notes], then the singer sings them. */
data class Drill(val kind: DrillKind, val level: Int, val notes: List<CoachNote>) {
    val lengthMs: Long get() = notes.last().endMs
    val lowest: Int get() = notes.minOf { minOf(it.midi, it.toMidi) }
    val highest: Int get() = notes.maxOf { maxOf(it.midi, it.toMidi) }

    /** How far off the note still counts, in cents: 100 is a semitone, one key of a piano. */
    val band: Int get() = if (kind == DrillKind.SLIDE) 150 else BANDS[level.coerceIn(0, BANDS.lastIndex)]

    fun noteAt(ms: Long): Int = notes.indexOfLast { ms >= it.startMs }.coerceAtLeast(0)

    companion object {
        private val BANDS = listOf(60, 45, 35, 25)
        val TOP_LEVEL = BANDS.lastIndex

        private val MAJOR = listOf(0, 2, 4, 5, 7)

        /** A [kind] of exercise somewhere a voice of [range] can sing it, harder with each [level]. */
        fun of(kind: DrillKind, range: VoiceRange, level: Int, random: Random = Random): Drill {
            fun line(each: Long, tones: List<Int>, root: Int) = tones.mapIndexed { i, it -> CoachNote(i * each, each, root + it) }
            return Drill(kind, level, when (kind) {
                DrillKind.SLIDE -> {
                    val wide = minOf(range.span, 12)
                    val root = root(range, wide, level, random)
                    listOf(CoachNote(0, 2_500, root, root + wide), CoachNote(2_500, 2_500, root + wide, root))
                }
                DrillKind.MATCH, DrillKind.BLIND -> listOf(CoachNote(0, 2_500, root(range, 0, level, random)))
                DrillKind.HOLD -> listOf(CoachNote(0, 4_000L + 1_000 * level.coerceIn(0, TOP_LEVEL), root(range, 0, level, random)))
                DrillKind.STEPS -> {
                    val up = MAJOR.take(if (level >= 2) 5 else 3).filter { it <= range.span }
                    line(if (level >= 2) 700 else 900, up + up.dropLast(1).reversed(), root(range, up.last(), level, random))
                }
                DrillKind.JUMP -> {
                    val wide = minOf(listOf(5, 7, 9, 12)[level.coerceIn(0, TOP_LEVEL)], range.span)
                    line(1_400, listOf(0, wide), root(range, wide, level, random))
                }
            })
        }

        /** Where an exercise [wide] semitones high starts: around the middle of the voice at first, anywhere in it later. */
        private fun root(range: VoiceRange, wide: Int, level: Int, random: Random): Int {
            val room = (range.span - wide).coerceAtLeast(0)
            val trim = if (level == 0) room / 4 else 0
            return range.low + trim + random.nextInt(room - 2 * trim + 1)
        }

        /** A whole session: each exercise's tries, at the singer's level for it. */
        fun session(kinds: List<DrillKind>, progress: CoachProgress, random: Random = Random): List<Drill> =
            kinds.flatMap { kind -> List(kind.tries) { of(kind, progress.range ?: VoiceRange.COMMON, progress.level(kind), random) } }
    }
}

/** What went wrong in a try, if anything: what to say about it, and what to do. */
enum class CoachFault(val said: String, val advice: String) {
    NOT_HEARD("The mic didn't hear you.", "Sing a little louder, or hold the mic closer."),
    SHORT("You stopped before the end.", "Breathe in low and slow first, then let the air out gently."),
    TOP_LOW("The high note landed low.", "Think of the high note before you leave the low one."),
    SINK("You started well, then sank.", "Keep the air moving right to the end. Notes sink when breath runs out."),
    RISE("You started well, then crept up.", "Loosen your jaw and shoulders, and sing it a bit softer."),
    LOW("You sang a little low.", "Listen for the note in your head first, then aim a touch higher."),
    HIGH("You sang a little high.", "Ease off and sing it softer. Pushing makes a note go high."),
    SCOOP("You slid up into the note.", "Hear the note before you open your mouth, and start right on it."),
    SHAKY("Close, but it wobbled.", "Stand tall and sing on a steady stream of air."),
    LOST("That one got away.", "Listen once more and hum it first."),
}

/** How one try went. Everything in cents, where 100 is a semitone: below zero is low. */
data class CoachTake(
    val kind: DrillKind,
    /** How much of the time was spent on the note, out of 100. */
    val onNote: Int,
    /** How far off they usually were, either way. */
    val off: Int,
    /** Which way they leaned. */
    val lean: Int,
    val fault: CoachFault?,
) {
    /** A few words about it, good or not. */
    val said: String
        get() = fault?.said ?: when {
            kind == DrillKind.SLIDE -> "Nice and smooth."
            onNote >= 85 -> "Right on it!"
            else -> "Good, that's the note."
        }
}

/**
 * Listens to one try at [drill]. The time starts with the singer, not the clock, so nobody has to come in on
 * a count. Any octave will do, but the same one all through.
 */
class CoachEar(private val drill: Drill) {
    private class Heard(val ms: Long, val midi: Double)

    private val heard = ArrayList<Heard>()
    private val opening = ArrayList<Heard>()
    private var began: Long? = null
    private var lastVoice = 0L

    /** What was sung so far, by time since they began, in the octave of the exercise. */
    val trail: List<Pair<Long, Float>> get() = heard.map { it.ms to (it.midi + shift).toFloat() }

    /** The last of [trail]. */
    val latest: Pair<Long, Float>? get() = heard.lastOrNull()?.let { it.ms to (it.midi + shift).toFloat() }

    private var shift = 0

    /** Where they are in the exercise at the clock time [now], or null when they haven't begun. */
    fun at(now: Long): Long? = began?.let { now - it }

    /** The mic heard [midi], or nothing, at the clock time [now]. */
    fun hear(now: Long, midi: Double?) {
        if (midi == null) {
            opening.clear()
            return
        }
        lastVoice = now
        val start = began
        if (start == null) {
            // A cough, or the last of the coach's own note, isn't the start.
            opening += Heard(now, midi)
            if (opening.size < OPENING) return
            began = opening.first().ms
            opening.forEach { heard += Heard(it.ms - opening.first().ms, it.midi) }
        } else {
            if (now - start > drill.lengthMs) return
            heard += Heard(now - start, midi)
        }
        // The octave settles early on and stays, or a jump of an octave would look like none.
        if (heard.size <= SETTLING) shift = octave()
    }

    /** They reached the end, or stopped singing a while ago. */
    fun done(now: Long): Boolean {
        val start = began ?: return false
        return now - start >= drill.lengthMs || now - lastVoice > GAVE_UP_MS
    }

    private fun target(ms: Long) = drill.notes[drill.noteAt(ms)].at(ms)

    private fun octave(): Int = (-median(heard.map { it.midi - target(it.ms) }) / 12).roundToInt() * 12

    fun take(): CoachTake {
        val lost = CoachTake(drill.kind, 0, 0, 0, CoachFault.NOT_HEARD)
        if (heard.isEmpty()) return lost
        val shift = octave()
        // How far off each moment was, once a wave in the voice is evened out: vibrato around the note is on the note.
        class Off(val ms: Long, val note: Int, val cents: Double, val lasted: Long)
        val raw = heard.map { Off(it.ms, drill.noteAt(it.ms), (it.midi + shift - target(it.ms)) * 100, 0) }
        val evened = raw.mapIndexed { i, it ->
            var sum = 0.0
            var n = 0
            var from = i
            while (from > 0 && it.ms - raw[from - 1].ms <= EVEN_MS) from--
            var j = from
            while (j < raw.size && raw[j].ms - it.ms <= EVEN_MS) {
                if (raw[j].note == it.note) {
                    sum += raw[j].cents
                    n++
                }
                j++
            }
            Off(it.ms, it.note, sum / n, if (i == 0) 0 else (it.ms - raw[i - 1].ms).coerceAtMost(60))
        }
        // Getting to a note takes a moment, which isn't held against them.
        val settled = evened.filter { it.ms - drill.notes[it.note].startMs >= SETTLE_MS }
        val asked = drill.notes.sumOf { (it.durMs - SETTLE_MS).coerceAtLeast(1) }
        val sung = settled.sumOf { it.lasted }
        if (settled.size < 4 || sung < asked / 5) return lost.copy(fault = if (evened.sumOf { it.lasted } < 400) CoachFault.NOT_HEARD else CoachFault.SHORT)
        val onNote = (100.0 * settled.filter { abs(it.cents) <= drill.band }.sumOf { it.lasted } / asked).roundToInt().coerceIn(0, 100)
        val lean = median(settled.map { it.cents })
        val off = median(settled.map { abs(it.cents) })
        val byNote = drill.notes.indices.map { n -> settled.filter { it.note == n }.map { it.cents }.takeIf { it.isNotEmpty() }?.let(::median) }

        val leans = maxOf(20.0, drill.band * 0.6)
        val third = settled.size / 3
        val held = drill.notes.size == 1 && third >= 8
        val drift = if (held) median(settled.takeLast(third).map { it.cents }) - median(settled.take(third).map { it.cents }) else 0.0
        val start = raw.filter { it.ms in 40..180 }.map { it.cents }.takeIf { it.size >= 3 }?.let(::median) ?: lean
        val top = drill.notes.indices.maxBy { drill.notes[it].midi }
        val highLow = byNote[top]?.takeIf { drill.notes.size > 1 }
        val others = byNote.filterIndexed { i, _ -> i != top }.filterNotNull().takeIf { it.isNotEmpty() }?.let(::median) ?: 0.0
        val fault = when {
            drill.kind == DrillKind.SLIDE -> CoachFault.LOST.takeIf { onNote < 40 }
            sung < asked * 0.6 -> CoachFault.SHORT
            off > 150 -> CoachFault.LOST
            highLow != null && highLow < -leans && highLow < others - 20 -> CoachFault.TOP_LOW
            drift < -SAG -> CoachFault.SINK
            drift > SAG -> CoachFault.RISE
            lean < -leans -> CoachFault.LOW
            lean > leans -> CoachFault.HIGH
            start - lean < -SCOOP -> CoachFault.SCOOP
            held && wobble(settled.map { it.cents }) > WOBBLE -> CoachFault.SHAKY
            onNote < 50 -> CoachFault.SHAKY
            else -> null
        }
        return CoachTake(drill.kind, onNote, off.roundToInt(), lean.roundToInt(), fault)
    }

    /** How far the pitch wanders from a straight line, usually. */
    private fun wobble(cents: List<Double>): Double {
        val n = cents.size
        val midX = (n - 1) / 2.0
        val midY = cents.average()
        var xy = 0.0
        var xx = 0.0
        cents.forEachIndexed { i, y ->
            xy += (i - midX) * (y - midY)
            xx += (i - midX) * (i - midX)
        }
        val slope = if (xx == 0.0) 0.0 else xy / xx
        return sqrt(cents.withIndex().sumOf { (i, y) -> (y - midY - slope * (i - midX)).let { it * it } } / n)
    }

    private companion object {
        /** Sounds in a row, 23 ms each, that start a try. */
        const val OPENING = 4

        /** Sounds after which the octave stays put. */
        const val SETTLING = 12
        const val GAVE_UP_MS = 1_500L
        const val SETTLE_MS = 250L

        /** Half a wave of vibrato, or a bit more, each way. */
        const val EVEN_MS = 95L
        const val SAG = 40.0
        const val SCOOP = 90.0
        const val WOBBLE = 30.0

        fun median(values: List<Double>): Double {
            val sorted = values.sorted()
            val half = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[half] else (sorted[half - 1] + sorted[half]) / 2
        }
    }
}

/** One finished session, for how a singer is getting on. */
@Serializable
data class CoachSession(
    /** When, in ms since 1970. */
    val at: Long,
    /** How far off the notes they usually were, in cents. */
    val off: Int,
    /** How much of the time they were on the note, out of 100. The notes get stricter with practice, so [off] compares better. */
    val onNote: Int,
)

/** What the coach keeps about one profile, on this TV only. No sound is kept. */
@Serializable
data class CoachProgress(
    val range: VoiceRange? = null,
    /** By [DrillKind] name: how hard each exercise is for them now. */
    val levels: Map<String, Int> = emptyMap(),
    /** The oldest first. */
    val sessions: List<CoachSession> = emptyList(),
) {
    fun level(kind: DrillKind): Int = levels[kind.name] ?: 0

    /** After [takes]: an exercise done well gets harder, one that went badly easier. A whole [session] is kept to compare with. */
    fun after(takes: List<CoachTake>, at: Long, session: Boolean): CoachProgress {
        val sung = takes.filter { it.kind != DrillKind.SLIDE && it.fault != CoachFault.NOT_HEARD }
        val next = levels + sung.groupBy { it.kind }.filter { it.value.size >= 2 }.map { (kind, its) ->
            val on = its.map { it.onNote }.average()
            kind.name to (level(kind) + (if (on >= 80) 1 else if (on < 35) -1 else 0)).coerceIn(0, Drill.TOP_LEVEL)
        }
        val summed = if (session) CoachSummary.of(takes) else null
        return copy(levels = next, sessions = if (summed == null) sessions else (sessions + CoachSession(at, summed.off, summed.onNote)).takeLast(KEEP))
    }

    companion object {
        const val KEEP = 60
    }
}

/** What the coach says at the end: one thing that went well, and one to work on. */
data class CoachSummary(val onNote: Int, val off: Int, val best: DrillKind, val bestOnNote: Int, val work: CoachFault?) {
    companion object {
        /** Null when nothing was sung that counts. */
        fun of(takes: List<CoachTake>): CoachSummary? {
            val sung = takes.filter { it.kind != DrillKind.SLIDE && it.fault != CoachFault.NOT_HEARD }
            if (sung.isEmpty()) return null
            val (best, on) = sung.groupBy { it.kind }.mapValues { (_, its) -> its.map { it.onNote }.average() }.maxBy { it.value }
            val work = sung.mapNotNull { it.fault }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            // Stopped before a note settled, a try says nothing about how far off it was.
            val measured = sung.filter { it.off > 0 || it.onNote > 0 }
            return CoachSummary(sung.map { it.onNote }.average().roundToInt(), if (measured.isEmpty()) 0 else measured.map { it.off }.average().roundToInt(), best, on.roundToInt(), work)
        }
    }
}
