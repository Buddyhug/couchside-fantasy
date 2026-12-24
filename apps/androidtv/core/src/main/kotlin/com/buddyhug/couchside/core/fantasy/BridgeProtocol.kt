package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.sports.SportsLeague
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** A message from the bridge over the WebSocket (docs/bridge-api.md, "Server → client"). */
sealed interface ServerMessage {
    /** Everything, on connect and reconnect, and when the device's settings or the week change. It replaces all state. */
    data class Snapshot(
        val following: Following?,
        val matchup: Matchup?,
        val games: List<Game>,
        val matches: List<ChannelMatch> = emptyList(),
        val chatRecent: List<ChatMessage> = emptyList(),
        val presence: List<Presence> = emptyList(),
        /** Every followed team with its matchup, the active one among them. Empty from an older bridge. */
        val teams: List<FollowedTeam> = emptyList(),
    ) : ServerMessage

    /**
     * One followed team's whole matchup, whenever anything in it changes. Null once the team
     * has no matchup. [teamKey] null (an older bridge): the active team's.
     */
    data class MatchupChanged(val matchup: Matchup?, val teamKey: String? = null) : ServerMessage

    /** The bridge switched the active team (`team.select`): its league's recent chat and presence. */
    data class TeamSelected(
        val following: Following,
        val chatRecent: List<ChatMessage> = emptyList(),
        val presence: List<Presence> = emptyList(),
    ) : ServerMessage

    /** One game that changed: it replaces the game with its id, or joins the week's games. */
    data class GameChanged(val game: Game) : ServerMessage

    /**
     * Whether the games are current: [staleSince] is set once the bridge's game feed has been
     * failing during games, so clocks and scores may be behind, and null when it answers again.
     */
    data class FeedChanged(val staleSince: String?, val message: String? = null) : ServerMessage

    /** Every game's channels on the bridge's sources, after a guide read, override, or schedule change. */
    data class MatchesChanged(val matches: List<ChannelMatch>) : ServerMessage

    /**
     * One Sports tab league, whole: its games today and their channels. Only after a hello
     * with `sports` true; each league once after the hello, then whenever it changes.
     */
    data class SportsChanged(val league: SportsLeague) : ServerMessage

    /** A scoring or red-zone play stamped with wallTime for the spoiler shield. */
    data class PlayArrived(val play: Play) : ServerMessage

    /** One league chat message. */
    data class ChatArrived(val message: ChatMessage) : ServerMessage

    /** Updated reaction counts on a chat message. */
    data class Reacted(val messageId: String, val reactions: Map<String, Int>) : ServerMessage

    /** Connected league members and what they're watching. */
    data class PresenceChanged(val presence: List<Presence>) : ServerMessage

    /** One-shot remote control command from the owner's paired phone/web companion. */
    data class RemoteCommand(
        val action: String,
        val gameId: String? = null,
        val delayDeltaSec: Int? = null,
        val delaySec: Int? = null,
    ) : ServerMessage

    /** The devices waiting for this TV's yes before they pair, whole, each time the list changes. */
    data class PairRequests(val requests: List<PairRequest>) : ServerMessage

    /** While pairing: the phone finished, and a TV that's paired already has to say yes. */
    data object PairWaiting : ServerMessage

    /** Pairing finished. Only on a pairing socket, which then closes. */
    data class Paired(val deviceToken: String) : ServerMessage

    /** Such as `yahoo_unavailable`, or `pairing_expired` while pairing. Each is sent once. [teamKey]: the followed team it's about. */
    data class Error(val code: String, val message: String, val teamKey: String? = null) : ServerMessage

    /** From a bridge that speaks another version of the protocol, which this app can't read. */
    data class Unsupported(val type: String, val version: Int?) : ServerMessage

    /** One this app doesn't read: a later phase's, such as `chat`, or one that couldn't be made out. */
    data class Ignored(val type: String?, val reason: String) : ServerMessage
}

/** A device waiting for a paired TV's yes: the [code] it shows, and when its request runs out (`pair.requests`). */
@Serializable
data class PairRequest(val id: String, val code: String, val expiresAt: String? = null) {
    /** The code as the waiting device shows it: ABCD EFGH. */
    val spaced: String get() = if (code.length == 8) "${code.take(4)} ${code.drop(4)}" else code

    /** Whether it has run out by [now]. One with no readable time hasn't. */
    fun expired(now: java.time.Instant): Boolean = try {
        expiresAt != null && !now.isBefore(java.time.Instant.parse(expiresAt))
    } catch (e: java.time.format.DateTimeParseException) {
        false
    }
}

/**
 * Reads the bridge's messages and writes the TV's (docs/bridge-api.md, v1).
 * Every message is `{"t": <type>, "v": 1, ...payload}`.
 */
object BridgeProtocol {
    const val VERSION = 1

    /** Fields this app doesn't know are skipped, and a value it doesn't know takes the field's default. */
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    @Serializable
    private class ChatPayload(val recent: List<ChatMessage> = emptyList())

    @Serializable
    private class SnapshotPayload(
        val following: Following? = null,
        val matchup: Matchup? = null,
        val games: List<Game> = emptyList(),
        val matches: List<ChannelMatch> = emptyList(),
        val chat: ChatPayload = ChatPayload(),
        val presence: List<Presence> = emptyList(),
        val teams: List<FollowedTeam> = emptyList(),
    )

    @Serializable
    private class TeamPayload(
        val following: Following,
        val chat: ChatPayload = ChatPayload(),
        val presence: List<Presence> = emptyList(),
    )

    fun decode(text: String): ServerMessage {
        val message = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return ServerMessage.Ignored(null, "not a JSON object")
        val type = (message["t"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return ServerMessage.Ignored(null, "no type")
        val version = (message["v"] as? JsonPrimitive)?.intOrNull
        if (version != VERSION) return ServerMessage.Unsupported(type, version)
        return try {
            when (type) {
                "snapshot" -> json.decodeFromJsonElement<SnapshotPayload>(message)
                    .let { ServerMessage.Snapshot(it.following, it.matchup, it.games, it.matches, it.chat.recent, it.presence, it.teams) }
                "matchup" -> {
                    val matchup = message["matchup"] ?: return ServerMessage.Ignored(type, "no matchup")
                    ServerMessage.MatchupChanged(
                        if (matchup is JsonNull) null else json.decodeFromJsonElement<Matchup>(matchup),
                        message.string("teamKey"),
                    )
                }
                "team" -> json.decodeFromJsonElement<TeamPayload>(message)
                    .let { ServerMessage.TeamSelected(it.following, it.chat.recent, it.presence) }
                "game" -> {
                    val game = message["game"] ?: return ServerMessage.Ignored(type, "no game")
                    ServerMessage.GameChanged(json.decodeFromJsonElement<Game>(game))
                }
                "feed" -> {
                    if ("staleSince" !in message) return ServerMessage.Ignored(type, "no staleSince")
                    ServerMessage.FeedChanged(message.string("staleSince"), message.string("message"))
                }
                "matches" -> {
                    val matches = message["matches"] ?: return ServerMessage.Ignored(type, "no matches")
                    ServerMessage.MatchesChanged(json.decodeFromJsonElement<List<ChannelMatch>>(matches))
                }
                "sports" -> ServerMessage.SportsChanged(json.decodeFromJsonElement<SportsLeague>(message))
                "play" -> {
                    val play = message["play"] ?: return ServerMessage.Ignored(type, "no play")
                    ServerMessage.PlayArrived(json.decodeFromJsonElement<Play>(play))
                }
                "chat" -> {
                    val chat = message["message"] ?: return ServerMessage.Ignored(type, "no message")
                    ServerMessage.ChatArrived(json.decodeFromJsonElement<ChatMessage>(chat))
                }
                "react" -> {
                    val id = message.string("messageId") ?: return ServerMessage.Ignored(type, "no messageId")
                    val reactions = message["reactions"] ?: return ServerMessage.Ignored(type, "no reactions")
                    ServerMessage.Reacted(id, json.decodeFromJsonElement<Map<String, Int>>(reactions))
                }
                "presence" -> {
                    val presence = message["presence"] ?: return ServerMessage.Ignored(type, "no presence")
                    ServerMessage.PresenceChanged(json.decodeFromJsonElement<List<Presence>>(presence))
                }
                "remote" -> {
                    val action = message.string("action") ?: return ServerMessage.Ignored(type, "no action")
                    ServerMessage.RemoteCommand(
                        action = action,
                        gameId = message.string("gameId"),
                        delayDeltaSec = (message["delayDeltaSec"] as? JsonPrimitive)?.intOrNull,
                        delaySec = (message["delaySec"] as? JsonPrimitive)?.intOrNull,
                    )
                }
                "pair.requests" -> {
                    val requests = message["requests"] ?: return ServerMessage.Ignored(type, "no requests")
                    ServerMessage.PairRequests(json.decodeFromJsonElement<List<PairRequest>>(requests))
                }
                "pair.waiting" -> ServerMessage.PairWaiting
                "paired" -> message.string("deviceToken")?.let { ServerMessage.Paired(it) }
                    ?: ServerMessage.Ignored(type, "no device token")
                "error" -> ServerMessage.Error(message.string("code") ?: "unknown", message.string("message") ?: "", message.string("teamKey"))
                else -> ServerMessage.Ignored(type, "not read by this app yet")
            }
        } catch (e: IllegalArgumentException) {
            // SerializationException is one: a field missing or of the wrong type.
            ServerMessage.Ignored(type, "couldn't be read")
        }
    }

    /**
     * The first message on a device's socket. `teams: true` says this app reads `teamKey`, so
     * the bridge sends every followed team's matchups, plays and chat (HANDOFF 4.10).
     * [sports] says this TV shows the Sports tab: the bridge then reads the other leagues'
     * scoreboards and sends `sports` messages, so leave it off until the tab is there.
     */
    fun hello(appVersion: String, delaySec: Int? = null, sports: Boolean = false, sportsLeagues: List<String>? = null): String = buildJsonObject {
        put("t", "hello")
        put("v", VERSION)
        put("device", "tv")
        put("appVersion", appVersion)
        if (delaySec != null) put("delaySec", delaySec)
        put("teams", true)
        if (sports) put("sports", true)
        if (sports && sportsLeagues != null) put("sportsLeagues", JsonArray(sportsLeagues.map(::JsonPrimitive)))
        // This app can show "Let this device pair?", so the bridge holds new devices for its yes.
        put("approvals", true)
    }.toString()

    /** The body of `POST /pair/requests/:id`: this TV's answer about a waiting device. */
    fun pairAnswer(allow: Boolean): String = buildJsonObject { put("allow", allow) }.toString()

    /** The Sports tab's leagues picked on this TV (besides the NFL, which always comes). */
    fun sportsLeagues(leagues: List<String>): String = buildJsonObject {
        put("t", "sports.leagues")
        put("v", VERSION)
        put("leagues", JsonArray(leagues.map(::JsonPrimitive)))
    }.toString()

    /** Makes one of the device's followed teams the active one, kept on the bridge. */
    fun teamSelect(teamKey: String): String = buildJsonObject {
        put("t", "team.select")
        put("v", VERSION)
        put("teamKey", teamKey)
    }.toString()

    /** Picks a game's channel by hand on the bridge, or with null [channelId] goes back to the matched channels. */
    fun matchOverride(gameId: String, sourceId: String?, channelId: String?): String = buildJsonObject {
        put("t", "match.override")
        put("v", VERSION)
        put("gameId", gameId)
        if (channelId == null) {
            put("channelId", JsonNull)
        } else {
            if (sourceId != null) put("sourceId", sourceId)
            put("channelId", channelId)
        }
    }.toString()

    /** Reports what this TV is currently watching and its stream delay, for league presence. */
    fun watching(gameId: String?, channelLabel: String?, delaySec: Int?): String = buildJsonObject {
        put("t", "watching")
        put("v", VERSION)
        if (gameId != null) put("gameId", gameId)
        if (channelLabel != null) put("channelLabel", channelLabel)
        if (delaySec != null) put("delaySec", delaySec)
    }.toString()

    /** Sends a league chat message, quick taunt, or gloat. */
    fun chatSend(text: String, kind: String = "text", refPlayId: String? = null, gameId: String? = null): String = buildJsonObject {
        put("t", "chat.send")
        put("v", VERSION)
        put("text", text)
        put("kind", kind)
        if (refPlayId != null) put("refPlayId", refPlayId)
        if (gameId != null) put("gameId", gameId)
    }.toString()

    /** Toggles an emoji reaction on a chat message. */
    fun chatReact(messageId: String, emoji: String): String = buildJsonObject {
        put("t", "chat.react")
        put("v", VERSION)
        put("messageId", messageId)
        put("emoji", emoji)
    }.toString()

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
