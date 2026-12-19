package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.LossyListSerializer
import com.buddyhug.couchside.core.PlayerAnswer
import com.buddyhug.couchside.core.askAsPlayers
import com.buddyhug.couchside.core.guide.GuideProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream
import java.io.ByteArrayInputStream

/** Talks to one Xtream Codes server through `player_api.php`. */
class XtreamClient(val credentials: XtreamCredentials, private val http: HttpGetting) {
    /**
     * Checks the login and returns the account behind it. Throws
     * [XtreamException.LoginRejected] or [XtreamException.AccountNotActive]
     * when the login can't be used.
     */
    suspend fun account(): XtreamAccount {
        val root = parse(get(emptyList())) as? JsonObject ?: throw XtreamException.UnexpectedResponse
        val account = XtreamAccount.fromJson(root) ?: throw XtreamException.UnexpectedResponse
        if (!account.isAuthorized) throw XtreamException.LoginRejected()
        val status = account.status
        if (status != null && status.lowercase() != "active") throw XtreamException.AccountNotActive(status)
        return account
    }

    /**
     * Checks a new login before it's saved, as [account] does. When the
     * server turns Couchside away, it asks again as other players
     * ([askAsPlayers]), and says which one the server answered, for the
     * source to keep asking as.
     */
    suspend fun checkNewSource(): PlayerAnswer<XtreamAccount> =
        askAsPlayers(http) { XtreamClient(credentials, it).account() }

    /** The live TV categories, in the server's order. */
    suspend fun liveCategories(): List<XtreamCategory> =
        list(listOf("action" to "get_live_categories"), XtreamCategory::fromJson)

    /**
     * The live channels in one category, or all of them when [categoryId] is
     * null. All of them can run to tens of thousands, so prefer a category.
     */
    suspend fun liveStreams(categoryId: String? = null): List<XtreamLiveStream> {
        val query = mutableListOf("action" to "get_live_streams")
        if (categoryId != null) query += "category_id" to categoryId
        return list(query, XtreamLiveStream::fromJson)
    }

    /**
     * A channel's guide from `get_short_epg`: the program on now and the ones
     * after it, up to [limit], in start order. A channel with no guide gives
     * an empty list.
     */
    suspend fun shortEpg(streamId: Int, limit: Int = 4): List<GuideProgram> {
        val body = get(
            listOf("action" to "get_short_epg", "stream_id" to streamId.toString(), "limit" to limit.toString()),
        )
        val root = parse(body) ?: throw XtreamException.UnexpectedResponse
        return XtreamShortEpg.programs(root) ?: throw XtreamException.UnexpectedResponse
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T : Any> list(query: List<Pair<String, String>>, convert: (JsonObject) -> T?): List<T> {
        val body = get(query)
        val skip = bomLength(body)
        // Off the caller's thread: a whole server's channels can take a while.
        return withContext(Dispatchers.Default) {
            try {
                json.decodeFromStream(LossyListSerializer(convert), ByteArrayInputStream(body, skip, body.size - skip))
            } catch (e: SerializationException) {
                throw XtreamException.UnexpectedResponse
            } catch (e: IllegalArgumentException) {
                throw XtreamException.UnexpectedResponse
            }
        }
    }

    private suspend fun get(query: List<Pair<String, String>>): ByteArray {
        val response = http.get(credentials.apiUrl(query))
        return when (response.status) {
            in 200..299 -> response.body
            401, 403 -> throw XtreamException.LoginRejected(response.status)
            else -> throw XtreamException.HttpStatus(response.status)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        fun parse(body: ByteArray): JsonElement? = try {
            json.parseToJsonElement(String(body, bomLength(body), body.size - bomLength(body), Charsets.UTF_8))
        } catch (e: SerializationException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }

        /** 3 when the body starts with a UTF-8 byte-order mark, which JSON readers trip over. */
        fun bomLength(body: ByteArray): Int =
            if (body.size >= 3 && body[0] == 0xEF.toByte() && body[1] == 0xBB.toByte() && body[2] == 0xBF.toByte()) 3 else 0
    }
}
