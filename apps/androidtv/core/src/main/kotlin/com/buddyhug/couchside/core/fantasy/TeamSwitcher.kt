package com.buddyhug.couchside.core.fantasy

/**
 * The team switcher (HANDOFF 4.10, mockup's "TEAM SWITCHER"): a mini scoreboard of every
 * followed team, the active one marked, and stepping through them. Pure logic, unit-tested.
 * Team and league names are user-written: shown as plain text only.
 */
object TeamSwitcher {
    /** The most teams a device follows; the bridge enforces it too. */
    const val MAX_TEAMS = 8

    /** How long the island stays focused for ↑/↓ team switching after the last key (HANDOFF 4.10). */
    const val ISLAND_FOCUS_MS = 5_000L

    /** How long the island shows the new team's name after a switch, as the mockup does. */
    const val NAME_FLASH_MS = 2_600L

    /** How often Cycle teams moves on to the next team that's playing. */
    const val CYCLE_MS = 10_000L

    /**
     * Cycle teams' next stop (HANDOFF 4.10): the next followed team, after the active one and
     * going round, with a starter playing now. Null unless two or more are playing, so it
     * stays put on a quiet Sunday morning or with one game left.
     */
    fun nextLive(state: FantasyState): String? {
        val teams = state.teams
        if (teams.count { isLive(it) } < 2) return null
        val at = teams.indexOfFirst { it.teamKey == state.activeTeamKey }.coerceAtLeast(0)
        return (1 until teams.size).asSequence()
            .map { teams[(at + it) % teams.size] }
            .firstOrNull { isLive(it) }
            ?.teamKey
    }

    /** The toast for turning Cycle teams on or off, worded as the mockup's. */
    fun cycleToggle(on: Boolean, now: java.time.Instant): OverlayAlert = OverlayAlert(
        id = "cycle-$on-${now.toEpochMilli()}",
        badge = if (on) "ON" else "OFF",
        title = "Cycle teams",
        subtitle = if (on) "The island rotates through your playing teams every 10 seconds" else "The island stays on the team you pick",
        createdAt = now,
        durationMs = 4_000L,
    )

    /** What ← does to the island. */
    enum class IslandLeft {
        /** Open it; with two or more teams it's focused too, so ↑/↓ switch teams. */
        Open,

        /** It's open: focus it for ↑/↓ team switching rather than closing it. */
        Focus,

        /** Close it (and drop any focus). */
        Close,
    }

    /**
     * ← on the island (the Siri Remote's swipe on the focused island, on the Shield's D-pad):
     * with one team it opens and closes the island as before. With two or more, an open
     * island is focused first, and ← again closes it.
     */
    fun islandLeft(open: Boolean, focused: Boolean, teamCount: Int): IslandLeft = when {
        !open -> IslandLeft.Open
        teamCount >= 2 && !focused -> IslandLeft.Focus
        else -> IslandLeft.Close
    }

    /** ↑ (-1) or ↓ (1) on the focused island, or null for any other key, which ends the focus. */
    fun islandStep(up: Boolean, down: Boolean): Int? = when {
        up -> -1
        down -> 1
        else -> null
    }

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
