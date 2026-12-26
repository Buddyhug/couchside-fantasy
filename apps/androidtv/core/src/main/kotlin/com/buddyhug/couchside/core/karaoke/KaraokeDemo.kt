package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/**
 * What the demo song's own singer sings: a pitch (MIDI number) every [stepMs], null where they're silent.
 * The demo that sings itself is scored on it, the way a mic would be.
 */
@Serializable
data class DemoVoice(val stepMs: Long, val pitches: List<Double?>) {
    fun at(ms: Long): Double? = if (ms < 0) null else pitches.getOrNull((ms / stepMs).toInt())

    companion object {
        fun decode(body: String): DemoVoice? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body).takeIf { it.stepMs > 0 }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** What to point out while the demo song plays itself, by where the song is. */
object DemoGuide {
    private val TIPS = listOf(
        0L to "Each bar is a note to sing. A higher bar is a higher note, and its word is under it.",
        9_000L to "The blue line is the singer's voice. On the bar, it fills in and scores. Any octave counts.",
        28_500L to "Gold bars count double.",
        38_000L to "Left and Right turn the original singer up or down. With a mic, turn them off and it's all you.",
        52_000L to "Two mics can sing a duet, each with their own notes and score.",
        62_000L to "Your own CDs work the same way once they're in your songs folder.",
    )

    fun tipAt(ms: Long): String = TIPS.last { it.first <= ms.coerceAtLeast(0) }.second
}
