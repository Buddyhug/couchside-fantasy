package com.buddyhug.couchside.core.karaoke

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** One moment of a voice, as the singing coach hears it. */
data class VoiceSound(
    /** The pitch as a MIDI number, or null for silence. */
    val midi: Double?,
    /** How loud, in dB below the loudest the mic can give. It says nothing by itself: mics and distances differ. */
    val loud: Double = 0.0,
    /**
     * How much of the sound rings: what's from about 2 to 4 kHz against what's below that, in dB. Brighter is
     * higher. It moves with the vowel, the note and the loudness too, so only like is compared with like.
     */
    val ring: Double = 0.0,
)

/** Reads the pitch, loudness and brightness of each block of mic samples. */
class VoiceMeter(private val sampleRate: Int) {
    private val pitch = PitchDetector(sampleRate)

    fun read(samples: FloatArray): VoiceSound {
        val midi = pitch.pitchHz(samples)?.let(PitchDetector::midiOf) ?: return VoiceSound(null)
        var energy = 0.0
        for (s in samples) energy += s * s
        return VoiceSound(midi, 20 * log10(max(sqrt(energy / samples.size), 1e-6)), ring(samples))
    }

    private fun ring(samples: FloatArray): Double {
        val n = Integer.highestOneBit(samples.size)
        val re = DoubleArray(n) { samples[it] * (0.5 - 0.5 * cos(2 * PI * it / n)) }
        val im = DoubleArray(n)
        fft(re, im)
        var low = 1e-12
        var high = 1e-12
        for (i in LOW_HZ * n / sampleRate..TOP_HZ * n / sampleRate) {
            val power = re[i] * re[i] + im[i] * im[i]
            // From one to the other bit by bit: with a sharp edge, an overtone wavering across it would count as a change.
            val share = ((i.toDouble() * sampleRate / n - MIDDLE_LOW_HZ) / (MIDDLE_HIGH_HZ - MIDDLE_LOW_HZ)).coerceIn(0.0, 1.0)
            high += power * share
            low += power * (1 - share)
        }
        return 10 * log10(high / low)
    }

    /** In place; the length is a power of two. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var size = 2
        while (size <= n) {
            val half = size / 2
            for (k in 0 until half) {
                val c = cos(2 * PI * k / size)
                val s = -sin(2 * PI * k / size)
                var i = k
                while (i < n) {
                    val a = re[i + half] * c - im[i + half] * s
                    val b = re[i + half] * s + im[i + half] * c
                    re[i + half] = re[i] - a
                    im[i + half] = im[i] - b
                    re[i] += a
                    im[i] += b
                    i += size
                }
            }
            size *= 2
        }
    }

    private companion object {
        const val LOW_HZ = 60
        const val MIDDLE_LOW_HZ = 1_600
        const val MIDDLE_HIGH_HZ = 2_400
        const val TOP_HZ = 4_000
    }
}
