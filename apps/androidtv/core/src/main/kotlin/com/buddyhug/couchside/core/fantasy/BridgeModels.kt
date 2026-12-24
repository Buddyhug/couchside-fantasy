package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.format.DateTimeParseException

// The fantasy bridge's models, as docs/bridge-api.md (v1) has them. League,
// team and player names are user-written or Yahoo's: they're kept as they
// come and shown as plain text, never read as markup.
//
// A value a newer bridge sends that this app doesn't know reads as Unknown
// (or null), rather than losing the whole message.

/** The league and team a device follows, from `PUT /device/settings`. With several, the active one. `teamId` is its teamKey. */
@Serializable
data class Following(val leagueId: String, val teamId: String)

/**
 * One of the teams a device follows (HANDOFF 4.10), with its latest matchup. `teamKey` is
 * the team's id, which names its league and provider too.
 */
@Serializable
data class FollowedTeam(
    val teamKey: String,
    val leagueId: String,
    val teamId: String = teamKey,
    val matchup: Matchup? = null,
)

@Serializable
data class TeamRef(val abbr: String, val name: String)

@Serializable
enum class GameStatus {
    @SerialName("pre") Pre,
    @SerialName("live") Live,
    @SerialName("half") Half,
    @SerialName("final") Final,
    Unknown,
}

@Serializable
enum class TeamSide {
    @SerialName("home") Home,
    @SerialName("away") Away,
}

/** One NFL game, as ESPN's scoreboard has it. */
@Serializable
data class Game(
    val id: String,
    val week: Int = 0,
    val kickoff: String? = null,
    val home: TeamRef,
    val away: TeamRef,
    /** Who has the ball, while the game is on. */
    val offense: TeamSide? = null,
    val status: GameStatus = GameStatus.Unknown,
    val quarter: Int? = null,
    val clock: String? = null,
    val down: Int? = null,
    val distance: Int? = null,
    /** Where the ball is, such as "BAL 31". */
    val yardLine: String? = null,
    val redZone: Boolean = false,
    val homeScore: Int = 0,
    val awayScore: Int = 0,
    /** The betting line before kickoff, like "KC -2.5". Shown only when [BridgeSettings.showLines] is on. */
    val line: String? = null,
    /** The over/under total before kickoff. */
    val overUnder: Double? = null,
    /** Set on this TV, never by the bridge: a team in this game is on the spoiler-hide list ([TeamSpoilers]), so the score reads "–". */
    @kotlinx.serialization.Transient val scoreHidden: Boolean = false,
) {
    /** The away score as shown: "–" while hidden. */
    val awayScoreText: String get() = if (scoreHidden) "–" else awayScore.toString()

    /** The home score as shown: "–" while hidden. */
    val homeScoreText: String get() = if (scoreHidden) "–" else homeScore.toString()

    /** Read from [kickoff] once: the guide compares it with every program on its rows. */
    val kickoffTime: Instant? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        kickoff?.let {
            try {
                Instant.parse(it)
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }

    /** On, or at halftime. */
    val isOn: Boolean get() = status == GameStatus.Live || status == GameStatus.Half
}

@Serializable
enum class ChannelQuality {
    @SerialName("uhd") Uhd,
    @SerialName("hd") Hd,
    @SerialName("sd") Sd,
    Unknown,
}

/** One channel on one of the bridge's sources that carries a game (docs/bridge-api.md). */
@Serializable
data class ChannelMatch(
    val gameId: String,
    val sourceId: String,
    val channelId: String,
    val channelNumber: Double? = null,
    val channelName: String,
    val confidence: Double = 0.0,
    val isManual: Boolean = false,
    val quality: ChannelQuality? = null,
)

@Serializable
enum class PlayerState {
    @SerialName("pre") Pre,
    @SerialName("live") Live,

    /** The player's team is driving inside the 20. Never a defense. */
    @SerialName("redzone") RedZone,
    @SerialName("final") Final,
    @SerialName("bye") Bye,
    Unknown,
}

@Serializable
data class FantasyPlayer(
    val id: String,
    val name: String,
    val pos: String = "",
    /** QB, RB, WR, TE, FLEX, SF, K, DEF, BN or IR. */
    val slot: String = "",
    val nflTeam: String = "",
    /** The player's game, when the feed has the week. */
    val gameId: String? = null,
    val points: Double = 0.0,
    /** Null until player projections come from a source. */
    val projected: Double? = null,
    val remaining: Double? = null,
    /** "7 rec · 112 yd · 1 TD", when the bridge fills it in. */
    val line: String? = null,
    /** Injury/availability designation (O, OUT, D, Q, IR, INACTIVE) for pregame inactives alerts. */
    val injuryStatus: String? = null,
    val state: PlayerState = PlayerState.Unknown,
    /**
     * The same player's ID in every league (HANDOFF 4.11, the bridge's player crosswalk).
     * Null from an older bridge, before it has read Sleeper's player list, or when no player fit.
     */
    val pid: String? = null,
) {
    /** In the lineup: everyone but the bench and IR, whose points don't count. */
    val isStarter: Boolean get() = slot != "BN" && slot != "IR"

    /** Points can still come: the game hasn't started or is on. */
    val isYetToPlay: Boolean
        get() = state == PlayerState.Pre || state == PlayerState.Live || state == PlayerState.RedZone

    /** Playing now. */
    val isPlaying: Boolean get() = state == PlayerState.Live || state == PlayerState.RedZone
}

/** One side of a matchup. Its roster comes in Yahoo's order: starters by slot, then the bench and IR. */
@Serializable
data class FantasyTeam(
    val teamId: String,
    val teamName: String,
    val points: Double = 0.0,
    val projectedFinal: Double = 0.0,
    val roster: List<FantasyPlayer> = emptyList(),
) {
    val starters: List<FantasyPlayer> get() = roster.filter { it.isStarter }

    val bench: List<FantasyPlayer> get() = roster.filterNot { it.isStarter }

    /** Starters whose points can still come: "4 yet to play". */
    val yetToPlay: Int get() = starters.count { it.isYetToPlay }

    /** The starters in [gameId], for the ON SCREEN tags. None when [gameId] is null. */
    fun startersIn(gameId: String?): List<FantasyPlayer> =
        if (gameId == null) emptyList() else starters.filter { it.gameId == gameId }
}

@Serializable
enum class MatchupStatus {
    @SerialName("pre") Pre,
    @SerialName("live") Live,
    @SerialName("final") Final,
    Unknown,
}

/** A point on the win-chance graph, with what moved it, such as "Stone +6.5". */
@Serializable
data class WinPoint(val at: String, val value: Int, val reason: String = "")

@Serializable
data class Matchup(
    val week: Int = 0,
    val status: MatchupStatus = MatchupStatus.Unknown,
    val isPlayoffs: Boolean = false,
    val leagueName: String = "",
    /** Such as "½-PPR Superflex". */
    val scoring: String = "",
    val me: FantasyTeam,
    val opp: FantasyTeam,
    /** 0 to 100, whole. */
    val winChance: Int = 50,
    /** What the opponent projects to finish with, less my points (HANDOFF 4.6). */
    val need: Double = 0.0,
    /** What my starters still to play project to add. */
    val myRemaining: Double = 0.0,
    /** False while the numbers come from Yahoo's team projections. */
    val playerProjections: Boolean = false,
    /** Player ids, top 4 a side. Empty without player projections. */
    val countingOn: List<String> = emptyList(),
    val rootAgainst: List<String> = emptyList(),
    val winHistory: List<WinPoint> = emptyList(),
)

@Serializable
enum class PlayKind {
    @SerialName("score") Score,
    @SerialName("redzone") RedZone,
    @SerialName("big") Big,
    @SerialName("turnover") Turnover,
    Unknown,
}

@Serializable
enum class PlaySide {
    @SerialName("me") Me,
    @SerialName("opp") Opp,
    Unknown,
}

/** A scoring or red-zone play stamped with wallTime for the client spoiler shield (docs/bridge-api.md). */
@Serializable
data class Play(
    val id: String,
    val gameId: String,
    val wallTime: String,
    val kind: PlayKind = PlayKind.Unknown,
    val playerId: String? = null,
    val side: PlaySide? = null,
    /** The followed team whose matchup the play moved (HANDOFF 4.10). Null from an older bridge: the active team. */
    val teamKey: String? = null,
    val text: String = "",
    val fantasyPoints: Double? = null,
)

@Serializable
enum class ChatKind {
    @SerialName("text") Text,
    @SerialName("taunt") Taunt,
    @SerialName("gloat") Gloat,
    @SerialName("event") Event,
    Unknown,
}

@Serializable
data class ChatMessage(
    val id: String,
    val leagueId: String,
    val userId: String,
    val userName: String,
    val teamName: String = "",
    val text: String,
    val wallTime: String,
    val kind: ChatKind = ChatKind.Text,
    val refPlayId: String? = null,
    /** The NFL game this message was sent about: a thread inside the league's chat. Null for the league at large. */
    val gameId: String? = null,
    val reactions: Map<String, Int> = emptyMap(),
)

@Serializable
enum class PresenceDevice {
    @SerialName("tv") Tv,
    @SerialName("phone") Phone,
    @SerialName("web") Web,
    Unknown,
}

@Serializable
data class Presence(
    val userId: String,
    val name: String,
    val teamName: String = "",
    val gameId: String? = null,
    val channelLabel: String? = null,
    val delaySec: Int? = null,
    val device: PresenceDevice = PresenceDevice.Tv,
)
