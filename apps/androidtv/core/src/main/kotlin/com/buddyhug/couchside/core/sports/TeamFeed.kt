package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.profile.BannerTeam
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.Serializable

/** Spanish headlines and clips about one of the Colombia page's teams (`GET /sports/feed`, docs/bridge-api.md), newest first. */
@Serializable
data class TeamFeed(val items: List<Item> = emptyList()) {
    /** Its words are a paper's or a channel's: plain text, whatever they hold. */
    @Serializable
    data class Item(
        /** "news" or "video". */
        val kind: String,
        val title: String,
        val source: String = "",
        val url: String,
        val at: String,
        val image: String? = null,
        val summary: String? = null,
        val videoId: String? = null,
    ) {
        /** YouTube's id, on a clip that can be opened. */
        val clip: String? get() = videoId?.takeIf { kind == "video" && VIDEO_ID.matches(it) }

        /** Who it's from and how long ago: "El Tiempo · 2 h ago". */
        fun byline(now: Instant): String {
            val since = try {
                Duration.between(Instant.parse(at), now)
            } catch (_: Exception) {
                null
            }
            val age = when {
                since == null -> ""
                since.toMinutes() < 60 -> "${since.toMinutes().coerceAtLeast(1)} min ago"
                since.toHours() < 24 -> "${since.toHours()} h ago"
                since.toDays() == 1L -> "yesterday"
                else -> "${since.toDays()} days ago"
            }
            return listOf(source, age).filter { it.isNotBlank() }.joinToString(" · ")
        }
    }

    companion object {
        private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

        /** What the bridge calls [team]'s feed, or null when it has none: only Selección Colombia and Richard Ríos do. */
        fun aboutOf(team: BannerTeam): String? = when (team.key) {
            BannerTeam.COLOMBIA.key -> "colombia"
            BannerTeam.RIOS_CLUB.key -> "rios"
            else -> null
        }

        fun decode(body: String): TeamFeed? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body).let { feed ->
                feed.copy(items = feed.items.filter { it.title.isNotBlank() && it.url.startsWith("https://") }.distinctBy { it.url })
            }
        } catch (_: Exception) {
            null
        }
    }
}
