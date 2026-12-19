package com.buddyhug.couchside.core.fantasy

import java.time.Instant

/**
 * A pop-up toast over the player (HANDOFF §1, §4.4; mockup's `.toast`):
 * red-zone alert (with optional Watch action), scoring play, or setting toggle.
 */
data class OverlayAlert(
    val id: String,
    /** Short left badge, e.g. "🔴", "+6.5", "ON", "OFF". */
    val badge: String,
    val title: String,
    val subtitle: String,
    val isRedZone: Boolean = false,
    val isOpponent: Boolean = false,
    /** Non-null when pressing Watch / OK should tune to this game. */
    val watchGameId: String? = null,
    val createdAt: Instant,
    val durationMs: Long = 7_500L,
)

/** Result of evaluating a state update: an optional toast and an optional auto-follow tune target. */
data class AlertDecision(
    val alert: OverlayAlert? = null,
    val autoTuneGameId: String? = null,
)

/**
 * Decides when to show red-zone or scoring toasts and when auto-follow should switch
 * channels (HANDOFF §4.4, §7 Phase 3; mockup's alert logic). Pure logic, unit-tested.
 */
object AlertCenter {
    /** Minimum fantasy-point move to trigger a score toast (avoids noisy 0.1-yd ticks). */
    const val MIN_SCORE_DELTA = 1.0

    fun evaluate(
        before: FantasyState?,
        after: FantasyState,
        gameOnScreen: String?,
        autoFollow: Boolean,
        now: Instant,
    ): AlertDecision {
        val afterMatchup = after.matchup ?: return AlertDecision()
        val beforeMatchup = before?.matchup
        // Ignore the initial snapshot (no prior matchup to diff against) or matchup switch.
        if (beforeMatchup == null || !Fantasy.sameMatchup(beforeMatchup, afterMatchup)) {
            return AlertDecision()
        }

        // 1. Check if any of my starters just entered the red zone.
        val previouslyInRedZone = beforeMatchup.me.starters
            .filter { it.state == PlayerState.RedZone }
            .mapTo(HashSet()) { it.id }

        val enteredRedZone = afterMatchup.me.starters.firstOrNull {
            it.state == PlayerState.RedZone && it.id !in previouslyInRedZone
        }
        if (enteredRedZone != null) {
            val gameId = enteredRedZone.gameId
            val game = after.game(gameId)
            val bestMatch = gameId?.let { after.matchesFor(it).firstOrNull() }
            val channelText = bestMatch?.let { FantasyGuide.sourceBadge(it) }
            val gameText = game?.let { "${it.away.abbr} vs ${it.home.abbr}" }
            val awayFromGame = gameId != null && gameId != gameOnScreen

            if (autoFollow && awayFromGame && bestMatch != null && !bestMatch.sourceId.equals("app", ignoreCase = true)) {
                val subtitle = listOfNotNull("Switched to ${channelText ?: bestMatch.channelName}", gameText).joinToString(" · ")
                return AlertDecision(
                    alert = OverlayAlert(
                        id = "rz-auto-${enteredRedZone.id}-${now.toEpochMilli()}",
                        badge = "🔴",
                        title = "Auto-followed: ${enteredRedZone.name} in the red zone",
                        subtitle = subtitle,
                        isRedZone = true,
                        watchGameId = null,
                        createdAt = now,
                    ),
                    autoTuneGameId = gameId,
                )
            }

            val subtitle = listOfNotNull(
                gameText,
                channelText,
                if (!awayFromGame && gameId != null) "on screen now" else null,
            ).joinToString(" · ").ifEmpty { "Red zone drive" }

            return AlertDecision(
                alert = OverlayAlert(
                    id = "rz-${enteredRedZone.id}-${now.toEpochMilli()}",
                    badge = "🔴",
                    title = "${enteredRedZone.name} is in the red zone",
                    subtitle = subtitle,
                    isRedZone = true,
                    watchGameId = if (awayFromGame && bestMatch != null) gameId else null,
                    createdAt = now,
                ),
            )
        }

        // 2. Check for a new scoring play (delta >= MIN_SCORE_DELTA).
        val beforeTop = before.changes.firstOrNull()
        val afterTop = after.changes.firstOrNull()
        if (afterTop != null && afterTop != beforeTop && afterTop.delta >= MIN_SCORE_DELTA) {
            val player = (if (afterTop.mine) afterMatchup.me else afterMatchup.opp)
                .starters.firstOrNull { it.id == afterTop.playerId }
            val game = after.game(player?.gameId)
            val onScreen = player?.gameId != null && player.gameId == gameOnScreen
            val subtitle = listOfNotNull(
                game?.let { "${it.away.abbr} vs ${it.home.abbr}" },
                if (onScreen) "on screen now" else null,
            ).joinToString(" · ").ifEmpty { afterTop.nflTeam }
            return AlertDecision(
                alert = OverlayAlert(
                    id = "score-${afterTop.playerId}-${afterTop.at.toEpochMilli()}",
                    badge = FantasyText.delta(afterTop.delta),
                    title = "${afterTop.name} (${afterTop.pos} · ${afterTop.nflTeam})",
                    subtitle = subtitle,
                    isRedZone = false,
                    isOpponent = !afterTop.mine,
                    watchGameId = null,
                    createdAt = now,
                    durationMs = 6_000L,
                ),
            )
        }

        return AlertDecision()
    }

    fun autoFollowToggle(on: Boolean, now: Instant): OverlayAlert = OverlayAlert(
        id = "autofollow-$on-${now.toEpochMilli()}",
        badge = if (on) "ON" else "OFF",
        title = "Auto-follow red zone",
        subtitle = if (on) "Jumps to any matched channel where your player is about to score" else "You'll get a Watch prompt instead",
        createdAt = now,
        durationMs = 4_500L,
    )

    private val inactiveCodes = setOf("O", "OUT", "IR", "INACTIVE", "PUP", "SUSP", "D", "DOUBTFUL")

    /**
     * Pregame inactives alert (HANDOFF §7 Phase 5): flags any starter in your lineup
     * whose game hasn't kicked off yet and who is listed Out, Inactive, IR, or Doubtful.
     */
    fun inactivesAlert(matchup: Matchup, now: Instant): OverlayAlert? {
        val flagged = matchup.me.starters.filter { player ->
            player.state == PlayerState.Pre &&
                player.injuryStatus?.trim()?.uppercase()?.let { it in inactiveCodes } == true
        }
        if (flagged.isEmpty()) return null
        val names = flagged.joinToString(", ") { "${it.name} (${it.injuryStatus})" }
        return OverlayAlert(
            id = "inactives-${matchup.week}-${flagged.joinToString("-") { it.id }}",
            badge = "⚠️",
            title = if (flagged.size == 1) "Inactive starter in your lineup" else "${flagged.size} inactive starters in your lineup",
            subtitle = "$names · swap before kickoff",
            isRedZone = true,
            createdAt = now,
            durationMs = 9_000L,
        )
    }
}
