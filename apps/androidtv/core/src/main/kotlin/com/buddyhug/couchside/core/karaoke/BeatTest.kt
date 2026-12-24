package com.buddyhug.couchside.core.karaoke

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Finds how far behind the TV's speakers are (a Sonos, a soundbar) by ear: a tick a second, and a person
 * pressing OK with each. The words, notes and score then wait that long, to match what's heard. Clapping
 * into the mic instead measures the speakers and the mic's own way in (a wireless receiver, a mixer) together.
 */
object BeatTest {
    const val BEAT_MS = 1_000L
    const val BEATS = 40

    /** Presses needed. The first [WARM_UP] don't count: they're spent finding the beat. */
    const val TAPS = 10
    private const val WARM_UP = 2

    /** The delay can be set from none to this. */
    const val MAX_MS = 1_000

    /** A press this long before a tick is an early one for it, not a late one for the tick before. */
    private const val EARLY_MS = 150L

    /** Presses that wander more than this from each other say nothing about the speakers. */
    private const val UNEVEN_MS = 70

    private const val RATE = 44_100

    fun clamp(ms: Int): Int = ms.coerceIn(0, MAX_MS)

    /** The delay in ms from the song times [taps] were made at, or null when they're too few or too uneven. */
    fun delay(taps: List<Long>): Int? {
        val late = taps.drop(WARM_UP).map { Math.floorMod(it + EARLY_MS, BEAT_MS) - EARLY_MS }
        if (late.size < TAPS - WARM_UP) return null
        val middle = median(late.map { it.toInt() })
        if (median(late.map { abs(it.toInt() - middle) }) > UNEVEN_MS) return null
        return clamp(middle)
    }

    private fun median(values: List<Int>): Int {
        val sorted = values.sorted()
        val half = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[half] else ((sorted[half - 1] + sorted[half]) / 2.0).roundToInt()
    }

    /** The ticks, as a mono 16-bit WAV: one at the start of every beat. */
    fun wav(): ByteArray {
        val samples = (RATE * BEATS * BEAT_MS / 1000).toInt()
        val out = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray()).putInt(16)
        out.putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(samples * 2)
        val beat = (RATE * BEAT_MS / 1000).toInt()
        for (i in 0 until samples) {
            val t = (i % beat) / RATE.toDouble()
            out.putShort(if (t > 0.08) 0 else (20_000 * exp(-t * 60) * sin(2 * PI * 1_200 * t)).toInt().toShort())
        }
        return out.array()
    }
}

/** Finds the start of each clap or "ta" in the mic's sound, to the sample. */
class HitFinder(private val sampleRate: Int) {
    private var background = 0.0
    private var sinceHit = Int.MAX_VALUE / 2

    /** The place in the first [count] of [samples] where a sudden sound starts, or null. */
    fun find(samples: ShortArray, count: Int): Int? {
        var hit: Int? = null
        for (i in 0 until count) {
            val loud = abs(samples[i].toInt()) / 32768.0
            sinceHit += 1
            if (hit == null && loud > maxOf(QUIET, background * 5) && sinceHit > sampleRate * REST_MS / 1000) {
                hit = i
                sinceHit = 0
            }
            // Follows the room's own noise over about a fifth of a second.
            background += (loud - background) / (sampleRate / 5.0)
        }
        return hit
    }

    private companion object {
        const val QUIET = 0.05

        /** A clap's ring isn't another clap. */
        const val REST_MS = 400
    }
}
