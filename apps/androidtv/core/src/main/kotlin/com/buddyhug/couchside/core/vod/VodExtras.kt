package com.buddyhug.couchside.core.vod

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** A trailer on YouTube. */
@Serializable
data class VodTrailer(val youtubeKey: String, val name: String = "")

/** A score from Rotten Tomatoes, IMDb or Metacritic, as its own site gives it: a percentage, out of 10, or out of 100. */
@Serializable
data class VodScore(val source: String, val value: Double, val votes: Int? = null)

/** A score as a page prints it: "Rotten Tomatoes" over "97%". */
data class ScoreFact(val label: String, val value: String)

/**
 * What the bridge adds from TMDB to a movie or show page, as `GET /vod/extras` gives it (docs/bridge-api.md).
 * `found: false` (no match) decodes to nothing at all, so a page has nothing to hide or show.
 */
@Serializable
data class VodExtras(
    val found: Boolean = false,
    val title: String = "",
    val year: String? = null,
    /** TMDB's audience score out of 10. */
    val rating: Double? = null,
    val votes: Int? = null,
    val certification: String? = null,
    val tagline: String? = null,
    val trailer: VodTrailer? = null,
    /** Best known first. Empty when the bridge has no MDBList key. */
    val scores: List<VodScore> = emptyList(),
) {
    /** "7.9", or null before TMDB has a score. */
    val ratingText: String? get() = rating?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.1f", it) }

    /** "TMDB ★ 7.9 (12.3k votes)": the votes tell a 7.9 from a thousand people from one from nine. */
    val ratingLine: String?
        get() = ratingText?.let { score -> "★ $score" + (votes?.let { " · ${votesText(it)} votes" } ?: "") }

    /** Every score there is for the page's ratings row, TMDB's last. A source this app doesn't know is left out. */
    val scoreFacts: List<ScoreFact>
        get() = scores.mapNotNull { s ->
            val whole = Math.round(s.value)
            when (s.source) {
                "rottenTomatoes" -> ScoreFact("Rotten Tomatoes", "$whole%")
                "rottenTomatoesAudience" -> ScoreFact("RT audience", "$whole%")
                "imdb" -> ScoreFact("IMDb", String.format(java.util.Locale.US, "★ %.1f", s.value) + (s.votes?.let { " · ${votesText(it)} votes" } ?: ""))
                "metacritic" -> ScoreFact("Metacritic", "$whole / 100")
                else -> null
            }
        } + listOfNotNull(ratingLine?.let { ScoreFact("TMDB", it) })

    val hasAnything: Boolean get() = scoreFacts.isNotEmpty() || certification != null || trailer != null

    companion object {
        /** Null when the answer isn't one, or TMDB had no such title. */
        fun decode(body: String): VodExtras? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body).takeIf { it.found && it.hasAnything }
        } catch (_: SerializationException) {
            null
        }

        /** A release date or year as the four-digit year TMDB narrows by; null when it is not one. */
        fun year(text: String?): String? = text?.trim()?.take(4)?.takeIf { y -> y.length == 4 && y.all { it.isDigit() } }

        /** Opens the YouTube app on the video. */
        fun appUri(key: String): String = "vnd.youtube:$key"

        /** Where a TV without the YouTube app's own address can still go. */
        fun watchUrl(key: String): String = "https://www.youtube.com/watch?v=$key"

        private fun votesText(n: Int): String = when {
            n >= 1_000_000 -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
            n >= 10_000 -> "${n / 1000}k"
            n >= 1_000 -> String.format(java.util.Locale.US, "%.1fk", n / 1000.0)
            else -> n.toString()
        }
    }
}
