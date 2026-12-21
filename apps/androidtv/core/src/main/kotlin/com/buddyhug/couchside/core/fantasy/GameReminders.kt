package com.buddyhug.couchside.core.fantasy

import java.time.Instant

/**
 * "Notify me" for favorite teams (borrowed from DIRECTV): a toast with Watch when a game
 * for one of the [teams] kicks off. It shows while the player is open with the overlay.
 */
object GameReminders {
    fun normalize(code: String): String = code.trim().uppercase()

    /** The first game that went from not started to live between [before] and [after] and has a team in [teams]. */
    fun kickoff(before: FantasyState?, after: FantasyState, teams: Set<String>, now: Instant): OverlayAlert? {
        if (before == null || teams.isEmpty()) return null
        val started = after.games.values.firstOrNull { game ->
            val was = before.games[game.id]
            was != null && was.status == GameStatus.Pre && game.status == GameStatus.Live &&
                (game.home.abbr.uppercase() in teams || game.away.abbr.uppercase() in teams)
        } ?: return null
        val favorite = if (started.away.abbr.uppercase() in teams) started.away else started.home
        return OverlayAlert(
            id = "kickoff-${started.id}",
            badge = "🏈",
            title = "${favorite.abbr} kickoff",
            subtitle = "${started.away.abbr} at ${started.home.abbr} is on. Press OK to watch.",
            watchGameId = started.id,
            createdAt = now,
            durationMs = 10_000L,
        )
    }
}
