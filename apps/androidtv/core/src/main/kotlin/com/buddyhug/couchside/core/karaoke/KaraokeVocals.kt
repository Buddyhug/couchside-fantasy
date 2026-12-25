package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Where the bridge is with splitting a song's singer from its music (docs/bridge-api.md, Vocals). */
@Serializable
data class KaraokeVocals(
    /** `off` (Demucs isn't set up on the PC), `none`, `waiting`, `working`, `ready` or `failed`. */
    val state: String = "off",
    val problem: String? = null,
    /** Words for a song nobody has lyrics for: `waiting`, `working`, `failed` or `silent`. Null: nothing to say. */
    val words: String? = null,
) {
    val ready: Boolean get() = state == "ready"

    /** The PC is still at work on this song. */
    val busy: Boolean get() = state == "waiting" || state == "working" || words == "waiting" || words == "working"

    /** A line for the screen, or null when there's nothing worth saying. */
    val line: String?
        get() = when (state) {
            "waiting" -> "In line to split the singer from the music"
            "working" -> "Splitting the singer from the music on your PC, a few minutes"
            "ready" -> when (words) {
                "waiting", "working" -> "Vocal slider ready · your PC is writing the words"
                "failed" -> "Vocal slider ready · the words couldn't be written"
                else -> "Vocal slider ready"
            }
            "failed" -> "Couldn't split the singer from the music" + problem?.let { ": $it" }.orEmpty()
            else -> null
        }

    companion object {
        /** About what one split song takes on the PC's drive: its music and its singer as two plain recordings. */
        private const val SPLIT_MB = 80

        /** What splitting [songs] songs can take on the PC's drive, to say before it starts: "Up to 25.6 GB", or "Up to 400 MB". */
        fun room(songs: Int): String {
            val mb = songs.coerceAtLeast(0).toLong() * SPLIT_MB
            return if (mb >= 1000) "Up to %.1f GB".format(java.util.Locale.US, mb / 1000f) else "Up to $mb MB"
        }

        fun decode(body: String): KaraokeVocals? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** Mixes a split song down to stereo with the singer as loud as asked: a guide to sing along to, or gone. */
object VocalMix {
    const val CHANNELS_IN = 4
    const val STEP = 10
    const val DEFAULT = 30

    /** The next level, in percent, [steps] presses up or down. */
    fun level(from: Int, steps: Int): Int = (from + steps * STEP).coerceIn(0, 100)

    /**
     * Reads 16-bit samples from [input] (music left and right, then vocals left and right) and writes
     * stereo to [output], with the vocals at [percent]. Whole moments only; both buffers move along.
     */
    fun mix(input: ByteBuffer, output: ByteBuffer, percent: Int) {
        val gain = percent / 100f
        repeat(input.remaining() / (CHANNELS_IN * 2)) {
            val left = input.short
            val right = input.short
            output.putShort(add(left, input.short, gain))
            output.putShort(add(right, input.short, gain))
        }
    }

    /** The same for a recording with its music on the left and its singer on the right: both come out of both speakers. */
    fun mixPair(input: ByteBuffer, output: ByteBuffer, percent: Int) {
        val gain = percent / 100f
        repeat(input.remaining() / 4) {
            val both = add(input.short, input.short, gain)
            output.putShort(both)
            output.putShort(both)
        }
    }

    private fun add(music: Short, vocal: Short, gain: Float): Short =
        (music + vocal * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}
