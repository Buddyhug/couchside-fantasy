package com.buddyhug.couchside.core.fantasy

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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
    ) : ServerMessage

    /** The whole matchup, whenever anything in it changes. Null once the team has no matchup. */
    data class MatchupChanged(val matchup: Matchup?) : ServerMessage

    /** One game that changed: it replaces the game with its id, or joins the week's games. */
    data class GameChanged(val game: Game) : ServerMessage

    /** Every game's channels on the bridge's sources, after a guide read, override, or schedule change. */
    data class MatchesChanged(val matches: List<ChannelMatch>) : ServerMessage

    /** Pairing finished. Only on a pairing socket, which then closes. */
    data class Paired(val deviceToken: String) : ServerMessage

    /** Such as `yahoo_unavailable`, or `pairing_expired` while pairing. Each is sent once. */
    data class Error(val code: String, val message: String) : ServerMessage

    /** From a bridge that speaks another version of the protocol, which this app can't read. */
    data class Unsupported(val type: String, val version: Int?) : ServerMessage

    /** One this app doesn't read: a later phase's, such as `chat`, or one that couldn't be made out. */
    data class Ignored(val type: String?, val reason: String) : ServerMessage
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
    private class SnapshotPayload(
        val following: Following? = null,
        val matchup: Matchup? = null,
        val games: List<Game> = emptyList(),
        val matches: List<ChannelMatch> = emptyList(),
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
                    .let { ServerMessage.Snapshot(it.following, it.matchup, it.games, it.matches) }
                "matchup" -> {
                    val matchup = message["matchup"] ?: return ServerMessage.Ignored(type, "no matchup")
                    ServerMessage.MatchupChanged(if (matchup is JsonNull) null else json.decodeFromJsonElement<Matchup>(matchup))
                }
                "game" -> {
                    val game = message["game"] ?: return ServerMessage.Ignored(type, "no game")
                    ServerMessage.GameChanged(json.decodeFromJsonElement<Game>(game))
                }
                "matches" -> {
                    val matches = message["matches"] ?: return ServerMessage.Ignored(type, "no matches")
                    ServerMessage.MatchesChanged(json.decodeFromJsonElement<List<ChannelMatch>>(matches))
                }
                "paired" -> message.string("deviceToken")?.let { ServerMessage.Paired(it) }
                    ?: ServerMessage.Ignored(type, "no device token")
                "error" -> ServerMessage.Error(message.string("code") ?: "unknown", message.string("message") ?: "")
                else -> ServerMessage.Ignored(type, "not read by this app yet")
            }
        } catch (e: IllegalArgumentException) {
            // SerializationException is one: a field missing or of the wrong type.
            ServerMessage.Ignored(type, "couldn't be read")
        }
    }

    /** The first message on a device's socket. The bridge starts acting on it in Phase 4, with presence. */
    fun hello(appVersion: String, delaySec: Int? = null): String = buildJsonObject {
        put("t", "hello")
        put("v", VERSION)
        put("device", "tv")
        put("appVersion", appVersion)
        if (delaySec != null) put("delaySec", delaySec)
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

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
