package com.buddyhug.couchside.core.karaoke

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh

/** How far a sung note is pulled to the nearest true one. */
enum class VoiceTune(val label: String, internal val pull: Double, internal val glideMs: Int) {
    OFF("Off", 0.0, 30),

    /** Halfway there and in no hurry, so it still sounds like them. */
    LIGHT("Light", 0.5, 80),

    /** All the way and at once, the sound of a pop record. */
    STRONG("Strong", 1.0, 15),
    ;

    /** The next one [steps] along, stopping at either end. */
    fun moved(steps: Int): VoiceTune = entries[(ordinal + steps).coerceIn(0, entries.lastIndex)]

    companion object {
        fun of(name: String): VoiceTune = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/** What a singer's own voice sounds like in the TV's speakers: how loud, how much echo (both in percent), and how in tune. */
data class VoiceMix(val mic: Int = 50, val echo: Int = 20, val tune: VoiceTune = VoiceTune.OFF) {
    /** Half is half as loud as the mic sent it, and full twice as loud, for a quiet mic. */
    internal val gain: Float get() = 2 * (mic / 100f) * (mic / 100f)
}

/**
 * One mic's voice made ready for the speakers, a few ms at a time and in order: tuned, then given its
 * loudness and echo. It adds under a ms of waiting with the tuning off, and up to one wave of the voice
 * (3 to 10 ms) with it on.
 *
 * The tuning reads the voice a little faster or slower than it came, which raises or lowers it, and hops
 * a whole wave back or ahead when it runs out, where the sound is the same and the hop isn't heard.
 */
class VoiceEffects(private val rate: Int) {
    private val line = FloatArray(LINE)
    private var at = 0

    /** How many samples behind the mic it reads, and where it was reading before a hop, fading out. */
    private var behind = NEAREST.toDouble()
    private var before = 0.0
    private val fade = rate / 200
    private var fading = 0
    private var speed = 1.0
    private var wanted = 1.0
    private var wave = rate / 200.0
    private var note: Int? = null

    // The voice at a quarter of the rate, which is plenty to find its pitch and 16 times less work.
    private val detector = PitchDetector(rate / SLOWER)
    private val heard = FloatArray(HEARD)
    private var fresh = 0
    private var sum = 0f
    private var summed = 0

    private val echoes = FloatArray(rate * ECHO_MS / 1000)
    private var echoAt = 0
    private var dull = 0f
    private var gain = 0f

    /** Adds [count] samples of the voice to [out]. They're read from [input] at [start], then every [stride]. */
    fun add(input: ShortArray, start: Int, stride: Int, count: Int, mix: VoiceMix, out: FloatArray) {
        val glide = 1.0 / (rate * mix.tune.glideMs / 1000.0)
        val wet = mix.echo / 100f * 0.6f
        val again = 0.2f + mix.echo / 100f * 0.35f
        for (i in 0 until count) {
            val sample = input[start + i * stride] / 32768f
            listen(sample, mix.tune)
            line[at] = sample
            speed += (wanted - speed) * glide
            // Eased, so a change of level doesn't click.
            gain += (mix.gain - gain) * 0.002f
            val voice = tuned() * gain
            at = (at + 1) and (LINE - 1)

            val echo = echoes[echoAt]
            // Each time round it's softer and duller, as in a hall.
            dull += (voice + echo * again - dull) * 0.45f
            echoes[echoAt] = dull
            echoAt = (echoAt + 1) % echoes.size
            out[i] += voice + echo * wet
        }
    }

    private fun tuned(): Float {
        val drift = 1 - speed
        behind += drift
        if (fading == 0) {
            val hop = when {
                behind < NEAREST -> wave
                behind > NEAREST + wave -> -wave
                else -> 0.0
            }
            if (hop != 0.0 && behind + hop >= NEAREST) {
                before = behind
                behind += hop
                fading = fade
            }
        } else {
            before += drift
        }
        // Never ahead of the mic, whatever the pitch did.
        behind = behind.coerceIn(2.0, LINE / 2.0)
        val now = read(behind)
        if (fading == 0) return now
        val old = fading / fade.toFloat()
        fading--
        return now * (1 - old) + read(before.coerceIn(2.0, LINE / 2.0)) * old
    }

    /** The voice [back] samples ago, between two samples when it falls there. */
    private fun read(back: Double): Float {
        val whole = back.toInt()
        val part = (back - whole).toFloat()
        return line[(at - whole) and (LINE - 1)] * (1 - part) + line[(at - whole - 1) and (LINE - 1)] * part
    }

    /** Finds the note being sung, about 90 times a second, and how much faster or slower would put it in tune. */
    private fun listen(sample: Float, tune: VoiceTune) {
        if (tune == VoiceTune.OFF) {
            wanted = 1.0
            note = null
            return
        }
        sum += sample
        if (++summed < SLOWER) return
        System.arraycopy(heard, 1, heard, 0, HEARD - 1)
        heard[HEARD - 1] = sum / SLOWER
        sum = 0f
        summed = 0
        if (++fresh < HEARD / 4) return
        fresh = 0
        val hz = detector.pitchHz(heard)
        if (hz == null) {
            // A breath or an "s" has no note to tune.
            wanted = 1.0
            note = null
            return
        }
        wave = rate / hz
        val midi = PitchDetector.midiOf(hz)
        // Holds on to its note a little past halfway, or a wobble there would flip between two.
        val target = note?.takeIf { abs(midi - it) < 0.65 } ?: midi.roundToInt()
        note = target
        wanted = 2.0.pow((target - midi) * tune.pull / 12)
    }

    companion object {
        private const val LINE = 8192
        private const val NEAREST = 24
        private const val SLOWER = 4
        private const val HEARD = 512
        private const val ECHO_MS = 220

        /** [voice] as a 16-bit sample. The loudest parts are rounded off, not cut, so shouting doesn't crackle. */
        fun sample(voice: Float): Short {
            val size = abs(voice)
            val soft = if (size <= 0.8f) size else 0.8f + 0.2f * tanh((size - 0.8f) / 0.2f)
            return (soft * 32767 * if (voice < 0) -1 else 1).toInt().toShort()
        }
    }
}
