package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.ServerMessage
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Every Sports tab league the bridge has sent, in the order it first sent them (the NFL
 * first). Each `sports` message replaces its league whole.
 */
data class SportsState(val leagues: List<SportsLeague> = emptyList()) {
    fun league(id: String?): SportsLeague? = id?.let { key -> leagues.firstOrNull { it.league == key } }

    /** The game [id] of [league]. Ids are unique within a league only. */
    fun game(league: String, id: String): SportsGame? = league(league)?.games?.firstOrNull { it.id == id }

    val isEmpty: Boolean get() = leagues.all { it.games.isEmpty() }
}

object Sports {
    /**
     * The leagues in a `GET /sports` answer, `{leagues: [...]}`, each as a [ServerMessage.SportsChanged]
     * for [reduce]. A TV that isn't paired yet reads its scores this way, with no channels (docs/bridge-api.md).
     * Empty when the answer doesn't parse.
     */
    fun decodeLeagues(body: String): List<ServerMessage.SportsChanged> = try {
        val root = BridgeProtocol.json.parseToJsonElement(body).jsonObject
        root["leagues"]?.jsonArray.orEmpty().mapNotNull { element ->
            try {
                ServerMessage.SportsChanged(BridgeProtocol.json.decodeFromJsonElement(SportsLeague.serializer(), element))
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    } catch (_: SerializationException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    fun reduce(state: SportsState, message: ServerMessage): SportsState {
        if (message !is ServerMessage.SportsChanged) return state
        val league = message.league
        val at = state.leagues.indexOfFirst { it.league == league.league }
        return if (at < 0) {
            state.copy(leagues = state.leagues + league)
        } else {
            state.copy(leagues = state.leagues.toMutableList().also { it[at] = league })
        }
    }
}

/**
 * The Sports tab's leagues on this TV. The bridge sends every league again after each
 * hello, so a reconnect needs no clearing; [clear] is for unpairing or another bridge.
 */
class SportsStore {
    private val mutable = MutableStateFlow(SportsState())
    val state: StateFlow<SportsState> = mutable.asStateFlow()

    fun apply(message: ServerMessage) = mutable.update { Sports.reduce(it, message) }

    fun clear() {
        mutable.value = SportsState()
    }
}
