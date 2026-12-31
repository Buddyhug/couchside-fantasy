package com.buddyhug.couchside.core.karaoke

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a tone exercise asks for, in the one that compares a sound with the singer's own. */
enum class ToneAsk { NORMAL, BRIGHTER, WARMER }

/**
 * Where the coach's opinion of a tone starts. All of these are guesses until real singers have tried them:
 * change them here.
 */
object ToneLimits {
    /** A long note got this much softer, in dB, from its start to its end. */
    const val FADE_DB = 7.0

    /** Its loudness wanders this much from a straight line, in dB. */
    const val UNEVEN_DB = 2.5

    /** A swell is at least this much louder in the middle than at its ends, in dB. */
    const val SWELL_DB = 6.0

    /** The note moved this much between soft and loud, in cents. */
    const val SWELL_CENTS = 30.0

    /** A wave narrower than this each way, in cents, isn't one. */
    const val WAVE_CENTS = 18.0

    /** Waves a second: slower sounds like a wobble, faster like a bleat. */
    const val SLOW_HZ = 4.3
    const val FAST_HZ = 7.6

    /** How alike one wave is to the next, from 0 to 1. */
    const val EVEN_WAVE = 0.55

    /** Brighter or warmer than their normal sound by this, in dB. */
    const val RING_DB = 2.0

    /** Louder than their normal sound by this, in dB, brightens it by itself. */
    const val LOUDER_DB = 6.0
}

/** What was measured in a tone exercise. */
data class ToneTake(
    val ask: ToneAsk? = null,
    /** How long the note was held. */
    val heldMs: Long = 0,
    /** How much louder the middle was than the ends, in dB, and how far the note moved with it, in cents. */
    val swellDb: Double = 0.0,
    val movedCents: Double = 0.0,
    /** Waves a second, and how wide they are each way, in cents. */
    val waveHz: Double = 0.0,
    val waveCents: Double = 0.0,
    /** The usual brightness and loudness, and the pitch, to compare another try with. */
    val ring: Double = 0.0,
    val loud: Double = 0.0,
    val midi: Double = 0.0,
)

/** Judges a tone exercise from [Moment]s of one voice. */
internal class ToneJudge(private val drill: Drill, private val normal: ToneTake?) {
    class Moment(val ms: Long, val midi: Double, val loud: Double, val ring: Double)

    fun take(heard: List<Moment>): CoachTake {
        val held = heard.last().ms - heard.first().ms
        val target = drill.notes.first().midi
        val middle = median(heard.map { it.midi })
        val off = abs(middle - target - 12 * ((middle - target) / 12).roundToInt()) * 100
        // The start of a note is still finding itself.
        val settled = heard.filter { it.ms >= SETTLE_MS }
        val base = ToneTake(drill.ask, heldMs = held, midi = middle)
        fun said(tone: ToneTake, fault: CoachFault?) = CoachTake(drill.kind, 0, 0, 0, fault, tone)
        if (held < 400) return said(base, CoachFault.NOT_HEARD)
        if (settled.size < LEAST || held < drill.lengthMs * 0.5) return said(base, CoachFault.SHORT)
        return when (drill.kind) {
            DrillKind.LONG -> said(base, long(settled, held))
            DrillKind.SWELL -> {
                val tone = swell(settled, base)
                said(tone, when {
                    held < drill.lengthMs * 0.8 -> CoachFault.SHORT
                    tone.swellDb < ToneLimits.SWELL_DB -> CoachFault.NO_SWELL
                    tone.movedCents > ToneLimits.SWELL_CENTS -> CoachFault.UP_WITH_LOUD
                    tone.movedCents < -ToneLimits.SWELL_CENTS -> CoachFault.DOWN_WITH_LOUD
                    else -> null
                })
            }
            DrillKind.VIBRATO -> wave(settled, base)
                .let { (tone, even) ->
                    said(tone, when {
                        tone.waveCents < ToneLimits.WAVE_CENTS -> CoachFault.NO_WAVE
                        even < ToneLimits.EVEN_WAVE -> CoachFault.ROUGH_WAVE
                        tone.waveHz < ToneLimits.SLOW_HZ -> CoachFault.SLOW_WAVE
                        tone.waveHz > ToneLimits.FAST_HZ -> CoachFault.FAST_WAVE
                        else -> null
                    })
                }
            else -> {
                val tone = base.copy(ring = median(settled.map { it.ring }), loud = median(settled.map { it.loud }))
                said(tone, if (off > SAME_NOTE) CoachFault.LOST else if (drill.ask == ToneAsk.NORMAL) null else compared(tone))
            }
        }
    }

    private fun long(settled: List<Moment>, held: Long): CoachFault? {
        val third = settled.size / 3
        val loud = evened(settled.map { it.loud }, 5)
        val fell = median(loud.takeLast(third)) - median(loud.take(third))
        val sank = (median(settled.takeLast(third).map { it.midi }) - median(settled.take(third).map { it.midi })) * 100
        return when {
            fell < -ToneLimits.FADE_DB -> CoachFault.FADED
            sank < -40 -> CoachFault.SINK
            wander(loud) > ToneLimits.UNEVEN_DB -> CoachFault.UNEVEN
            held < drill.lengthMs * 0.9 -> CoachFault.SHORT
            else -> null
        }
    }

    private fun swell(settled: List<Moment>, base: ToneTake): ToneTake {
        val loud = evened(settled.map { it.loud }, 3)
        val part = (settled.size / 5).coerceAtLeast(3)
        // The loudest stretch, wherever it came, against the start and the end.
        val top = (0..settled.size - part).maxBy { from -> loud.subList(from, from + part).average() }
        val ends = settled.take(part) + settled.takeLast(part)
        val louder = loud.subList(top, top + part).average() - (loud.take(part) + loud.takeLast(part)).average()
        val moved = (median(settled.subList(top, top + part).map { it.midi }) - median(ends.map { it.midi })) * 100
        return base.copy(swellDb = louder, movedCents = moved)
    }

    /** The wave in the pitch, and how alike its waves are. */
    private fun wave(settled: List<Moment>, base: ToneTake): Pair<ToneTake, Double> {
        val cents = settled.map { it.midi * 100 }
        val slow = evened(cents, 9)
        val wave = cents.mapIndexed { i, it -> it - slow[i] }
        val power = wave.sumOf { it * it } / wave.size
        val wide = sqrt(2 * power)
        if (wide < 1) return base.copy(waveCents = wide) to 0.0
        val step = (settled.last().ms - settled.first().ms).toDouble() / (settled.size - 1)
        // How like itself the wave is when moved along by [lag].
        fun alike(lag: Int): Double {
            var both = 0.0
            var one = 0.0
            var other = 0.0
            for (i in 0 until wave.size - lag) {
                both += wave[i] * wave[i + lag]
                one += wave[i] * wave[i]
                other += wave[i + lag] * wave[i + lag]
            }
            return if (one == 0.0 || other == 0.0) 0.0 else both / sqrt(one * other)
        }
        val lags = (1000 / 9.0 / step).toInt().coerceAtLeast(2)..(1000 / 3.0 / step).toInt().coerceAtMost(wave.size / 2)
        val like = lags.associateWith(::alike)
        val best = like.values.maxOrNull() ?: 0.0
        // Two waves along is as alike as one, so the first that's nearly the best.
        val lag = lags.firstOrNull { l -> like.getValue(l) >= best * 0.9 && like.getValue(l) >= (like[l + 1] ?: -1.0) } ?: return base.copy(waveCents = wide) to 0.0
        val a = alike(lag - 1)
        val b = alike(lag)
        val c = alike(lag + 1)
        val shift = ((a - c) / (2 * (a - 2 * b + c))).takeIf { it.isFinite() && abs(it) < 1 } ?: 0.0
        return base.copy(waveHz = 1000 / ((lag + shift) * step), waveCents = wide) to best
    }

    private fun compared(tone: ToneTake): CoachFault? {
        val first = normal ?: return CoachFault.LOST
        val by = tone.ring - first.ring
        return when (drill.ask) {
            ToneAsk.BRIGHTER -> when {
                abs(tone.midi - first.midi) * 100 > SAME_NOTE -> CoachFault.OTHER_NOTE
                by < ToneLimits.RING_DB -> CoachFault.NOT_BRIGHTER
                tone.loud - first.loud > ToneLimits.LOUDER_DB -> CoachFault.ONLY_LOUDER
                else -> null
            }
            ToneAsk.WARMER -> when {
                abs(tone.midi - first.midi) * 100 > SAME_NOTE -> CoachFault.OTHER_NOTE
                by > -ToneLimits.RING_DB -> CoachFault.NOT_WARMER
                first.loud - tone.loud > ToneLimits.LOUDER_DB -> CoachFault.ONLY_SOFTER
                else -> null
            }
            else -> null
        }
    }

    private companion object {
        const val SETTLE_MS = 300L
        const val LEAST = 20

        /** Cents. */
        const val SAME_NOTE = 150.0

        fun evened(values: List<Double>, around: Int): List<Double> = values.indices.map { i ->
            values.subList((i - around).coerceAtLeast(0), (i + around + 1).coerceAtMost(values.size)).average()
        }
    }
}

/** How far [values] wander from a straight line, usually. */
internal fun wander(values: List<Double>): Double {
    val n = values.size
    val midX = (n - 1) / 2.0
    val midY = values.average()
    var xy = 0.0
    var xx = 0.0
    values.forEachIndexed { i, y ->
        xy += (i - midX) * (y - midY)
        xx += (i - midX) * (i - midX)
    }
    val slope = if (xx == 0.0) 0.0 else xy / xx
    return sqrt(values.withIndex().sumOf { (i, y) -> (y - midY - slope * (i - midX)).let { it * it } } / n)
}

internal fun median(values: List<Double>): Double {
    val sorted = values.sorted()
    val half = sorted.size / 2
    return if (sorted.size % 2 == 1) sorted[half] else (sorted[half - 1] + sorted[half]) / 2
}
