package com.buddyhug.couchside.core.fantasy

import java.time.Instant

/**
 * "Catch me up" when you tune to a game that's already on (YouTube TV's Key Plays): a toast
 * saying how many key plays there have been and the latest one. The rest is in the Game stats sheet.
 */
object CatchUp {
    /** The toast for [sheet], or null for a game that hasn't started, is over, or has had no key plays. */
    fun alert(sheet: GameSheet, now: Instant): OverlayAlert? {
        val game = sheet.game
        if (game.status != GameStatus.Live && game.status != GameStatus.Half) return null
        val last = sheet.plays.lastOrNull() ?: return null
        val n = sheet.plays.size
        return OverlayAlert(
            id = "catchup-${game.id}",
            badge = "⏪",
            title = "Catch up: $n key ${if (n == 1) "play" else "plays"} so far",
            subtitle = "Latest: ${last.text}. Menu → Game stats for the rest.",
            createdAt = now,
            durationMs = 8_000L,
        )
    }
}
