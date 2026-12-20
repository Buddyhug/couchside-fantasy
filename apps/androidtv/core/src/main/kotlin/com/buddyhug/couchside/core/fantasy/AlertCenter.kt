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

    /** Minimum seconds between automatic channel switches so concurrent red-zone drives never ping-pong. */
    const val AUTO_TUNE_COOLDOWN_SEC = 45L

    private data class RedZoneCandidate(
        val player: FantasyPlayer,
        val isMine: Boolean,
        val urgency: Int,
    )

    /**
     * Scores how urgent a red-zone drive is for your matchup:
     * goal-to-go / inside-10, 3rd/4th down, close win-probability leverage, and stacked starters.
     */
    fun redZoneUrgency(player: FantasyPlayer, game: Game?, matchup: Matchup, isMine: Boolean): Int {
        var score = if (isMine) 100 else 65
        val yardsToGoal = yardsToGoal(game)
        if (yardsToGoal != null) {
            score += when {
                yardsToGoal <= 5 -> 45
                yardsToGoal <= 10 -> 35
                yardsToGoal <= 15 -> 20
                else -> 10
            }
        }
        score += when (game?.down) {
            4 -> 20
            3 -> 10
            else -> 0
        }
        score += when (matchup.winChance) {
            in 35..65 -> 30
            in 20..80 -> 20
            else -> 0
        }
        val gameId = player.gameId
        if (gameId != null) {
            val totalStartersInGame = matchup.me.startersIn(gameId).size + matchup.opp.startersIn(gameId).size
            if (totalStartersInGame > 1) score += (totalStartersInGame - 1) * 10
        }
        return score
    }

    private fun yardsToGoal(game: Game?): Int? {
        val spot = game?.yardLine?.trim() ?: return null
        val parts = spot.split(' ')
        if (parts.size != 2) return null
        val yards = parts[1].toIntOrNull() ?: return null
        val offenseAbbr = when (game.offense) {
            TeamSide.Home -> game.home.abbr
            TeamSide.Away -> game.away.abbr
            null -> null
        }
        // Only count as inside the 20 when on the opponent's side of the field (or unknown offense with yards <= 20).
        return if (offenseAbbr == null || !parts[0].equals(offenseAbbr, ignoreCase = true)) {
            yards.takeIf { it in 1..20 }
        } else {
            null
        }
    }

    fun evaluate(
        before: FantasyState?,
        after: FantasyState,
        gameOnScreen: String?,
        autoFollow: Boolean,
        now: Instant,
        includeOpponents: Boolean = false,
        lastAutoTuneAt: Instant? = null,
    ): AlertDecision {
        val afterMatchup = after.matchup ?: return AlertDecision()
        val beforeMatchup = before?.matchup
        // Ignore the initial snapshot (no prior matchup to diff against) or matchup switch.
        if (beforeMatchup == null || !Fantasy.sameMatchup(beforeMatchup, afterMatchup)) {
            return AlertDecision()
        }

        // 1. Collect newly entered red-zone starters (mine, and optionally opponent threats), ranked by urgency.
        val previouslyInRedZoneMine = beforeMatchup.me.starters
            .filter { it.state == PlayerState.RedZone }
            .mapTo(HashSet()) { it.id }

        val candidates = mutableListOf<RedZoneCandidate>()
        for (p in afterMatchup.me.starters) {
            if (p.state == PlayerState.RedZone && p.id !in previouslyInRedZoneMine) {
                candidates += RedZoneCandidate(p, isMine = true, urgency = redZoneUrgency(p, after.game(p.gameId), afterMatchup, isMine = true))
            }
        }
        if (includeOpponents) {
            val previouslyInRedZoneOpp = beforeMatchup.opp.starters
                .filter { it.state == PlayerState.RedZone }
                .mapTo(HashSet()) { it.id }
            for (p in afterMatchup.opp.starters) {
                if (p.state == PlayerState.RedZone && p.id !in previouslyInRedZoneOpp) {
                    candidates += RedZoneCandidate(p, isMine = false, urgency = redZoneUrgency(p, after.game(p.gameId), afterMatchup, isMine = false))
                }
            }
        }

        val topCandidate = candidates.maxByOrNull { it.urgency }
        if (topCandidate != null) {
            val enteredRedZone = topCandidate.player
            val isMine = topCandidate.isMine
            val gameId = enteredRedZone.gameId
            val game = after.game(gameId)
            val bestMatch = gameId?.let { after.matchesFor(it).firstOrNull() }
            val channelText = bestMatch?.let { FantasyGuide.sourceBadge(it) }
            val gameText = game?.let { "${it.away.abbr} vs ${it.home.abbr}" }
            val downText = game?.let { FantasyText.down(it) }
            val awayFromGame = gameId != null && gameId != gameOnScreen
            val cooldownActive = lastAutoTuneAt != null &&
                (now.epochSecond - lastAutoTuneAt.epochSecond) in 0 until AUTO_TUNE_COOLDOWN_SEC

            if (autoFollow && !cooldownActive && awayFromGame && bestMatch != null && !bestMatch.sourceId.equals("app", ignoreCase = true)) {
                val subtitle = listOfNotNull(
                    "Switched to ${channelText ?: bestMatch.channelName}",
                    downText,
                    gameText,
                ).joinToString(" · ")
                val who = if (isMine) enteredRedZone.name else "Opp ${enteredRedZone.name}"
                return AlertDecision(
                    alert = OverlayAlert(
                        id = "rz-auto-${enteredRedZone.id}-${now.toEpochMilli()}",
                        badge = "🔴",
                        title = "Auto-followed: $who in the red zone",
                        subtitle = subtitle,
                        isRedZone = true,
                        isOpponent = !isMine,
                        watchGameId = null,
                        createdAt = now,
                    ),
                    autoTuneGameId = gameId,
                )
            }

            val subtitle = listOfNotNull(
                if (!isMine) "Opponent threat" else null,
                downText,
                gameText,
                channelText,
                if (!awayFromGame && gameId != null) "on screen now" else null,
            ).joinToString(" · ").ifEmpty { "Red zone drive" }

            return AlertDecision(
                alert = OverlayAlert(
                    id = "rz-${enteredRedZone.id}-${now.toEpochMilli()}",
                    badge = "🔴",
                    title = if (isMine) "${enteredRedZone.name} is in the red zone" else "Opp threat: ${enteredRedZone.name} in the red zone",
                    subtitle = subtitle,
                    isRedZone = true,
                    isOpponent = !isMine,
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

    /**
     * A red-zone or scoring alert for one of your other followed teams (HANDOFF 4.10): their
     * matchups aren't on the panel, so alerts are the only sign of them. Labeled with the team,
     * and never auto-follows; the active team's [evaluate] does that. Your starters only.
     */
    fun otherTeams(before: FantasyState?, after: FantasyState, now: Instant): OverlayAlert? {
        if (before == null || before.activeTeamKey != after.activeTeamKey) return null
        for (team in after.teams) {
            if (team.teamKey == after.activeTeamKey) continue
            val was = before.team(team.teamKey)?.matchup ?: continue
            val isNow = team.matchup ?: continue
            if (!Fantasy.sameMatchup(was, isNow)) continue
            val label = TeamSwitcher.name(team)
            val wasById = was.me.roster.associateBy { it.id }
            for (p in isNow.me.starters) {
                val prior = wasById[p.id] ?: continue
                if (p.state == PlayerState.RedZone && prior.state != PlayerState.RedZone) {
                    val game = after.game(p.gameId)
                    return OverlayAlert(
                        id = "rz-${team.teamKey}-${p.id}-${now.toEpochMilli()}",
                        badge = "🔴",
                        title = "$label: ${p.name} is in the red zone",
                        subtitle = listOfNotNull(game?.let { "${it.away.abbr} vs ${it.home.abbr}" }, TeamSwitcher.header(team)).joinToString(" · "),
                        isRedZone = true,
                        watchGameId = p.gameId?.takeIf { after.matchesFor(it).isNotEmpty() },
                        createdAt = now,
                    )
                }
                val delta = p.points - prior.points
                if (delta >= MIN_SCORE_DELTA) {
                    return OverlayAlert(
                        id = "score-${team.teamKey}-${p.id}-${now.toEpochMilli()}",
                        badge = FantasyText.delta(delta),
                        title = "$label: ${p.name} (${p.pos} · ${p.nflTeam})",
                        subtitle = "${TeamSwitcher.score(team)} · ${TeamSwitcher.header(team)}",
                        createdAt = now,
                        durationMs = 6_000L,
                    )
                }
            }
        }
        return null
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
