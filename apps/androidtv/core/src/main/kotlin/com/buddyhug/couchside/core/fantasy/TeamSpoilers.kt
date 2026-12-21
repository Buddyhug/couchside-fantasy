package com.buddyhug.couchside.core.fantasy

/**
 * Spoiler mode per team (borrowed from YouTube TV): NFL teams whose games the viewer hasn't
 * watched yet. Their games show "–" for the score, and their plays, scoring alerts and
 * red-zone flags are dropped. Fantasy points of your own players still show: they're what the
 * app is for, and the Settings row says so.
 */
object TeamSpoilers {
    /** Normalizes a team code the way games carry it ("kc " → "KC"). */
    fun normalize(code: String): String = code.trim().uppercase()

    fun hides(game: Game, hidden: Set<String>): Boolean =
        hidden.isNotEmpty() && (game.home.abbr.uppercase() in hidden || game.away.abbr.uppercase() in hidden)

    /** [state] with the hidden teams' games blanked. The same object when nothing is hidden or nothing matches. */
    fun apply(state: FantasyState, hidden: Set<String>): FantasyState {
        if (hidden.isEmpty()) return state
        val hiddenGames = state.games.filterValues { hides(it, hidden) }
        if (hiddenGames.isEmpty()) return state
        val games = state.games.mapValues { (id, g) ->
            if (id in hiddenGames) g.copy(scoreHidden = true, redZone = false, homeScore = 0, awayScore = 0) else g
        }
        return state.copy(
            games = games,
            plays = state.plays.filter { it.gameId !in hiddenGames },
            changes = state.changes.filter { it.nflTeam.uppercase() !in hidden },
        )
    }
}
