package com.buddyhug.couchside.core.karaoke

import com.buddyhug.couchside.core.profile.ViewerProfiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What Couchside hands Couchside Karaoke on the same TV: the bridge and this TV's sign-in there, so nobody
 * pairs twice and both apps have one room, and who watches, with the karaoke settings and scores
 * Couchside kept before karaoke was an app of its own. It holds a sign-in: never save, show or log it.
 */
@Serializable
data class KaraokeHandover(
    val address: String? = null,
    val fallbackAddress: String? = null,
    val deviceToken: String? = null,
    val profiles: ViewerProfiles? = null,
    val delayMs: Int = 0,
    val micDelayMs: Int = 0,
    /** By YouTube video, how much later than timed its words show, in ms. */
    val wordShifts: Map<String, Int> = emptyMap(),
) {
    val paired: Boolean get() = !address.isNullOrBlank() && deviceToken != null

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Couchside's content provider that answers, and what to call. */
        const val AUTHORITY = "com.buddyhug.couchside.karaoke.handover"
        const val METHOD = "handover"
        const val RESULT = "json"

        /** Couchside Karaoke's application ID. */
        const val APP = "com.buddyhug.couchside.karaoke"

        // Either app can be the newer one.
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): KaraokeHandover? = try {
            json.decodeFromString(serializer(), text)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
