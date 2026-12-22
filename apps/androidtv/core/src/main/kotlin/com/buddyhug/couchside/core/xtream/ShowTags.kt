package com.buddyhug.couchside.core.xtream

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/** One episode of a show, as TVmaze lists it. */
data class ShowEpisode(val season: Int, val number: Int, val airdate: LocalDate, val regular: Boolean)

/** What TVmaze says about a show: whether it has ended, and its next and last episodes. */
data class ShowFacts(val ended: Boolean, val next: ShowEpisode?, val previous: ShowEpisode?)

enum class ShowTagKind { FINAL_SEASON, FINALE, NEW_SEASON, NEW_EPISODE }

/** A short line for a poster: "New season soon", "New episode Friday". */
data class ShowTag(val kind: ShowTagKind, val label: String)

/** The tags on a show's poster, worked out from TVmaze's answers. Pure, so it can be tested without the network. */
object ShowTags {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** How far ahead a new season is worth a tag. */
    private const val SEASON_DAYS = 60L

    /** How far ahead a last season is worth a tag. */
    private const val FINAL_DAYS = 120L

    /** How far ahead an episode is worth a tag. */
    private const val EPISODE_DAYS = 7L

    /** Reads TVmaze's `/singlesearch/shows?embed[]=nextepisode&embed[]=previousepisode`. Null if it isn't a show. */
    fun parseShow(body: String): ShowFacts? {
        val show = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        if (show.str("name") == null) return null
        val embedded = show["_embedded"] as? JsonObject
        return ShowFacts(
            ended = show.str("status").equals("Ended", ignoreCase = true),
            next = embedded?.get("nextepisode")?.let(::episode),
            previous = embedded?.get("previousepisode")?.let(::episode),
        )
    }

    /** Reads `/shows/{id}/seasons` into season number to its episode count, where TVmaze knows the count. */
    fun parseSeasons(body: String): Map<Int, Int> {
        val list = runCatching { json.parseToJsonElement(body) as? JsonArray }.getOrNull() ?: return emptyMap()
        val out = HashMap<Int, Int>()
        for (entry in list) {
            val obj = entry as? JsonObject ?: continue
            val number = (obj["number"] as? JsonPrimitive)?.intOrNull ?: continue
            val count = (obj["episodeOrder"] as? JsonPrimitive)?.intOrNull ?: continue
            out[number] = count
        }
        return out
    }

    /** The season lookup is only worth making when the next episode is close enough to be a finale. */
    fun needsSeasons(facts: ShowFacts, today: LocalDate): Boolean {
        val next = facts.next ?: return false
        val days = ChronoUnit.DAYS.between(today, next.airdate)
        return next.regular && days in 0..EPISODE_DAYS
    }

    /** The one tag a show's poster gets, or null when nothing's coming up. [episodes] maps a season to its length. */
    fun tag(facts: ShowFacts, episodes: Map<Int, Int>, today: LocalDate): ShowTag? {
        val next = facts.next ?: return null
        val days = ChronoUnit.DAYS.between(today, next.airdate)
        if (days < 0) return null
        if (next.regular && days <= EPISODE_DAYS && episodes[next.season] == next.number) {
            return ShowTag(ShowTagKind.FINALE, if (facts.ended) "Series finale" else "Season finale")
        }
        if (facts.ended && days <= FINAL_DAYS) return ShowTag(ShowTagKind.FINAL_SEASON, "Final season")
        if (next.number == 1 && next.season > 1 && days <= SEASON_DAYS) {
            return ShowTag(ShowTagKind.NEW_SEASON, "New season soon")
        }
        if (next.regular && days <= EPISODE_DAYS) {
            val day = when (days) {
                0L -> "today"
                1L -> "tomorrow"
                else -> next.airdate.dayOfWeek.fullName()
            }
            return ShowTag(ShowTagKind.NEW_EPISODE, "New episode $day")
        }
        return null
    }

    private fun DayOfWeek.fullName(): String = getDisplayName(TextStyle.FULL, Locale.US)

    private fun episode(element: kotlinx.serialization.json.JsonElement): ShowEpisode? {
        val obj = element as? JsonObject ?: return null
        val season = (obj["season"] as? JsonPrimitive)?.intOrNull ?: return null
        val number = (obj["number"] as? JsonPrimitive)?.intOrNull ?: return null
        val date = obj.str("airdate")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
        return ShowEpisode(season, number, date, regular = obj.str("type").let { it == null || it == "regular" })
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }
}
