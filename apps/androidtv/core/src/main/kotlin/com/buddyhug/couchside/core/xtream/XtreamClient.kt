package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.LossyListSerializer
import com.buddyhug.couchside.core.PlayerAnswer
import com.buddyhug.couchside.core.askAsPlayers
import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.core.guide.GuideProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.decodeToSequence
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File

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

    /** The VOD movie categories, in the server's order. */
    suspend fun vodCategories(): List<XtreamCategory> =
        list(listOf("action" to "get_vod_categories"), XtreamCategory::fromJson)

    /** VOD movies in [categoryId], or all of them when null. */
    suspend fun vodStreams(categoryId: String? = null): List<XtreamVodStream> {
        if (categoryId != null) {
            return list(listOf("action" to "get_vod_streams", "category_id" to categoryId), XtreamVodStream::fromJson)
        }
        val download = http.download(credentials.apiUrl(listOf("action" to "get_vod_streams")))
        try {
            checkStatus(download.status)
            return readList(download.file, XtreamVodStream::fromJson)
        } finally {
            download.file.delete()
        }
    }

    /** Movie details (plot, backdrop, cast, duration) from `get_vod_info`. */
    suspend fun vodInfo(vodId: Int): XtreamVodInfo {
        val root = parse(get(listOf("action" to "get_vod_info", "vod_id" to vodId.toString()))) as? JsonObject
            ?: return XtreamVodInfo()
        return XtreamVodInfo.fromJson(root)
    }

    /** The TV series categories, in the server's order. */
    suspend fun seriesCategories(): List<XtreamCategory> =
        list(listOf("action" to "get_series_categories"), XtreamCategory::fromJson)

    /** TV series in [categoryId], or all of them when null. */
    suspend fun series(categoryId: String? = null): List<XtreamSeries> {
        if (categoryId != null) {
            return list(listOf("action" to "get_series", "category_id" to categoryId), XtreamSeries::fromJson)
        }
        val download = http.download(credentials.apiUrl(listOf("action" to "get_series")))
        try {
            checkStatus(download.status)
            return readList(download.file, XtreamSeries::fromJson)
        } finally {
            download.file.delete()
        }
    }

    /** Series seasons and episodes from `get_series_info`. */
    suspend fun seriesInfo(seriesId: Int): XtreamSeriesInfo {
        val root = parse(get(listOf("action" to "get_series_info", "series_id" to seriesId.toString()))) as? JsonObject
            ?: return XtreamSeriesInfo()
        return XtreamSeriesInfo.fromJson(root)
    }

    /**
     * The live channels in one category, or all of them when [categoryId] is
     * null. All of them can run to tens of thousands of channels and tens of
     * megabytes, more than [HttpGetting.get] holds in memory, so they're
     * saved to a file and read a channel at a time. Prefer a category when
     * one will do.
     */
    suspend fun liveStreams(categoryId: String? = null): List<XtreamLiveStream> {
        if (categoryId != null) {
            return list(listOf("action" to "get_live_streams", "category_id" to categoryId), XtreamLiveStream::fromJson)
        }
        val download = http.download(credentials.apiUrl(listOf("action" to "get_live_streams")))
        try {
            checkStatus(download.status)
            return readList(download.file, XtreamLiveStream::fromJson)
        } finally {
            download.file.delete()
        }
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

    /** Every show a channel's guide has, past ones too, from `get_simple_data_table`. */
    suspend fun dayEpg(streamId: Int): List<CatchupShow> {
        val body = get(listOf("action" to "get_simple_data_table", "stream_id" to streamId.toString()))
        val root = parse(body) ?: throw XtreamException.UnexpectedResponse
        return XtreamShortEpg.shows(root) ?: throw XtreamException.UnexpectedResponse
    }

    /** The server's whole XMLTV guide, saved to a file the caller deletes. It can run to tens of megabytes. */
    suspend fun downloadGuide(): File {
        val download = http.download(credentials.guideUrl())
        try {
            checkStatus(download.status)
        } catch (e: XtreamException) {
            download.file.delete()
            throw e
        }
        return download.file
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

    /**
     * A list saved to a file, read an element at a time so a long one never
     * sits in memory whole. Elements [convert] turns down are skipped, as
     * [list] does.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T : Any> readList(file: File, convert: (JsonObject) -> T?): List<T> = withContext(Dispatchers.IO) {
        BufferedInputStream(file.inputStream()).use { input ->
            skipBom(input)
            try {
                val kept = ArrayList<T>()
                for (element in json.decodeToSequence(input, JsonElement.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                    ensureActive()
                    (element as? JsonObject)?.let(convert)?.let(kept::add)
                }
                kept
            } catch (e: SerializationException) {
                throw XtreamException.UnexpectedResponse
            } catch (e: IllegalArgumentException) {
                throw XtreamException.UnexpectedResponse
            }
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

        /** Reads past a UTF-8 byte-order mark at the start of [input], if there is one. */
        fun skipBom(input: BufferedInputStream) {
            input.mark(3)
            // Byte by byte: Android 11 has no readNBytes.
            val start = ByteArray(3) { input.read().toByte() }
            if (bomLength(start) == 0) input.reset()
        }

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
