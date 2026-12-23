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
    /** Set on a scoring play of a game: when it happened, so a Replay button can open the archive there. */
    val replayAt: Instant? = null,
    val replayGameId: String? = null,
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
        /** [TIER_ACTIVE], [TIER_OTHER_TEAM] or [TIER_OPPONENT]: a lower tier always wins. */
        val tier: Int = if (isMine) TIER_ACTIVE else TIER_OPPONENT,
        /** The other followed team's name, for a [TIER_OTHER_TEAM] candidate. */
        val teamLabel: String? = null,
    )

    /**
     * Who auto-follow and the red-zone alert prefer when several drives start at once
     * (HANDOFF 4.10): the active team's starters, then your other followed teams' starters,
     * then the active team's opponents (with [BridgeSettings.autoFollowOpponents]).
     * Urgency only orders drives within a tier.
     */
    const val TIER_ACTIVE = 0
    const val TIER_OTHER_TEAM = 1
    const val TIER_OPPONENT = 2

    private val candidateOrder = compareBy<RedZoneCandidate> { it.tier }.thenByDescending { it.urgency }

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
        /** Recorded with this same update first; adds every followed team's stake to a score alert. */
        stakes: Stakes? = null,
    ): AlertDecision {
        if (before == null) return AlertDecision()
        val afterMatchup = after.matchup
        val beforeMatchup = before.matchup
        // The active team's changes count only against the same matchup: not the first
        // snapshot (nothing to diff against) or a switch to another team or week.
        val activeComparable = afterMatchup != null && beforeMatchup != null &&
            before.activeTeamKey == after.activeTeamKey && Fantasy.sameMatchup(beforeMatchup, afterMatchup)

        // 1. Collect newly entered red-zone starters, best first (see TIER_ACTIVE).
        val candidates = mutableListOf<RedZoneCandidate>()
        if (activeComparable) {
            afterMatchup!!
            for (p in newlyInRedZone(beforeMatchup!!.me, afterMatchup.me)) {
                candidates += RedZoneCandidate(p, isMine = true, urgency = redZoneUrgency(p, after.game(p.gameId), afterMatchup, isMine = true))
            }
            if (includeOpponents) {
                for (p in newlyInRedZone(beforeMatchup.opp, afterMatchup.opp)) {
                    candidates += RedZoneCandidate(p, isMine = false, urgency = redZoneUrgency(p, after.game(p.gameId), afterMatchup, isMine = false))
                }
            }
        }
        candidates += otherTeamCandidates(before, after)

        val topCandidate = candidates.minWithOrNull(candidateOrder)
        if (topCandidate != null) {
            val enteredRedZone = topCandidate.player
            val isMine = topCandidate.isMine
            val label = topCandidate.teamLabel?.let { "$it: " } ?: ""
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
                val who = if (isMine) "$label${enteredRedZone.name}" else "Opp ${enteredRedZone.name}"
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
                    title = if (isMine) "$label${enteredRedZone.name} is in the red zone" else "Opp threat: ${enteredRedZone.name} in the red zone",
                    subtitle = subtitle,
                    isRedZone = true,
                    isOpponent = !isMine,
                    watchGameId = if (awayFromGame && bestMatch != null) gameId else null,
                    createdAt = now,
                ),
            )
        }

        // 2. Check for a new scoring play (delta >= MIN_SCORE_DELTA).
        return AlertDecision(alert = scoringPlay(before, after, gameOnScreen, now, stakes))
    }

    /**
     * The active team's newest scoring play between [before] and [after], or null. [evaluate] shows it
     * when no red-zone drive outranks it; the score card outside the player asks for it alone, so a
     * drive starting in the same update doesn't hide the score.
     */
    fun scoringPlay(before: FantasyState?, after: FantasyState, gameOnScreen: String?, now: Instant, stakes: Stakes? = null): OverlayAlert? {
        val afterMatchup = after.matchup ?: return null
        val beforeMatchup = before?.matchup ?: return null
        if (before.activeTeamKey != after.activeTeamKey || !Fantasy.sameMatchup(beforeMatchup, afterMatchup)) return null
        val beforeTop = before.changes.firstOrNull()
        val afterTop = after.changes.firstOrNull()
        if (afterTop != null && afterTop != beforeTop && afterTop.delta >= MIN_SCORE_DELTA) {
            val player = (if (afterTop.mine) afterMatchup.me else afterMatchup.opp)
                .starters.firstOrNull { it.id == afterTop.playerId }
            val game = after.game(player?.gameId)
            val onScreen = player?.gameId != null && player.gameId == gameOnScreen
            val subtitle = listOfNotNull(
                player?.let { stakes?.line(it, now) },
                game?.let { "${it.away.abbr} vs ${it.home.abbr}" },
                if (onScreen) "on screen now" else null,
            ).joinToString(" · ").ifEmpty { afterTop.nflTeam }
            return OverlayAlert(
                id = "score-${afterTop.playerId}-${afterTop.at.toEpochMilli()}",
                badge = FantasyText.delta(afterTop.delta),
                title = "${afterTop.name} (${afterTop.pos} · ${afterTop.nflTeam})",
                subtitle = subtitle,
                isRedZone = false,
                isOpponent = !afterTop.mine,
                watchGameId = null,
                createdAt = now,
                durationMs = 6_000L,
                replayGameId = player?.gameId,
                replayAt = player?.gameId?.let { InstantReplay.playTime(after, it, afterTop.at) },
            )
        }

        return null
    }

    private fun newlyInRedZone(before: FantasyTeam, after: FantasyTeam): List<FantasyPlayer> {
        val was = before.starters.filter { it.state == PlayerState.RedZone }.mapTo(HashSet()) { it.id }
        return after.starters.filter { it.state == PlayerState.RedZone && it.id !in was }
    }

    /** Your other followed teams' starters that just entered the red zone, each labeled with its team. */
    private fun otherTeamCandidates(before: FantasyState, after: FantasyState): List<RedZoneCandidate> {
        if (before.activeTeamKey != after.activeTeamKey) return emptyList()
        val out = mutableListOf<RedZoneCandidate>()
        for (team in after.teams) {
            if (team.teamKey == after.activeTeamKey) continue
            val was = before.team(team.teamKey)?.matchup ?: continue
            val isNow = team.matchup ?: continue
            if (!Fantasy.sameMatchup(was, isNow)) continue
            for (p in newlyInRedZone(was.me, isNow.me)) {
                out += RedZoneCandidate(
                    player = p,
                    isMine = true,
                    urgency = redZoneUrgency(p, after.game(p.gameId), isNow, isMine = true),
                    tier = TIER_OTHER_TEAM,
                    teamLabel = TeamSwitcher.name(team),
                )
            }
        }
        return out
    }

    /**
     * A red-zone or scoring alert for one of your other followed teams (HANDOFF 4.10): their
     * matchups aren't on the panel, so alerts are the only sign of them. Labeled with the team.
     * Your starters only. [evaluate] already covers their red-zone drives (and auto-follows
     * them after the active team's), so this matters when it had nothing to say.
     */
    fun otherTeams(before: FantasyState?, after: FantasyState, now: Instant, stakes: Stakes? = null): OverlayAlert? {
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
                        subtitle = stakes?.line(p, now) ?: "${TeamSwitcher.score(team)} · ${TeamSwitcher.header(team)}",
                        createdAt = now,
                        durationMs = 6_000L,
                    )
                }
            }
            // An opponent's play here says nothing on its own, but when the same player just
            // scored for another of your teams, the alert shows both sides (HANDOFF 4.10).
            if (stakes == null) continue
            val oppWas = was.opp.roster.associateBy { it.id }
            for (p in isNow.opp.starters) {
                val prior = oppWas[p.id] ?: continue
                val delta = p.points - prior.points
                if (delta < MIN_SCORE_DELTA) continue
                val line = stakes.line(p, now) ?: continue
                return OverlayAlert(
                    id = "score-${team.teamKey}-${p.id}-${now.toEpochMilli()}",
                    badge = FantasyText.delta(-delta),
                    title = "${p.name} (${p.pos} · ${p.nflTeam})",
                    subtitle = line,
                    isOpponent = true,
                    createdAt = now,
                    durationMs = 6_000L,
                )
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
