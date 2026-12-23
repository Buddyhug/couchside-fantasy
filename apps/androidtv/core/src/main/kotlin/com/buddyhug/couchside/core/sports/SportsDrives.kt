package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/**
 * One drive, as `GET /sports/drives` has it (docs/bridge-api.md, Sports tab). [start] and
 * [end] are yards from the offense's own goal line, 0 to 100.
 */
@Serializable
data class Drive(
    val id: String,
    val team: String,
    val period: Int = 1,
    val clock: String = "",
    val start: Int = 0,
    val end: Int = 0,
    val plays: Int = 0,
    val yards: Int = 0,
    val time: String = "",
    /** td, fg, missed_fg, punt, turnover, downs, safety, end, other or active. */
    val result: String = "other",
    val label: String = "",
    val scoring: Boolean = false,
)

@Serializable
data class SportsDrives(
    val league: String = "nfl",
    val game: String = "",
    val live: Boolean = false,
    val drives: List<Drive> = emptyList(),
    val updatedAt: String? = null,
) {
    companion object {
        fun decode(body: String): SportsDrives? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

/** One drive as the chart draws it. [from] and [to] are yards along the field from the away team's goal line, 0 to 100. */
data class DriveBar(
    val id: String,
    val abbr: String,
    val isAway: Boolean,
    val from: Int,
    val to: Int,
    val result: String,
    val headline: String,
    val detail: String,
    val scoring: Boolean,
    val active: Boolean,
)

/** The drive chart: the drives newest first, and where the ball is while a drive is on. */
data class DriveChart(val bars: List<DriveBar>, val ball: DriveBar?) {
    companion object {
        /** The last this many drives are listed; a game has about 24. */
        const val SHOWN = 8

        fun build(drives: SportsDrives, awayAbbr: String, homeAbbr: String, limit: Int = SHOWN): DriveChart {
            val bars = drives.drives.mapNotNull { d ->
                val away = d.team.equals(awayAbbr, ignoreCase = true)
                if (!away && !d.team.equals(homeAbbr, ignoreCase = true)) return@mapNotNull null
                val start = d.start.coerceIn(0, 100)
                val end = d.end.coerceIn(0, 100)
                val active = d.result == "active"
                DriveBar(
                    id = d.id,
                    abbr = d.team.uppercase(),
                    isAway = away,
                    from = if (away) start else 100 - start,
                    to = if (away) end else 100 - end,
                    result = d.result,
                    headline = headline(d),
                    detail = detail(d),
                    scoring = d.scoring,
                    active = active,
                )
            }
            val newest = bars.asReversed().take(limit)
            return DriveChart(newest, newest.firstOrNull()?.takeIf { it.active && drives.live })
        }

        private fun headline(d: Drive): String = d.label.ifBlank {
            when (d.result) {
                "td" -> "Touchdown"
                "fg" -> "Field goal"
                "missed_fg" -> "Missed field goal"
                "punt" -> "Punt"
                "turnover" -> "Turnover"
                "downs" -> "Turnover on downs"
                "safety" -> "Safety"
                "end" -> "End of half"
                "active" -> "On the field"
                else -> ""
            }
        }

        /** "Q1 15:00 · 8 plays · 75 yds · 4:10". */
        private fun detail(d: Drive): String = listOfNotNull(
            (if (d.period > 4) "OT" else "Q${d.period}").let { q -> if (d.clock.isBlank()) q else "$q ${d.clock}" },
            d.plays.takeIf { it > 0 }?.let { "$it play${if (it == 1) "" else "s"}" },
            "${d.yards} yds".takeIf { d.plays > 0 },
            d.time.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
}
