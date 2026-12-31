package com.buddyhug.couchside.core.karaoke

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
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
enum class DrillKind(val label: String, val about: String, val tries: Int, val tone: Boolean = false) {
    SLIDE("Warm up", "Follow the curve with your voice, like a slow siren.", 2),
    MATCH("Match the note", "Listen, then sing the same note.", 4),
    HOLD("Hold it", "Sing the note and keep it still until the end.", 3),
    STEPS("Steps", "Sing the notes one after another, as you heard them.", 3),
    JUMP("Jumps", "Two notes far apart. Go straight to the second one.", 3),
    BLIND("Eyes closed", "Your dot hides while you sing. Trust your ear.", 3),
    LONG("Long note", "One long, even note. Breathe in low and slow first.", 3, tone = true),
    SWELL("Swell", "Start soft, grow louder, then go back to soft, on one note.", 3, tone = true),
    VIBRATO("Vibrato", "Hold the note and let it wave gently, as you heard it.", 3, tone = true),
    BRIGHT("Bright and warm", "The same note and the same \"ah\" three times, each with another color.", 3, tone = true),

    /** A line of a song ([SongLine]), offered after singing it. */
    LINE("Your hardest line", "Listen, then sing the line.", 5),
    ;

    companion object {
        /** Those that are the coach's own, to pick from. */
        val exercises: List<DrillKind> = entries - LINE
    }
}

/** The words of a song's line: whole, and the piece on each note. */
data class DrillLine(val text: String, val pieces: List<String>, val slow: Boolean)

/** One try at an exercise: the coach plays [notes], then the singer sings them. */
data class Drill(val kind: DrillKind, val level: Int, val notes: List<CoachNote>, val ask: ToneAsk? = null, val line: DrillLine? = null) {
    val lengthMs: Long get() = notes.last().endMs

    /** How much of it the coach plays: nobody needs to hear a long note to its end. */
    val playedMs: Long get() = when (kind) {
        DrillKind.LONG, DrillKind.BRIGHT -> minOf(lengthMs, 2_000L)
        else -> lengthMs
    }

    /**
     * What to follow on screen. Mostly the notes; a long note is a level line of loudness and a swell a hill of it,
     * 3 dB to a step from how loud they began, and a brighter or warmer sound is above or below their own, 2 dB to a step.
     */
    val shown: List<CoachNote> get() = when {
        kind == DrillKind.LONG -> listOf(CoachNote(0, lengthMs, 0))
        kind == DrillKind.SWELL -> listOf(CoachNote(0, lengthMs / 2, 0, HILL), CoachNote(lengthMs / 2, lengthMs / 2, HILL, 0))
        ask == ToneAsk.BRIGHTER -> listOf(CoachNote(0, lengthMs, 2))
        ask == ToneAsk.WARMER -> listOf(CoachNote(0, lengthMs, -2))
        else -> notes
    }

    /** What up and down mean on screen, where that isn't high and low notes. */
    val ends: Pair<String, String>? get() = when {
        kind == DrillKind.LONG || kind == DrillKind.SWELL -> "Louder" to "Softer"
        ask == ToneAsk.BRIGHTER || ask == ToneAsk.WARMER -> "Brighter" to "Warmer"
        else -> null
    }

    val title: String get() = if (line == null) kind.label else "${kind.label}, ${if (line.slow) "slowly" else "as fast as in the song"}"

    /** What to do, for a try of an exercise that asks for another thing each time. */
    val about: String get() = when (ask) {
        ToneAsk.NORMAL -> "Sing \"ah\" the way you always do."
        ToneAsk.BRIGHTER -> "The same \"ah\", brighter. Smile a little and send it forward."
        ToneAsk.WARMER -> "The same \"ah\", warmer. Drop your jaw and make room at the back, like a yawn."
        null -> line?.text ?: kind.about
    }

    val lowest: Int get() = notes.minOf { minOf(it.midi, it.toMidi) }
    val highest: Int get() = notes.maxOf { maxOf(it.midi, it.toMidi) }

    /** How far off the note still counts, in cents: 100 is a semitone, one key of a piano. */
    val band: Int get() = if (kind == DrillKind.SLIDE) 150 else if (kind.tone) 100 else BANDS[level.coerceIn(0, BANDS.lastIndex)]

    fun noteAt(ms: Long): Int = notes.indexOfLast { ms >= it.startMs }.coerceAtLeast(0)

    companion object {
        private val BANDS = listOf(60, 45, 35, 25)
        val TOP_LEVEL = BANDS.lastIndex

        /** How high a swell's hill is, in steps of 3 dB. */
        private const val HILL = 4

        private val MAJOR = listOf(0, 2, 4, 5, 7)

        /** A [kind] of exercise somewhere a voice of [range] can sing it, harder with each [level]. */
        fun of(kind: DrillKind, range: VoiceRange, level: Int, random: Random = Random): Drill {
            fun line(each: Long, tones: List<Int>, root: Int) = tones.mapIndexed { i, it -> CoachNote(i * each, each, root + it) }
            return Drill(kind, level, when (kind) {
                DrillKind.LINE -> error("A line comes from its song")
                DrillKind.SLIDE -> {
                    val wide = minOf(range.span, 12)
                    val root = root(range, wide, level, random)
                    listOf(CoachNote(0, 2_500, root, root + wide), CoachNote(2_500, 2_500, root + wide, root))
                }
                DrillKind.MATCH, DrillKind.BLIND -> listOf(CoachNote(0, 2_500, root(range, 0, level, random)))
                DrillKind.HOLD -> listOf(CoachNote(0, 4_000L + 1_000 * level.coerceIn(0, TOP_LEVEL), root(range, 0, level, random)))
                DrillKind.LONG -> listOf(CoachNote(0, 6_000L + 3_000 * level.coerceIn(0, TOP_LEVEL), root(range, 0, 0, random)))
                DrillKind.SWELL -> listOf(CoachNote(0, 6_000, root(range, 0, 0, random)))
                DrillKind.VIBRATO -> listOf(CoachNote(0, 4_500, root(range, 0, 0, random)))
                DrillKind.BRIGHT -> listOf(CoachNote(0, 3_000, root(range, 0, 0, random)))
                DrillKind.STEPS -> {
                    val up = MAJOR.take(if (level >= 2) 5 else 3).filter { it <= range.span }
                    line(if (level >= 2) 700 else 900, up + up.dropLast(1).reversed(), root(range, up.last(), level, random))
                }
                DrillKind.JUMP -> {
                    val wide = minOf(listOf(5, 7, 9, 12)[level.coerceIn(0, TOP_LEVEL)], range.span)
                    line(1_400, listOf(0, wide), root(range, wide, level, random))
                }
            }, ToneAsk.NORMAL.takeIf { kind == DrillKind.BRIGHT })
        }

        /** Where an exercise [wide] semitones high starts: around the middle of the voice at first, anywhere in it later. */
        private fun root(range: VoiceRange, wide: Int, level: Int, random: Random): Int {
            val room = (range.span - wide).coerceAtLeast(0)
            val trim = if (level == 0) room / 4 else 0
            return range.low + trim + random.nextInt(room - 2 * trim + 1)
        }

        /** A whole session: each exercise's tries, at the singer's level for it. */
        fun session(kinds: List<DrillKind>, progress: CoachProgress, random: Random = Random): List<Drill> =
            kinds.flatMap { kind ->
                val one = { of(kind, progress.range ?: VoiceRange.COMMON, progress.level(kind), random) }
                // Colors are only compared on one note.
                if (kind == DrillKind.BRIGHT) one().let { first -> ToneAsk.entries.map { first.copy(ask = it) } } else List(kind.tries) { one() }
            }

        /**
         * The exercises of a session: a warm-up, single notes every time so sessions compare, then two more for pitch
         * and two for tone. What was never tried comes first, then what went worst, though not the same ones for ever.
         */
        fun picked(progress: CoachProgress): List<DrillKind> {
            fun need(kind: DrillKind): Int {
                val last = progress.last[kind.name] ?: return -1_000
                return last.went - 15 * progress.sessions.count { it.at > last.at }
            }
            val open = DrillKind.exercises.filter { it != DrillKind.SLIDE && it != DrillKind.MATCH }.sortedBy(::need)
            val chosen = open.filter { !it.tone }.take(2) + open.filter { it.tone }.take(2)
            return listOf(DrillKind.SLIDE, DrillKind.MATCH) + chosen.sorted()
        }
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
    LOOSE("Some of its notes got away.", "Hear each step in your head before you sing it."),
    FADED("It faded away.", "Save some air for the end: start a little softer and keep the same push all through."),
    UNEVEN("The loudness went up and down.", "Let the air out slowly and evenly, as if cooling soup."),
    NO_SWELL("It stayed about as loud.", "Start softer than you think, and let the middle bloom."),
    UP_WITH_LOUD("The note rose as you got louder.", "Get louder with more air, not more push. Keep your throat loose."),
    DOWN_WITH_LOUD("The note dropped as you got louder.", "Keep hearing the note in your head as it grows."),
    NO_WAVE("No wave yet. That's fine, it comes with time.", "Stay loose and pulse the note slowly from your belly, then a bit quicker."),
    ROUGH_WAVE("The wave was uneven.", "Go slower and make each wave the same size."),
    SLOW_WAVE("A slow wave.", "Lighten up and sing a bit softer, and it will quicken by itself."),
    FAST_WAVE("A quick, tight wave.", "Loosen your jaw and tongue. A quick wave is often tension."),
    NOT_BRIGHTER("About the same as your first one.", "Keep the \"ah\", but smile and aim it at the far wall."),
    NOT_WARMER("About the same as your first one.", "Keep the \"ah\", but let your jaw hang and think of a yawn."),
    ONLY_LOUDER("Brighter, but a lot louder too.", "Try it at the same loudness: the color should change, not the volume."),
    ONLY_SOFTER("Warmer, but a lot softer too.", "Try it at the same loudness: the color should change, not the volume."),
    OTHER_NOTE("That was another note than your first one.", "Listen again and sing the same note, so the two can be compared."),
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
    /** What was measured, for a tone exercise. */
    val tone: ToneTake? = null,
) {
    /** What was measured, in words, for a try that went well. */
    val detail: String
        get() = when (kind) {
            DrillKind.LONG -> "Held for ${seconds(tone?.heldMs ?: 0)} seconds"
            DrillKind.SWELL -> "The note moved only ${abs(tone?.movedCents ?: 0.0).roundToInt()} cents. One piano key is 100."
            DrillKind.VIBRATO -> "${oneDecimal(tone?.waveHz ?: 0.0)} waves a second"
            DrillKind.BRIGHT -> if (tone?.ask == ToneAsk.NORMAL) "The next two are compared with this one." else "Compared with your first one"
            else -> "On the note $onNote% of the time"
        }

    /** A few words about it, good or not. */
    val said: String
        get() = fault?.said ?: when {
            kind == DrillKind.SLIDE -> "Nice and smooth."
            kind == DrillKind.LONG -> "Steady all the way."
            kind == DrillKind.LINE -> "That's the tune!"
            kind == DrillKind.SWELL -> "Soft, loud, soft, and still the same note."
            kind == DrillKind.VIBRATO -> "That's a lovely even wave."
            kind == DrillKind.BRIGHT -> when (tone?.ask) {
                ToneAsk.BRIGHTER -> "Yes, that's brighter."
                ToneAsk.WARMER -> "Yes, that's warmer."
                else -> "Good. That's your own sound."
            }
            onNote >= 85 -> "Right on it!"
            else -> "Good, that's the note."
        }

    companion object {
        /** "8.2" for 8,240 ms. */
        fun seconds(ms: Long): String = oneDecimal(ms / 1000.0)

        private fun oneDecimal(value: Double): String = (value * 10).roundToInt().let { "${it / 10}.${it % 10}" }
    }
}

/**
 * Listens to one try at [drill]. The time starts with the singer, not the clock, so nobody has to come in on
 * a count. Any octave will do, but the same one all through.
 */
class CoachEar(
    private val drill: Drill,
    /** Their own sound, to compare a brighter or warmer one with. */
    private val normal: ToneTake? = null,
) {
    private class Heard(val ms: Long, val sound: VoiceSound) {
        val midi: Double get() = sound.midi ?: 0.0
    }

    private val heard = ArrayList<Heard>()
    private val opening = ArrayList<Heard>()
    private var began: Long? = null
    private var lastVoice = 0L

    /** What was sung so far, by time since they began, as high as [Drill.shown] is: the pitch, mostly, in the octave of the exercise. */
    val trail: List<Pair<Long, Float>> get() {
        var ring = heard.firstOrNull()?.sound?.ring ?: 0.0
        return heard.map {
            ring += (it.sound.ring - ring) * CALM
            it.ms to height(it, ring)
        }
    }

    /** The last of [trail]. */
    val latest: Pair<Long, Float>? get() = heard.lastOrNull()?.let { it.ms to height(it, calmRing) }

    private var shift = 0

    /** How loud they began, and how bright they've been lately: from one moment to the next that jumps about. */
    private var softly = 0.0
    private var calmRing = 0.0

    private fun height(at: Heard, ring: Double): Float = when {
        drill.kind == DrillKind.SWELL || drill.kind == DrillKind.LONG -> (at.sound.loud - softly) / 3
        drill.ask == ToneAsk.BRIGHTER || drill.ask == ToneAsk.WARMER -> (ring - (normal?.ring ?: ring)) / 2
        else -> at.midi + shift
    }.toFloat()

    /** Where they are in the exercise at the clock time [now], or null when they haven't begun. */
    fun at(now: Long): Long? = began?.let { now - it }

    /** The mic heard [sound] at the clock time [now]. */
    fun hear(now: Long, sound: VoiceSound) {
        if (sound.midi == null) {
            opening.clear()
            return
        }
        lastVoice = now
        val start = began
        if (start == null) {
            // A cough, or the last of the coach's own note, isn't the start.
            opening += Heard(now, sound)
            if (opening.size < OPENING) return
            began = opening.first().ms
            opening.forEach { heard += Heard(it.ms - opening.first().ms, it.sound) }
            calmRing = sound.ring
        } else {
            if (now - start > drill.lengthMs) return
            heard += Heard(now - start, sound)
            calmRing += (sound.ring - calmRing) * CALM
        }
        // The octave settles early on and stays, or a jump of an octave would look like none.
        if (heard.size <= SETTLING) {
            shift = octave()
            softly = median(heard.map { it.sound.loud })
        }
    }

    /** They reached the end, or stopped singing a while ago. */
    fun done(now: Long): Boolean {
        val start = began ?: return false
        return now - start >= drill.lengthMs || now - lastVoice > (if (drill.kind.tone) LET_GO_MS else GAVE_UP_MS)
    }

    private fun target(ms: Long) = drill.notes[drill.noteAt(ms)].at(ms)

    /** The note sung at [ms]. In a song's line, whichever fits best of those right around then. */
    private fun noteFor(ms: Long, midi: Double): Int =
        if (drill.kind != DrillKind.LINE) drill.noteAt(ms)
        else listOf(ms, ms - SLACK_MS, ms + SLACK_MS).map(drill::noteAt).minBy { abs(midi - drill.notes[it].at(ms)) }

    private fun octave(): Int = (-median(heard.map { it.midi - target(it.ms) }) / 12).roundToInt() * 12

    fun take(): CoachTake {
        val lost = CoachTake(drill.kind, 0, 0, 0, CoachFault.NOT_HEARD)
        if (heard.isEmpty()) return lost
        if (drill.kind.tone) return ToneJudge(drill, normal).take(heard.map { ToneJudge.Moment(it.ms, it.midi, it.sound.loud, it.sound.ring) })
        val shift = octave()
        // How far off each moment was, once a wave in the voice is evened out: vibrato around the note is on the note.
        class Off(val ms: Long, val note: Int, val cents: Double, val lasted: Long)
        val raw = heard.map {
            val note = noteFor(it.ms, it.midi + shift)
            Off(it.ms, note, (it.midi + shift - drill.notes[note].at(it.ms)) * 100, 0)
        }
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
        // A song's notes are too short for that: there, being a little early or late is forgiven instead.
        val settle = if (drill.kind == DrillKind.LINE) 0 else SETTLE_MS
        val settled = evened.filter { drill.kind == DrillKind.LINE || it.ms - drill.notes[it.note].startMs >= settle }
        val asked = drill.notes.sumOf { (it.durMs - settle).coerceAtLeast(1) }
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
            drill.kind == DrillKind.LINE -> CoachFault.LOOSE.takeIf { onNote < 60 }
            start - lean < -SCOOP -> CoachFault.SCOOP
            held && wander(settled.map { it.cents }) > WOBBLE -> CoachFault.SHAKY
            onNote < 50 -> CoachFault.SHAKY
            else -> null
        }
        return CoachTake(drill.kind, onNote, off.roundToInt(), lean.roundToInt(), fault)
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

        /** This early or late on a song's note is on time: there's no music to sing it to. */
        const val SLACK_MS = 150L
        const val SAG = 40.0
        const val SCOOP = 90.0
        const val WOBBLE = 30.0

        /** A long note is over soon after it stops. */
        const val LET_GO_MS = 600L

        /** How much of each new brightness is taken in, 43 times a second. */
        const val CALM = 0.15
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

/** How an exercise went the last time: when, and how well, from 0 to 100. */
@Serializable
data class CoachLast(val at: Long, val went: Int)

/** What the coach keeps about one profile, on this TV only. No sound is kept. */
@Serializable
data class CoachProgress(
    val range: VoiceRange? = null,
    /** By [DrillKind] name: how hard each exercise is for them now. */
    val levels: Map<String, Int> = emptyMap(),
    /** The oldest first. */
    val sessions: List<CoachSession> = emptyList(),
    /** By [DrillKind] name. */
    val last: Map<String, CoachLast> = emptyMap(),
    /** The longest note held, in ms. */
    val longestMs: Long = 0,
) {
    fun level(kind: DrillKind): Int = levels[kind.name] ?: 0

    /** After [takes]: an exercise done well gets harder, one that went badly easier. A whole [session] is kept to compare with. */
    fun after(takes: List<CoachTake>, at: Long, session: Boolean): CoachProgress {
        val sung = takes.filter { it.kind != DrillKind.SLIDE && it.kind != DrillKind.LINE && it.fault != CoachFault.NOT_HEARD }.groupBy { it.kind }
        val went = sung.mapValues { (kind, its) -> if (kind.tone) 100 * its.count { it.fault == null } / its.size else its.map { it.onNote }.average().roundToInt() }
        // Of the tone exercises, only the long note has levels.
        val next = levels + went.filter { (kind, _) -> sung.getValue(kind).size >= 2 && (!kind.tone || kind == DrillKind.LONG) }.map { (kind, on) ->
            kind.name to (level(kind) + (if (on >= (if (kind.tone) 60 else 80)) 1 else if (on < 35) -1 else 0)).coerceIn(0, Drill.TOP_LEVEL)
        }
        // Single notes are in every session, so they're what sessions are compared by.
        val compared = if (session) CoachSummary.of(takes.filter { it.kind == DrillKind.MATCH }) ?: CoachSummary.of(takes.filter { !it.kind.tone }) else null
        return copy(
            levels = next,
            sessions = if (compared == null) sessions else (sessions + CoachSession(at, compared.off, compared.onNote)).takeLast(KEEP),
            last = last + went.map { (kind, on) -> kind.name to CoachLast(at, on) },
            longestMs = maxOf(longestMs, longest(takes)),
        )
    }

    companion object {
        const val KEEP = 60

        /** The longest of the long notes in [takes], in ms. */
        fun longest(takes: List<CoachTake>): Long = takes.filter { it.kind == DrillKind.LONG && it.fault != CoachFault.NOT_HEARD }.maxOfOrNull { it.tone?.heldMs ?: 0 } ?: 0
    }
}

/** What the coach says at the end: one thing that went well, and one to work on. */
data class CoachSummary(
    val best: DrillKind,
    /** How [best] went, in words. */
    val well: String,
    val work: CoachFault?,
    /** For the pitch exercises, how much of the time was on the note and how far off they usually were. Null when there were none. */
    val pitch: CoachPitch?,
) {
    val onNote: Int get() = pitch?.onNote ?: 0
    val off: Int get() = pitch?.off ?: 0

    companion object {
        /** Null when nothing was sung that counts. */
        fun of(takes: List<CoachTake>): CoachSummary? {
            val sung = takes.filter { it.kind != DrillKind.SLIDE && it.fault != CoachFault.NOT_HEARD }
            if (sung.isEmpty()) return null
            val (best, its) = sung.groupBy { it.kind }.maxBy { (kind, its) -> if (kind.tone) 100.0 * its.count { it.fault == null } / its.size else its.map { it.onNote }.average() }
            val work = sung.mapNotNull { it.fault }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            return CoachSummary(best, well(best, its), work, pitch(sung.filter { !it.kind.tone }))
        }

        private fun pitch(sung: List<CoachTake>): CoachPitch? {
            if (sung.isEmpty()) return null
            // Stopped before a note settled, a try says nothing about how far off it was.
            val measured = sung.filter { it.off > 0 || it.onNote > 0 }
            return CoachPitch(sung.map { it.onNote }.average().roundToInt(), if (measured.isEmpty()) 0 else measured.map { it.off }.average().roundToInt())
        }

        private fun well(kind: DrillKind, its: List<CoachTake>): String {
            val good = its.count { it.fault == null }
            return "${kind.label}: " + when {
                kind == DrillKind.LONG -> "you held a note for ${CoachTake.seconds(CoachProgress.longest(its))} seconds."
                kind == DrillKind.LINE && its.last().onNote > its.first().onNote + 5 -> "you went from ${its.first().onNote}% on its notes to ${its.last().onNote}%."
                !kind.tone -> "on the note ${its.map { it.onNote }.average().roundToInt()}% of the time."
                good == 0 -> "you gave it a go, and it takes practice."
                else -> "$good of ${its.size} went well."
            }
        }
    }
}

data class CoachPitch(val onNote: Int, val off: Int)
