package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.PlayerAnswer
import com.buddyhug.couchside.core.RowFormat
import com.buddyhug.couchside.core.askAsPlayers
import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.core.guide.GuideProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream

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
        list("get_live_categories", XtreamCategory.ROWS)

    /** The VOD movie categories, in the server's order. */
    suspend fun vodCategories(): List<XtreamCategory> =
        list("get_vod_categories", XtreamCategory.ROWS)

    /** VOD movies in [categoryId], or all of them when null. */
    suspend fun vodStreams(categoryId: String? = null): List<XtreamVodStream> =
        inCategory("get_vod_streams", categoryId, XtreamVodStream.ROWS)

    /** Movie details (plot, backdrop, cast, duration) from `get_vod_info`. */
    suspend fun vodInfo(vodId: Int): XtreamVodInfo {
        val root = parse(get(listOf("action" to "get_vod_info", "vod_id" to vodId.toString()))) as? JsonObject
            ?: return XtreamVodInfo()
        return XtreamVodInfo.fromJson(root)
    }

    /** The TV series categories, in the server's order. */
    suspend fun seriesCategories(): List<XtreamCategory> =
        list("get_series_categories", XtreamCategory.ROWS)

    /**
     * TV series in [categoryId], or all of them when null. All of them come without their plots and
     * directors ([XtreamSeries.WHOLE_ROWS]): [seriesInfo] has a show's.
     */
    suspend fun series(categoryId: String? = null): List<XtreamSeries> =
        inCategory("get_series", categoryId, if (categoryId == null) XtreamSeries.WHOLE_ROWS else XtreamSeries.ROWS)

    /** Series seasons and episodes from `get_series_info`. */
    suspend fun seriesInfo(seriesId: Int): XtreamSeriesInfo {
        val root = parse(get(listOf("action" to "get_series_info", "series_id" to seriesId.toString()))) as? JsonObject
            ?: return XtreamSeriesInfo()
        return XtreamSeriesInfo.fromJson(root)
    }

    /** The live channels in one category, or all of them when [categoryId] is null. Prefer a category when one will do. */
    suspend fun liveStreams(categoryId: String? = null): List<XtreamLiveStream> =
        inCategory("get_live_streams", categoryId, XtreamLiveStream.ROWS)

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

    /** Every show a channel's guide has, past ones too, from `get_simple_data_table`. */
    suspend fun dayEpg(streamId: Int): List<CatchupShow> {
        val body = get(listOf("action" to "get_simple_data_table", "stream_id" to streamId.toString()))
        val root = parse(body) ?: throw XtreamException.UnexpectedResponse
        return XtreamShortEpg.shows(root) ?: throw XtreamException.UnexpectedResponse
    }

    /** The server's whole XMLTV guide, saved to a file the caller deletes. It can run to tens of megabytes. */
    suspend fun downloadGuide(): File {
        val download = http.downloadGuide(credentials.guideUrl())
        try {
            checkStatus(download.status)
        } catch (e: XtreamException) {
            download.file.delete()
            throw e
        }
        return download.file
    }

    /**
     * What a category has, or the whole server for a null [categoryId]. All of it can run to tens of
     * thousands of rows and tens of megabytes, more than [HttpGetting.get] holds in memory, so that's
     * saved to a file and read a row at a time.
     */
    private suspend fun <T : Any> inCategory(action: String, categoryId: String?, rows: RowFormat<T>): List<T> {
        if (categoryId != null) return list(action, rows, "category_id" to categoryId)
        val download = http.download(credentials.apiUrl(listOf("action" to action)))
        try {
            checkStatus(download.status)
            return withContext(Dispatchers.IO) { download.file.inputStream().use { read(it, rows) } }
        } finally {
            download.file.delete()
        }
    }

    private suspend fun <T : Any> list(action: String, rows: RowFormat<T>, vararg query: Pair<String, String>): List<T> {
        val body = get(listOf("action" to action, *query))
        // Off the caller's thread: a big category can take a while.
        return withContext(Dispatchers.Default) { read(ByteArrayInputStream(body), rows) }
    }

    private suspend fun <T : Any> read(input: InputStream, rows: RowFormat<T>): List<T> {
        val context = currentCoroutineContext()
        return try {
            rows.read(input) { context.ensureActive() }
        } catch (e: SerializationException) {
            throw XtreamException.UnexpectedResponse
        }
    }

    private suspend fun get(query: List<Pair<String, String>>): ByteArray {
        val response = http.get(credentials.apiUrl(query))
        checkStatus(response.status)
        return response.body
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

        /** Turns an HTTP status other than 2xx into the error it means. */
        fun checkStatus(status: Int) {
            when (status) {
                in 200..299 -> return
                401, 403 -> throw XtreamException.LoginRejected(status)
                else -> throw XtreamException.HttpStatus(status)
            }
        }
    }
}
