package com.buddyhug.couchside.core.fantasy

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import kotlin.math.abs

/** How the TV stands with its bridge. */
sealed interface BridgeLink {
    /** No bridge set up, or this TV isn't paired with it: no fantasy on screen. */
    data object Off : BridgeLink

    /** Opening the socket. The snapshot isn't in yet. */
    data object Connecting : BridgeLink

    /** Connected, with the snapshot in. */
    data object Live : BridgeLink

    /** The connection dropped or couldn't be made. The next try is at [at], and what came last stays on screen. */
    data class Retrying(val at: Instant, val reason: String) : BridgeLink

    /** The bridge doesn't know this TV any more (401): pair again. */
    data class Unpaired(val reason: String) : BridgeLink
}

/** A problem the bridge reported, such as Yahoo not answering. A matchup clears it. */
data class BridgeProblem(val code: String, val message: String) {
    /** Yahoo took the sign-in back, as when its password changed: this TV gets no more league data until it pairs again. */
    val needsPairing: Boolean get() = code == "yahoo_reauth_required"
}

/**
 * A starter's points moving, seen by comparing one matchup with the next. It makes
 * the Live Feed until the bridge sends plays, and the island's points light up.
 */
data class PointsChange(
    val playerId: String,
    val name: String,
    val pos: String,
    val nflTeam: String,
    val mine: Boolean,
    val delta: Double,
    val points: Double,
    val at: Instant,
)

/** Everything the overlay shows, from the bridge. */
data class FantasyState(
    val link: BridgeLink = BridgeLink.Off,
    val following: Following? = null,
    val matchup: Matchup? = null,
    /** This week's games, by id. */
    val games: Map<String, Game> = emptyMap(),
    /** Each game's matched channels on the bridge's sources, best first. */
    val matches: List<ChannelMatch> = emptyList(),
    val problem: BridgeProblem? = null,
    /** Newest first. */
    val changes: List<PointsChange> = emptyList(),
) {
    fun game(id: String?): Game? = id?.let { games[it] }

    fun matchesFor(gameId: String): List<ChannelMatch> = matches.filter { it.gameId == gameId }
}

object Fantasy {
    /** How many points changes the Live Feed keeps. */
    const val MAX_CHANGES = 40

    /** [state] after [message] came in at [now]. */
    fun reduce(state: FantasyState, message: ServerMessage, now: Instant): FantasyState = when (message) {
        is ServerMessage.Snapshot -> state.copy(
            link = BridgeLink.Live,
            following = message.following,
            matchup = message.matchup,
            games = message.games.associateBy { it.id },
            matches = message.matches,
            problem = null,
            // A reconnect brings the same matchup back: the feed carries on.
            changes = if (sameMatchup(state.matchup, message.matchup)) state.changes else emptyList(),
        )
        is ServerMessage.MatchupChanged -> state.copy(
            matchup = message.matchup,
            problem = null,
            changes = if (sameMatchup(state.matchup, message.matchup)) {
                (changes(state.matchup!!, message.matchup!!, now) + state.changes).take(MAX_CHANGES)
            } else {
                emptyList()
            },
        )
        is ServerMessage.GameChanged -> state.copy(games = state.games + (message.game.id to message.game))
        is ServerMessage.MatchesChanged -> state.copy(matches = message.matches)
        is ServerMessage.Error -> state.copy(problem = BridgeProblem(message.code, message.message))
        is ServerMessage.Unsupported -> state.copy(
            problem = BridgeProblem(
                "unsupported",
                "The bridge speaks a version of its protocol this Couchside can't read. Update Couchside.",
            ),
        )
        is ServerMessage.Paired, is ServerMessage.Ignored -> state
    }

    /** The same week of the same two teams, so one can follow on from the other. */
    fun sameMatchup(a: Matchup?, b: Matchup?): Boolean =
        a != null && b != null && a.week == b.week && a.me.teamId == b.me.teamId && a.opp.teamId == b.opp.teamId

    /** The starters whose points moved from [before] to [after], mine first, in lineup order. */
    fun changes(before: Matchup, after: Matchup, now: Instant): List<PointsChange> =
        changes(before.me, after.me, mine = true, now) + changes(before.opp, after.opp, mine = false, now)

    private fun changes(before: FantasyTeam, after: FantasyTeam, mine: Boolean, now: Instant): List<PointsChange> {
        val was = before.roster.associate { it.id to it.points }
        return after.starters.mapNotNull { player ->
            val old = was[player.id] ?: return@mapNotNull null
            val delta = player.points - old
            if (abs(delta) < 0.05) return@mapNotNull null
            PointsChange(player.id, player.name, player.pos, player.nflTeam, mine, delta, player.points, now)
        }
    }
}

/** The fantasy state the app shows, changed by the bridge client. Safe to use from any thread. */
class FantasyStore(private val clock: () -> Instant = Instant::now) {
    private val mutable = MutableStateFlow(FantasyState())
    val state: StateFlow<FantasyState> = mutable.asStateFlow()

    fun apply(message: ServerMessage) = mutable.update { Fantasy.reduce(it, message, clock()) }

    fun link(link: BridgeLink) = mutable.update { it.copy(link = link) }

    /** Unpaired or signed out: nothing of the old matchup stays. */
    fun clear(link: BridgeLink = BridgeLink.Off) {
        mutable.value = FantasyState(link = link)
    }
}
