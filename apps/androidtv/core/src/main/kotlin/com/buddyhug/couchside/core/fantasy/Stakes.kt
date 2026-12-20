package com.buddyhug.couchside.core.fantasy

import java.time.Instant
import java.util.Locale

/**
 * What one scoring play meant to one followed team: [points] as that team's league scored
 * it, positive for your starter, negative for your opponent's.
 */
data class Stake(val teamKey: String, val team: String, val points: Double, val at: Instant)

/**
 * A player can help one followed team and hurt another: yours in league A, your opponent's in
 * league B (HANDOFF 4.10). The bridge sends each league's matchup on its own, seconds apart,
 * so this remembers each team's latest points change per player for [windowSec], and an
 * alert for that player shows every team's, each by its own league's rules:
 * `+6.5 Saquon Dis · −6.5 Night Shift`.
 */
class Stakes(private val windowSec: Long = WINDOW_SEC) {
    private val byPlayer = HashMap<String, LinkedHashMap<String, Stake>>()

    /** Notes every followed team's starters whose points moved from [before] to [after]. */
    fun record(before: FantasyState?, after: FantasyState, now: Instant) {
        prune(now)
        if (before == null) return
        for ((teamKey, label, was, isNow) in pairs(before, after)) {
            if (!Fantasy.sameMatchup(was, isNow)) continue
            note(was.me, isNow.me, sign = 1.0, teamKey, label, now)
            note(was.opp, isNow.opp, sign = -1.0, teamKey, label, now)
        }
    }

    /** Every team's recent stake in [player], in the order they came in. */
    fun of(player: FantasyPlayer, now: Instant): List<Stake> =
        byPlayer[playerKey(player)]?.values?.filter { now.epochSecond - it.at.epochSecond in 0..windowSec }.orEmpty()

    /** `+6.5 Saquon Dis · −6.5 Night Shift`, or null while only one team has a stake. */
    fun line(player: FantasyPlayer, now: Instant): String? {
        val stakes = of(player, now)
        if (stakes.size < 2) return null
        return stakes.joinToString(" · ") { "${FantasyText.delta(it.points)} ${it.team}" }
    }

    private fun note(was: FantasyTeam, isNow: FantasyTeam, sign: Double, teamKey: String, label: String, now: Instant) {
        val prior = was.roster.associateBy { it.id }
        for (p in isNow.starters) {
            val delta = p.points - (prior[p.id]?.points ?: continue)
            if (kotlin.math.abs(delta) < MIN_DELTA) continue
            byPlayer.getOrPut(playerKey(p)) { LinkedHashMap() }.let { stakes ->
                stakes.remove(teamKey)
                stakes[teamKey] = Stake(teamKey, label, sign * delta, now)
            }
        }
    }

    private fun prune(now: Instant) {
        val players = byPlayer.values.iterator()
        while (players.hasNext()) {
            val stakes = players.next()
            stakes.values.removeIf { stake -> now.epochSecond - stake.at.epochSecond > windowSec }
            if (stakes.isEmpty()) players.remove()
        }
    }

    private data class Pair4(val teamKey: String, val label: String, val was: Matchup, val isNow: Matchup)

    /** Each followed team's matchup before and after; with no `teams` (an older bridge), the active one's. */
    private fun pairs(before: FantasyState, after: FantasyState): List<Pair4> {
        if (after.teams.isEmpty()) {
            val was = before.matchup ?: return emptyList()
            val isNow = after.matchup ?: return emptyList()
            return listOf(Pair4(after.activeTeamKey ?: "", isNow.me.teamName, was, isNow))
        }
        return after.teams.mapNotNull { team ->
            val was = before.team(team.teamKey)?.matchup ?: return@mapNotNull null
            val isNow = team.matchup ?: return@mapNotNull null
            Pair4(team.teamKey, TeamSwitcher.name(team), was, isNow)
        }
    }

    companion object {
        /** Long enough for the slowest league's next read (25 seconds while games are on), with room to spare. */
        const val WINDOW_SEC = 90L
        private const val MIN_DELTA = 0.05

        /**
         * One player across followed teams: the bridge's crosswalk ID (HANDOFF 4.11), which
         * maps Yahoo, Sleeper and ESPN ids to one another, or by name and NFL team when a
         * player has none.
         */
        fun playerKey(p: FantasyPlayer): String =
            p.pid?.takeIf { it.isNotBlank() }?.let { "pid:$it" }
                ?: "${p.name.trim().lowercase(Locale.US)}|${p.nflTeam.uppercase(Locale.US)}"
    }
}
