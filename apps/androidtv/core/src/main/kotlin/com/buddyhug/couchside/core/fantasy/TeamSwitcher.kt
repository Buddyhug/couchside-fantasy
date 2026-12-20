package com.buddyhug.couchside.core.fantasy

/**
 * The team switcher (HANDOFF 4.10, mockup's "TEAM SWITCHER"): a mini scoreboard of every
 * followed team, the active one marked, and stepping through them. Pure logic, unit-tested.
 * Team and league names are user-written: shown as plain text only.
 */
object TeamSwitcher {
    /** The most teams a device follows; the bridge enforces it too. */
    const val MAX_TEAMS = 8

    /** The provider a team's key names, for the card's first line. */
    fun provider(team: FollowedTeam): String = when {
        team.teamKey.startsWith("sleeper:") -> "Sleeper"
        team.teamKey.startsWith("espn:") -> "ESPN"
        else -> "Yahoo"
    }

    /** The team's own name, or its league's while the bridge hasn't read the matchup yet. */
    fun name(team: FollowedTeam): String = team.matchup?.me?.teamName?.takeIf { it.isNotBlank() }
        ?: team.matchup?.leagueName?.takeIf { it.isNotBlank() }
        ?: "Team ${team.teamKey.substringAfterLast('.')}"

    /** "Sleeper · Dynasty League": the card's first line. */
    fun header(team: FollowedTeam): String {
        val league = team.matchup?.leagueName?.takeIf { it.isNotBlank() }
        return if (league != null) "${provider(team)} · $league" else provider(team)
    }

    /** "85.9 – 79.4", yours first, or why there's no score. */
    fun score(team: FollowedTeam): String {
        val m = team.matchup ?: return "No matchup"
        return "${FantasyText.points(m.me.points)} – ${FantasyText.points(m.opp.points)}"
    }

    /** Whether you're ahead or level, for the score's color. */
    fun leading(team: FollowedTeam): Boolean = team.matchup?.let { it.me.points >= it.opp.points } ?: false

    /** A starter on either side is playing now. */
    fun isLive(team: FollowedTeam): Boolean {
        val m = team.matchup ?: return false
        return (m.me.starters + m.opp.starters).any { it.state == PlayerState.Live || it.state == PlayerState.RedZone }
    }

    /** One line for a menu: "Saquon Dis · 85.9 – 79.4 · Yahoo". */
    fun menuLabel(team: FollowedTeam): String = "${name(team)} · ${score(team)} · ${header(team)}"

    /** Chat messages waiting in the team's league, while it isn't the active one. */
    fun unread(state: FantasyState, team: FollowedTeam): Int =
        if (team.teamKey == state.activeTeamKey) 0 else state.unreadByLeague[team.leagueId] ?: 0

    /** The team [delta] steps from the active one, going round; null with fewer than two teams. */
    fun step(state: FantasyState, delta: Int): String? {
        val teams = state.teams
        if (teams.size < 2) return null
        val at = teams.indexOfFirst { it.teamKey == state.activeTeamKey }.coerceAtLeast(0)
        return teams[Math.floorMod(at + delta, teams.size)].teamKey
    }

    /**
     * The team to name on an alert for [play]: another followed team's play is labeled with
     * that team (its league's name when two followed teams share a name). Null for the active
     * team's, which needs no label.
     */
    fun alertLabel(state: FantasyState, play: Play): String? {
        val key = play.teamKey ?: return null
        if (key == state.activeTeamKey) return null
        val team = state.team(key) ?: return null
        val name = name(team)
        val clash = state.teams.count { name(it) == name } > 1
        return if (clash) team.matchup?.leagueName?.takeIf { it.isNotBlank() } ?: name else name
    }
}
