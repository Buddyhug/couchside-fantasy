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

/** The bridge's game feed stopped answering at [since] (an ISO time), so the games on screen may be behind. */
data class ScoresDelayed(val since: String, val message: String) {
    companion object {
        const val DEFAULT_MESSAGE = "ESPN's scoreboard isn't answering. Game clocks and scores may be behind."
    }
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
    /** Recent league chat messages, oldest first. */
    val chat: List<ChatMessage> = emptyList(),
    /** Connected leaguemates and what they're watching. */
    val presence: List<Presence> = emptyList(),
    /** Recent plays from the bridge (newest first), held by the spoiler shield before display. */
    val plays: List<Play> = emptyList(),
    /** Unread chat count shown on the floating island while chat is closed. */
    val unreadChat: Int = 0,
    val problem: BridgeProblem? = null,
    /** Set while the bridge's game feed is failing during games: clocks and scores may be behind. */
    val scoresDelayed: ScoresDelayed? = null,
    /** Newest first. */
    val changes: List<PointsChange> = emptyList(),
) {
    fun game(id: String?): Game? = id?.let { games[it] }

    fun matchesFor(gameId: String): List<ChannelMatch> = matches.filter { it.gameId == gameId }

    fun watchersOf(gameId: String): List<Presence> =
        presence.filter { it.gameId == gameId && it.userId != following?.teamId }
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
            chat = message.chatRecent,
            presence = message.presence,
            problem = null,
            // The bridge sends `feed` after the snapshot while the games are still stale.
            scoresDelayed = null,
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
        is ServerMessage.FeedChanged -> state.copy(
            scoresDelayed = message.staleSince?.let { ScoresDelayed(it, message.message ?: ScoresDelayed.DEFAULT_MESSAGE) },
        )
        is ServerMessage.MatchesChanged -> state.copy(matches = message.matches)
        is ServerMessage.PlayArrived -> state.copy(plays = (listOf(message.play) + state.plays).take(MAX_CHANGES))
        is ServerMessage.ChatArrived -> {
            val updated = (state.chat.filterNot { it.id == message.message.id } + message.message).takeLast(50)
            state.copy(chat = updated, unreadChat = state.unreadChat + 1)
        }
        is ServerMessage.Reacted -> state.copy(
            chat = state.chat.map { if (it.id == message.messageId) it.copy(reactions = message.reactions) else it },
        )
        is ServerMessage.PresenceChanged -> state.copy(presence = message.presence)
        is ServerMessage.Error -> state.copy(problem = BridgeProblem(message.code, message.message))
        is ServerMessage.Unsupported -> state.copy(
            problem = BridgeProblem(
                "unsupported",
                "The bridge speaks a version of its protocol this Couchside can't read. Update Couchside.",
            ),
        )
        is ServerMessage.Paired, is ServerMessage.RemoteCommand, is ServerMessage.Ignored -> state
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

    fun markChatRead() = mutable.update { if (it.unreadChat == 0) it else it.copy(unreadChat = 0) }

    /** Unpaired or signed out: nothing of the old matchup stays. */
    fun clear(link: BridgeLink = BridgeLink.Off) {
        mutable.value = FantasyState(link = link)
    }
}
