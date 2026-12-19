package com.buddyhug.couchside.core.fantasy

import kotlin.math.abs

enum class RecapOutcome { Won, Lost, Tied }

/** Highest-impact bench player who outscored a starter at the same position. */
data class BenchRegret(
    val benchPlayer: FantasyPlayer,
    val starter: FantasyPlayer,
    val extraPoints: Double,
)

/**
 * Monday Recap summary for a finished matchup (HANDOFF §7 Phase 5):
 * outcome headline, margin, MVP, Dud, and biggest Bench Regret.
 */
data class MondayRecap(
    val outcome: RecapOutcome,
    val headline: String,
    val margin: Double,
    val mvp: FantasyPlayer?,
    val dud: FantasyPlayer?,
    val benchRegret: BenchRegret?,
) {
    companion object {
        fun of(matchup: Matchup): MondayRecap? {
            if (matchup.status != MatchupStatus.Final) return null
            val diff = matchup.me.points - matchup.opp.points
            val margin = abs(diff)
            val outcome = when {
                diff > 0.05 -> RecapOutcome.Won
                diff < -0.05 -> RecapOutcome.Lost
                else -> RecapOutcome.Tied
            }
            val headline = when (outcome) {
                RecapOutcome.Won -> "Week ${matchup.week} victory by ${FantasyText.points(margin)}"
                RecapOutcome.Lost -> "Week ${matchup.week} loss by ${FantasyText.points(margin)}"
                RecapOutcome.Tied -> "Week ${matchup.week} tie at ${FantasyText.points(matchup.me.points)}"
            }
            val starters = matchup.me.starters
            val mvp = starters.maxByOrNull { it.points }
            val dud = starters.minByOrNull { it.points }?.takeIf { starters.size > 1 }

            val regret = matchup.me.bench
                .mapNotNull { bench ->
                    val worstSamePos = starters
                        .filter { it.pos.equals(bench.pos, ignoreCase = true) && bench.pos.isNotBlank() }
                        .minByOrNull { it.points }
                        ?: return@mapNotNull null
                    val swing = bench.points - worstSamePos.points
                    if (swing >= 1.0) BenchRegret(bench, worstSamePos, swing) else null
                }
                .maxByOrNull { it.extraPoints }

            return MondayRecap(outcome, headline, margin, mvp, dud, regret)
        }
    }
}

/** A single notable win-probability swing in the matchup's timeline. */
data class MatchupSwing(
    val deltaPct: Int,
    val toPct: Int,
    val reason: String,
)

/**
 * Mid-Sunday "What Did I Miss?" recap (works while Live as well as Final):
 * counts lead changes, finds the biggest win-probability swing, and lists the
 * highest-impact scoring plays.
 */
data class LiveRecap(
    val leadChanges: Int,
    val biggestSwing: MatchupSwing?,
    val topPlays: List<PointsChange>,
) {
    companion object {
        fun of(matchup: Matchup, changes: List<PointsChange>): LiveRecap? {
            val history = matchup.winHistory
            var leadChanges = 0
            var lastSide = 0 // +1 above 50, -1 below 50
            var bestSwing: MatchupSwing? = null
            for (i in history.indices) {
                val value = history[i].value
                val side = when {
                    value > 50 -> 1
                    value < 50 -> -1
                    else -> 0
                }
                if (side != 0) {
                    if (lastSide != 0 && side != lastSide) leadChanges++
                    lastSide = side
                }
                if (i > 0) {
                    val delta = value - history[i - 1].value
                    val reason = history[i].reason.ifBlank { "Score move" }
                    if (abs(delta) >= 3 && (bestSwing == null || abs(delta) > abs(bestSwing.deltaPct))) {
                        bestSwing = MatchupSwing(deltaPct = delta, toPct = value, reason = reason)
                    }
                }
            }
            val topPlays = changes
                .filter { it.delta >= 1.5 }
                .sortedByDescending { it.delta }
                .take(3)
            if (leadChanges == 0 && bestSwing == null && topPlays.isEmpty()) return null
            return LiveRecap(leadChanges = leadChanges, biggestSwing = bestSwing, topPlays = topPlays)
        }
    }
}
