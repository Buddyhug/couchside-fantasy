package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** Where Sing mode shows the words: under each note bar, as a line under the notes, or both. A profile keeps its choice. */
enum class KaraokeWords(val label: String) {
    NOTES("On the notes"),
    LINE("Lyrics line"),
    BOTH("Both"),
    ;

    val onNotes: Boolean get() = this != LINE
    val asLine: Boolean get() = this != NOTES

    fun next(): KaraokeWords = entries[(ordinal + 1) % entries.size]

    companion object {
        fun of(name: String?): KaraokeWords = entries.firstOrNull { it.name == name } ?: BOTH
    }
}

/** One note to sing, from the song's UltraStar file (docs/bridge-api.md, Karaoke notes). [pitch] is a MIDI number: 60 is middle C. */
@Serializable
data class SungNote(
    val startMs: Long,
    val durMs: Long,
    val pitch: Int,
    val text: String = "",
    /** `normal`, `golden` (counts double), `freestyle` (not scored) or `rap` (any voice counts). */
    val kind: String = "normal",
) {
    val endMs: Long get() = startMs + durMs
    val scored: Boolean get() = kind != "freestyle"

    /** What a sung millisecond of this note is worth. */
    val weight: Int get() = if (kind == "golden") 2 else if (scored) 1 else 0
}

@Serializable
data class NoteLine(val startMs: Long, val endMs: Long, val notes: List<SungNote>) {
    /** The lowest and highest pitch on the line, for the lane's height. */
    val lowest: Int get() = notes.minOfOrNull { it.pitch } ?: 60
    val highest: Int get() = notes.maxOfOrNull { it.pitch } ?: 60

    /** The line's words, from the pieces on its notes. */
    val text: String get() = notes.joinToString("") { it.text }.replace("~", "").trim()
}

@Serializable
data class KaraokeNotes(
    val found: Boolean = false,
    val lines: List<NoteLine> = emptyList(),
    /** The song is written for two: [lines] is the first singer's part and [second] the other's. */
    val duet: Boolean = false,
    val second: List<NoteLine> = emptyList(),
    /** Made by the PC from the recorded singer, not written by a person: a close guide, not exact. */
    val heard: Boolean = false,
) {
    /** The line on screen at [ms]: the one being sung, or the next one coming, or the last after the end. -1 with none. */
    fun lineAt(ms: Long): Int {
        if (lines.isEmpty()) return -1
        val coming = lines.indexOfFirst { ms < it.endMs }
        return if (coming == -1) lines.lastIndex else coming
    }

    /** What singer [index] (0 or 1) of two sings: their own part, or the same notes when the song has only one. */
    fun part(index: Int): KaraokeNotes = if (index == 1 && second.isNotEmpty()) copy(lines = second, second = emptyList()) else this

    /** Every scored millisecond, weighted: what a perfect singer collects. */
    val totalWeight: Long get() = lines.sumOf { l -> l.notes.sumOf { it.durMs * it.weight } }

    companion object {
        fun decode(body: String): KaraokeNotes? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/**
 * Finds the pitch of a voice in a block of mic samples with the YIN method (de Cheveigné and
 * Kawahara, 2002), between [minHz] and [maxHz]. Null for silence or noise without a clear pitch.
 */
class PitchDetector(
    private val sampleRate: Int,
    private val minHz: Double = 70.0,
    private val maxHz: Double = 1100.0,
    private val threshold: Double = 0.15,
    /** Quieter than this (RMS of samples from -1 to 1) is silence. */
    private val quiet: Double = 0.01,
) {
    fun pitchHz(samples: FloatArray, count: Int = samples.size): Double? {
        val maxLag = (sampleRate / minHz).toInt()
        val minLag = (sampleRate / maxHz).toInt().coerceAtLeast(2)
        val window = count - maxLag
        if (window < maxLag / 2 || window <= 0) return null
        var energy = 0.0
        for (i in 0 until count) energy += samples[i] * samples[i]
        if (kotlin.math.sqrt(energy / count) < quiet) return null

        val diff = DoubleArray(maxLag + 1)
        for (lag in 1..maxLag) {
            var sum = 0.0
            for (i in 0 until window) {
                val d = samples[i] - samples[i + lag]
                sum += d * d
            }
            diff[lag] = sum
        }
        // Cumulative mean normalized difference.
        val cmnd = DoubleArray(maxLag + 1)
        cmnd[0] = 1.0
        var running = 0.0
        for (lag in 1..maxLag) {
            running += diff[lag]
            cmnd[lag] = if (running == 0.0) 1.0 else diff[lag] * lag / running
        }
        var lag = minLag
        while (lag <= maxLag) {
            if (cmnd[lag] < threshold) {
                while (lag + 1 <= maxLag && cmnd[lag + 1] < cmnd[lag]) lag++
                break
            }
            lag++
        }
        if (lag > maxLag) return null
        // Between samples: fit a parabola through the dip.
        val better = if (lag in 1 until maxLag) {
            val a = cmnd[lag - 1]
            val b = cmnd[lag]
            val c = cmnd[lag + 1]
            val shift = (a - c) / (2 * (a - 2 * b + c))
            if (shift.isFinite() && abs(shift) < 1) lag + shift else lag.toDouble()
        } else {
            lag.toDouble()
        }
        return sampleRate / better
    }

    companion object {
        /** The MIDI number of [hz], with cents as the fraction: 440 Hz is 69.0. */
        fun midiOf(hz: Double): Double = 69 + 12 * ln(hz / 440.0) / ln(2.0)
    }
}

/**
 * Scores one singer against [notes], SingStar style: out of 10,000, for the time spent within a
 * semitone of each note, in any octave (a deep voice can sing a high song). Golden notes count double,
 * freestyle notes not at all, and on rap notes any voice counts.
 */
class SingScorer(private val notes: KaraokeNotes) {
    private val total = notes.totalWeight.coerceAtLeast(1)
    private var earned = 0.0
    private var lastMs: Long? = null

    /** Which parts of each note were hit, by line and note index, as sung [from, to) times. */
    val hits: MutableMap<Pair<Int, Int>, MutableList<LongRange>> = mutableMapOf()

    /** The last sung pitch, moved into the octave of the note it was heard against, for the pitch trail. */
    var shownPitch: Double? = null
        private set

    val score: Int get() = (10_000 * earned / total).roundToInt().coerceIn(0, 10_000)

    /**
     * What the mic heard at song time [ms]: [midi] (null for silence). The time since the last call
     * counts toward the note playing now, if any.
     */
    fun hear(ms: Long, midi: Double?) {
        val from = lastMs?.takeIf { ms - it in 1..250 } ?: (ms - 40)
        lastMs = ms
        val lineIndex = notes.lineAt(ms)
        val line = notes.lines.getOrNull(lineIndex) ?: return
        val noteIndex = line.notes.indexOfFirst { ms >= it.startMs && ms < it.endMs }
        val note = line.notes.getOrNull(noteIndex)
        if (midi == null) {
            shownPitch = null
            return
        }
        val target = note ?: line.notes.minByOrNull { abs(it.startMs - ms) }
        shownPitch = target?.let { midi + 12 * ((it.pitch - midi) / 12).roundToInt() } ?: midi
        if (note == null || !note.scored) return
        val off = semitonesOff(midi, note.pitch)
        if (note.kind != "rap" && off > 1.0) return
        val start = maxOf(from, note.startMs)
        val end = minOf(ms, note.endMs)
        if (end <= start) return
        earned += (end - start) * note.weight
        val ranges = hits.getOrPut(lineIndex to noteIndex) { mutableListOf() }
        val last = ranges.lastOrNull()
        if (last != null && start - last.last <= 60) ranges[ranges.lastIndex] = last.first..end else ranges += start..end
    }

    companion object {
        /** How far [sung] is from [target] in semitones, in the nearest octave: 0 to 6. */
        fun semitonesOff(sung: Double, target: Int): Double {
            val d = ((sung - target) % 12 + 12) % 12
            return if (d > 6) 12 - d else d
        }

        /** A few words for a score out of 10,000. */
        fun rating(score: Int): String = when {
            score >= 9_000 -> "Superstar"
            score >= 7_500 -> "Star"
            score >= 6_000 -> "Great singer"
            score >= 4_000 -> "Good singer"
            score >= 2_000 -> "Getting there"
            else -> "Warming up"
        }
    }
}
