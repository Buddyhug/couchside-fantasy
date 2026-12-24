package com.buddyhug.couchside.core.fantasy

import java.time.Instant
import java.time.ZoneId

/** What a player's `injuryStatus` says about playing this week, from least to most serious. */
enum class Availability { Fine, Doubtful, Out;

    companion object {
        // Yahoo adds a suffix to some, such as IR-R, PUP-P and NFI-R.
        private val out = Regex("(O|OUT|NA|INACTIVE|SUSP|IR|PUP|NFI)(-[A-Z]+)?")

        fun of(status: String?): Availability {
            val code = status?.trim()?.uppercase().orEmpty()
            return when {
                code == "D" || code == "DOUBTFUL" -> Doubtful
                out.matches(code) -> Out
                else -> Fine
            }
        }
    }
}

/** What to show, and what to remember once it has been shown ([StarterOutWatch.shown]). */
class StarterOutNotice internal constructor(val alert: OverlayAlert, internal val levels: Map<String, Availability>)

/**
 * "Your starter is out" (HANDOFF §7 Phase 5): one alert when a starter on any followed team is
 * listed out or doubtful and their game hasn't started, so there's still time to swap them in the
 * league's own app. Each starter is told once a week per team, and again if doubtful becomes out.
 *
 * Kept in memory only (Yahoo's terms: nothing of a league is saved), so an app that was closed
 * says it again when it opens. The player and the screens outside it share one of these.
 */
class StarterOutWatch {
    private val told = HashMap<String, Availability>()

    private class Hit(val player: FantasyPlayer, val level: Availability, val team: String, val key: String)

    /** The starters not told about yet, as one alert, or null. Call [shown] once it's on screen. */
    fun next(state: FantasyState, now: Instant, zone: ZoneId): StarterOutNotice? {
        val fresh = lineups(state).flatMap { (teamKey, label, matchup) ->
            matchup.me.starters.mapNotNull { p ->
                val level = Availability.of(p.injuryStatus)
                val key = "$teamKey|${matchup.week}|${p.id}"
                if (p.state != PlayerState.Pre || level <= (told[key] ?: Availability.Fine)) null else Hit(p, level, label, key)
            }
        }
        if (fresh.isEmpty()) return null
        // The same player on two of your teams is one line.
        val players = fresh.groupBy { Stakes.playerKey(it.player) }.values.sortedByDescending { hits -> hits.maxOf { it.level } }
        val kickoff = fresh.mapNotNull { state.game(it.player.gameId) }.filter { it.kickoffTime != null }.minByOrNull { it.kickoffTime!! }
        val swap = kickoff?.let { "Swap before ${FantasyPage.kickoff(it, now, zone)} in your league's app" } ?: "Swap in your league's app"
        val one = players.singleOrNull()
        val alert = OverlayAlert(
            id = "starter-out-" + fresh.joinToString("-") { "${it.key}:${it.level}" },
            badge = "⚠️",
            title = if (one != null) "${one.first().player.name} is ${words(one.first())}" else "${players.size} of your starters may not play",
            subtitle = if (one != null) {
                listOf(one.map { it.team }.distinct().joinToString(", "), swap).joinToString(" · ")
            } else {
                players.joinToString(", ") { hits -> "${hits.first().player.name} (${words(hits.first())})" } + " · " + swap
            },
            createdAt = now,
            durationMs = TOAST_MS,
        )
        return StarterOutNotice(alert, fresh.associate { it.key to it.level })
    }

    fun shown(notice: StarterOutNotice) {
        told += notice.levels
    }

    private fun words(hit: Hit): String {
        if (hit.level == Availability.Doubtful) return "doubtful"
        val code = hit.player.injuryStatus.orEmpty().trim().uppercase()
        return when {
            code.startsWith("IR") -> "on injured reserve"
            code.startsWith("SUSP") -> "suspended"
            else -> "out"
        }
    }

    /** Every followed team's matchup; with no `teams` (an older bridge), the active one's. */
    private fun lineups(state: FantasyState): List<Triple<String, String, Matchup>> =
        if (state.teams.isEmpty()) {
            listOfNotNull(state.matchup?.let { Triple(state.activeTeamKey ?: it.me.teamId, it.me.teamName, it) })
        } else {
            state.teams.mapNotNull { team -> team.matchup?.let { Triple(team.teamKey, TeamSwitcher.name(team), it) } }
        }

    companion object {
        /** The toast in the player. */
        const val TOAST_MS = 10_000L

        /** The card on other screens: longer than a red-zone card, since nothing on screen runs out. */
        const val CARD_MS = 45_000L
    }
}
