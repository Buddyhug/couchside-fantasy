package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.OverlayAlert
import java.time.Instant

/** A followed team's game starting: the toast, and the game's channels for its Watch, best first. */
data class SportsKickoff(val alert: OverlayAlert, val channels: List<ChannelMatch>)

/**
 * Teams followed in any league, and teams whose scores are hidden. A team is kept as its
 * league and abbreviation, "nba:NYK", since abbreviations repeat across leagues.
 */
object SportsFollows {
    fun key(league: String, abbr: String): String = "${league.trim().lowercase()}:${abbr.trim().uppercase()}"

    fun keys(game: SportsGame): List<String> = listOf(key(game.league, game.away.abbr), key(game.league, game.home.abbr))

    fun has(game: SportsGame, teams: Set<String>): Boolean = teams.isNotEmpty() && keys(game).any { it in teams }

    /** The teams in [game] that are among [teams]. */
    fun teams(game: SportsGame, teams: Set<String>): List<SportsTeam> =
        if (teams.isEmpty()) emptyList() else listOf(game.away, game.home).filter { key(game.league, it.abbr) in teams }

    fun toggle(teams: Set<String>, key: String): Set<String> = if (key in teams) teams - key else teams + key

    /** NFL codes ("KC"), as spoiler mode and kickoff reminders keep them, as keys here. */
    fun nfl(codes: Set<String>): Set<String> = codes.mapTo(mutableSetOf()) { key(SportsBoard.NFL, it) }

    /** "NYK (NBA)", for Settings. */
    fun label(key: String): String {
        val league = key.substringBefore(':')
        val name = SportsLeagueChoices.all.firstOrNull { it.id == league }?.label ?: league.uppercase()
        return "${key.substringAfter(':')} ($name)"
    }

    /** [state] with the games of [hidden] teams blanked: no score, down, red zone, top players or final wording. */
    fun mask(state: SportsState, hidden: Set<String>): SportsState {
        if (hidden.isEmpty()) return state
        return state.copy(leagues = state.leagues.map { l -> l.copy(games = l.games.map { if (has(it, hidden)) mask(it) else it }) })
    }

    private fun mask(game: SportsGame): SportsGame = game.copy(
        scoreHidden = true,
        // "Final/OT" says it was close.
        detail = if (game.status == SportsStatus.Final) "Final" else game.detail,
        home = blank(game.home, game.status),
        away = blank(game.away, game.status),
        redZone = false,
        possession = null,
        downDistance = null,
        leaders = if (game.status == SportsStatus.Pre) game.leaders else emptyList(),
    )

    /** A finished game's records already count it, so they'd give the result away. */
    private fun blank(team: SportsTeam, status: SportsStatus): SportsTeam =
        team.copy(score = 0, periods = emptyList(), record = team.record.takeIf { status == SportsStatus.Pre })

    /** The first game of a [followed] team that went from not started to on between [before] and [after]. */
    fun kickoff(
        before: SportsState?,
        after: SportsState,
        followed: Set<String>,
        nflMatches: List<ChannelMatch>,
        now: Instant,
    ): SportsKickoff? {
        if (before == null || followed.isEmpty()) return null
        for (league in after.leagues) {
            for (game in league.games) {
                if (!game.isOn || !has(game, followed)) continue
                if (before.game(league.league, game.id)?.status != SportsStatus.Pre) continue
                val team = if (key(game.league, game.away.abbr) in followed) game.away else game.home
                val channels = (if (league.league == SportsBoard.NFL) nflMatches else league.matches).filter { it.gameId == game.id }
                val teams = "${game.away.abbr} at ${game.home.abbr} is on"
                return SportsKickoff(
                    OverlayAlert(
                        id = "sports-start-${league.league}:${game.id}",
                        badge = "★",
                        title = "${team.name.ifBlank { team.abbr }} game starting",
                        subtitle = if (channels.isEmpty()) "$teams. No channel on your sources shows it yet." else "$teams ${channels.first().channelName}",
                        watchGameId = channels.firstOrNull()?.let { "sports:${league.league}:${game.id}" },
                        createdAt = now,
                        durationMs = 12_000L,
                    ),
                    channels,
                )
            }
        }
        return null
    }
}
