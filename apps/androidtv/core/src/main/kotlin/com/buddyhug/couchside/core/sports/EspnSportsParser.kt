package com.buddyhug.couchside.core.sports

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

data class ParsedScoreboard(
    val games: List<SportGame>,
    val skipped: Int,
)

/**
 * Lenient parser for ESPN's public multi-sport scoreboard JSON
 * (`site.api.espn.com/apis/site/v2/sports/{sport}/{league}/scoreboard`).
 * Skips malformed events rather than failing the whole league.
 */
object EspnSportsParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String, league: SportLeague): ParsedScoreboard {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return ParsedScoreboard(emptyList(), 0)
        val events = root["events"] as? JsonArray ?: return ParsedScoreboard(emptyList(), 0)

        val games = ArrayList<SportGame>(events.size)
        var skipped = 0
        for (raw in events) {
            val game = runCatching { parseEvent(raw.jsonObject, league) }.getOrNull()
            if (game != null) games += game else skipped++
        }
        return ParsedScoreboard(games, skipped)
    }

    private fun parseEvent(event: JsonObject, league: SportLeague): SportGame? {
        val id = event.str("id") ?: return null
        val dateStr = event.str("date") ?: return null
        val startMs = runCatching { Instant.parse(dateStr).toEpochMilli() }.getOrNull() ?: return null

        val comp = (event["competitions"] as? JsonArray)
            ?.firstOrNull() as? JsonObject
            ?: return null
        val competitors = (comp["competitors"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
        val homeObj = competitors.firstOrNull { it.str("homeAway") == "home" } ?: return null
        val awayObj = competitors.firstOrNull { it.str("homeAway") == "away" } ?: return null

        val home = parseTeam(homeObj) ?: return null
        val away = parseTeam(awayObj) ?: return null

        val statusObj = (comp["status"] as? JsonObject) ?: (event["status"] as? JsonObject)
        val statusType = statusObj?.get("type") as? JsonObject
        val state = statusType?.str("state").orEmpty()
        val typeName = statusType?.str("name").orEmpty()
        val status = when {
            state == "post" || typeName.contains("FINAL", ignoreCase = true) -> SportGameStatus.FINAL
            typeName.contains("HALFTIME", ignoreCase = true) -> SportGameStatus.HALFTIME
            state == "in" -> SportGameStatus.LIVE
            else -> SportGameStatus.PREGAME
        }
        val statusDetail = statusType?.str("shortDetail")
            ?: statusType?.str("detail")
            ?: statusObj?.str("displayClock")
            ?: when (status) {
                SportGameStatus.LIVE -> "LIVE"
                SportGameStatus.HALFTIME -> "Halftime"
                SportGameStatus.FINAL -> "Final"
                SportGameStatus.PREGAME -> "Scheduled"
            }

        val broadcasts = parseBroadcasts(comp)
        val situation = comp["situation"] as? JsonObject
        val redZone = situation?.bool("isRedZone") == true
        val possessionTeamId = situation?.str("possession")
        val situationText = situation?.str("shortDownDistanceText")
            ?: situation?.str("downDistanceText")
            ?: situation?.str("possessionText")

        return SportGame(
            id = id,
            league = league,
            status = status,
            statusDetail = statusDetail,
            startTimeEpochMs = startMs,
            away = away,
            home = home,
            broadcasts = broadcasts,
            redZone = redZone,
            possessionTeamId = possessionTeamId,
            situationText = situationText,
        )
    }

    private fun parseTeam(competitor: JsonObject): SportTeam? {
        val team = competitor["team"] as? JsonObject ?: return null
        val id = team.str("id") ?: competitor.str("id") ?: return null
        val abbr = team.str("abbreviation") ?: team.str("shortDisplayName")?.take(4)?.uppercase() ?: return null
        val name = team.str("shortDisplayName") ?: team.str("name") ?: abbr
        val displayName = team.str("displayName") ?: name
        val score = competitor.str("score")?.toIntOrNull()
            ?: (competitor["score"] as? JsonPrimitive)?.intOrNull
            ?: 0
        val colorHex = team.str("color")?.takeIf { it.length == 6 }
        val logoUrl = team.str("logo")
        val record = (competitor["records"] as? JsonArray)
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.str("summary")

        return SportTeam(
            id = id,
            abbr = abbr,
            name = name,
            displayName = displayName,
            score = score.coerceAtLeast(0),
            colorHex = colorHex,
            logoUrl = logoUrl,
            record = record,
        )
    }

    private fun parseBroadcasts(comp: JsonObject): List<String> {
        val out = LinkedHashSet<String>()
        val broadcasts = comp["broadcasts"] as? JsonArray
        if (broadcasts != null) {
            for (b in broadcasts) {
                val obj = b as? JsonObject ?: continue
                val names = obj["names"] as? JsonArray ?: continue
                for (n in names) {
                    val text = (n as? JsonPrimitive)?.contentOrNull?.trim()
                    if (!text.isNullOrEmpty()) out += text
                }
            }
        }
        val geo = comp["geoBroadcasts"] as? JsonArray
        if (geo != null) {
            for (g in geo) {
                val media = (g as? JsonObject)?.get("media") as? JsonObject ?: continue
                val shortName = media.str("shortName")?.trim()
                if (!shortName.isNullOrEmpty()) out += shortName
            }
        }
        return out.toList()
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}
