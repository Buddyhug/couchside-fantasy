package com.buddyhug.couchside.core.fantasy

import java.time.Instant

/**
 * The red-zone card shown over any screen outside the player (the player has its own toast).
 * It is [AlertCenter]'s red-zone alert with nothing on screen, so it ranks drives the same way:
 * the active team's starters, your other teams', then (when asked) the opponent's.
 */
object RedZonePopup {
    /** How long the card waits for an answer. */
    const val SHOW_MS = 20_000L

    /** The card for a starter who just entered the red zone between [before] and [after], or null. */
    fun detect(before: FantasyState?, after: FantasyState, now: Instant, includeOpponents: Boolean = false): OverlayAlert? {
        val alert = AlertCenter.evaluate(
            before = before,
            after = after,
            gameOnScreen = null,
            autoFollow = false,
            now = now,
            includeOpponents = includeOpponents,
        ).alert ?: return null
        return alert.takeIf { it.isRedZone && it.id.startsWith("rz-") }?.copy(durationMs = SHOW_MS)
    }

    /** What to say under the buttons when none of the game's channels is on this TV. */
    fun noChannel(state: FantasyState, gameId: String): String {
        val match = state.matchesFor(gameId).firstOrNull()
        return if (match != null && match.sourceId.equals("app", ignoreCase = true)) {
            "Open this game in ${match.channelName.ifBlank { "its streaming app" }}"
        } else {
            "That channel isn't in your TV's sources"
        }
    }
}
