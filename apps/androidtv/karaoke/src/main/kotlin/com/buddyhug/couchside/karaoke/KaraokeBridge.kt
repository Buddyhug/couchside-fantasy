package com.buddyhug.couchside.karaoke

import com.buddyhug.couchside.core.fantasy.BridgeFailover
import com.buddyhug.couchside.core.fantasy.BridgeHttp
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.fantasy.BridgeTrouble
import com.buddyhug.couchside.core.karaoke.KaraokeHandover
import com.buddyhug.couchside.core.karaoke.KaraokeBackdrop
import com.buddyhug.couchside.core.karaoke.KaraokeLyrics
import com.buddyhug.couchside.core.karaoke.KaraokeNotes
import com.buddyhug.couchside.core.karaoke.KaraokeRoom
import com.buddyhug.couchside.core.karaoke.KaraokeSongList
import com.buddyhug.couchside.core.karaoke.KaraokeVideo
import com.buddyhug.couchside.core.karaoke.KaraokeVideoList
import com.buddyhug.couchside.core.karaoke.KaraokeVocals
import com.buddyhug.couchside.core.karaoke.SpotifyLink
import com.buddyhug.couchside.core.karaoke.SpotifyPlaylist
import com.buddyhug.couchside.core.karaoke.SpotifyPlaylists
import com.buddyhug.couchside.core.karaoke.SpotifySong
import com.buddyhug.couchside.core.karaoke.SpotifySongs
import com.buddyhug.couchside.core.karaoke.SpotifyStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** What the room screen asks of the bridge's room (docs/bridge-api.md, Karaoke). */
enum class KaraokeAsk(val method: String, val path: String) {
    LOAD("GET", "karaoke/room"),
    NEXT("POST", "karaoke/room/next"),
    RESET("POST", "karaoke/room/reset"),
    REMOVE("DELETE", "karaoke/room/queue"),
    TO_FRONT("POST", "karaoke/room/queue"),
}

/**
 * The bridge's karaoke side, from this TV. The bridge's address and this TV's sign-in are Couchside's, asked
 * of it by [ask] each time the app comes on screen and again when the bridge turns the sign-in down, so
 * pairing Couchside again is enough. They're never saved here, shown or logged.
 */
class KaraokeBridge(private val http: OkHttpClient, private val ask: suspend () -> KaraokeHandover?) {
    @Volatile
    private var link: KaraokeHandover? = null

    /** Which of the bridge's addresses answered last: the home network's, or the fallback. */
    @Volatile
    private var active: HttpUrl? = null

    private val addresses: List<HttpUrl> get() = BridgeFailover.addresses(link?.address, link?.fallbackAddress)

    /** Uses the address and sign-in Couchside has now, or none when it's gone. */
    fun use(handover: KaraokeHandover?) {
        link = handover
        active = active?.takeIf { it in addresses } ?: addresses.firstOrNull()
    }

    /**
     * This TV's karaoke room after [ask]; [entryId] names the song for REMOVE and TO_FRONT.
     * Throws [BridgeHttpException] with words to show when the bridge can't be reached or the TV isn't paired.
     */
    suspend fun karaoke(ask: KaraokeAsk, entryId: String? = null): KaraokeRoom {
        val path = when (ask) {
            KaraokeAsk.REMOVE -> "${ask.path}/${entryId ?: error("which song")}"
            KaraokeAsk.TO_FRONT -> "${ask.path}/${entryId ?: error("which song")}/next"
            else -> ask.path
        }
        return call(path, ask.method) { KaraokeRoom.decode(it) ?: throw IllegalArgumentException("not a karaoke room") }
    }

    /** The songs folder on the bridge's PC, matching [query] (all of them when blank). */
    suspend fun karaokeSongs(query: String = ""): KaraokeSongList =
        call("karaoke/songs", query = "q" to query) { KaraokeSongList.decode(it) ?: throw IllegalArgumentException("not a song list") }

    /** Reads the songs folder again now, for files just added. */
    suspend fun karaokeRescan(): KaraokeSongList =
        call("karaoke/songs/rescan", "POST") { KaraokeSongList.decode(it) ?: throw IllegalArgumentException("not a song list") }

    /** Whether this TV is signed in to Spotify, for song names from playlists. */
    suspend fun spotifyStatus(): SpotifyStatus = call("karaoke/spotify") { SpotifyStatus.decode(it) ?: throw IllegalArgumentException("not a status") }

    /** A link that signs this TV in to Spotify from a phone, good for ten minutes. */
    suspend fun spotifyConnect(): String = call("karaoke/spotify/connect", "POST") { SpotifyLink.decode(it)?.url ?: throw IllegalArgumentException("not a link") }

    /** Forgets this TV's Spotify sign-in on the bridge. */
    suspend fun spotifyDisconnect(): SpotifyStatus = call("karaoke/spotify", "DELETE") { SpotifyStatus.decode(it) ?: throw IllegalArgumentException("not a status") }

    suspend fun spotifyPlaylists(): List<SpotifyPlaylist> =
        call("karaoke/spotify/playlists") { SpotifyPlaylists.decode(it)?.playlists ?: throw IllegalArgumentException("not playlists") }

    suspend fun spotifySongs(playlistId: String): List<SpotifySong> =
        call("karaoke/spotify/playlists/$playlistId") { SpotifySongs.decode(it)?.songs ?: throw IllegalArgumentException("not songs") }

    /** Karaoke videos on YouTube for [query]. The bridge's key allows 100 searches a day, so ask only when told to. */
    suspend fun karaokeVideos(query: String): List<KaraokeVideo> =
        call("karaoke/youtube", query = "q" to query) { KaraokeVideoList.decode(it)?.videos ?: throw IllegalArgumentException("not a video list") }

    /** Official music videos for [query]. Counts as a search, as [karaokeVideos] does. */
    suspend fun officialVideos(query: String): List<KaraokeVideo> =
        call("karaoke/youtube/official", query = "q" to query) { KaraokeVideoList.decode(it)?.videos ?: throw IllegalArgumentException("not a video list") }

    /** Timed words to show beside the music video [videoId]; none for a karaoke video, which has its own. */
    suspend fun karaokeVideoLyrics(videoId: String): KaraokeLyrics =
        call("karaoke/youtube/$videoId/lyrics") { KaraokeLyrics.decode(it) ?: throw IllegalArgumentException("not lyrics") }

    /** Puts the songs-folder song [songId] in the queue for [singerName], from the TV; a YouTube video with [source] `youtube`. */
    suspend fun karaokeAdd(singerName: String, songId: String, source: String = "library"): KaraokeRoom {
        val body = buildJsonObject {
            put("singerName", singerName)
            put("source", source)
            put("ref", songId)
        }.toString()
        return call("karaoke/room/queue", "POST", body) { KaraokeRoom.decode(it) ?: throw IllegalArgumentException("not a karaoke room") }
    }

    /** Gives the queued song [entryId], one a guest only typed, its real song; it keeps its singer and its place. */
    suspend fun karaokeSetSong(entryId: String, songId: String, source: String = "library"): KaraokeRoom {
        val body = buildJsonObject {
            put("source", source)
            put("ref", songId)
        }.toString()
        return call("karaoke/room/queue/$entryId/song", "POST", body) { KaraokeRoom.decode(it) ?: throw IllegalArgumentException("not a karaoke room") }
    }

    /** The words of [songId]: its own .lrc, or LRCLIB's. [durationMs] helps LRCLIB pick the right version. */
    suspend fun karaokeLyrics(songId: String, durationMs: Long?): KaraokeLyrics =
        call("karaoke/songs/$songId/lyrics", query = durationMs?.takeIf { it > 0 }?.let { "durationMs" to it.toString() }) {
            KaraokeLyrics.decode(it) ?: throw IllegalArgumentException("not lyrics")
        }

    /** The notes to sing for [songId], from the UltraStar file beside it. `found` is false when it has none. */
    suspend fun karaokeNotes(songId: String): KaraokeNotes =
        call("karaoke/songs/$songId/notes") { KaraokeNotes.decode(it) ?: throw IllegalArgumentException("not notes") }

    /** Whether [songId]'s singer is split from its music yet. */
    suspend fun karaokeVocals(songId: String): KaraokeVocals =
        call("karaoke/songs/$songId/vocals") { KaraokeVocals.decode(it) ?: throw IllegalArgumentException("not a split") }

    /** Splits every song in the folder that isn't yet, on the PC. Throws with words to show when Demucs isn't set up. */
    suspend fun karaokeSplitAll() = call("karaoke/songs/split", "POST") { }

    /** Where the player streams [songId] from ([split]: its music and singer apart), and the header it needs. Null while the TV isn't paired. */
    fun karaokeMedia(songId: String, split: Boolean = false): Pair<String, Map<String, String>>? =
        karaokeStream("karaoke/songs/$songId/${if (split) "split" else "media"}")

    /** What plays behind [songId]'s words. */
    suspend fun karaokeBackdrop(songId: String): KaraokeBackdrop =
        call("karaoke/songs/$songId/backdrop") { KaraokeBackdrop.decode(it) ?: throw IllegalArgumentException("not a backdrop") }

    /** [songId]'s own video, as [karaokeMedia]. */
    fun karaokeBackdropMedia(songId: String) = karaokeStream("karaoke/songs/$songId/backdrop/media")

    /** The video [id] of the Backgrounds folder, as [karaokeMedia]. */
    fun karaokeBackgroundMedia(id: String) = karaokeStream("karaoke/backgrounds/$id/media")

    private fun karaokeStream(path: String): Pair<String, Map<String, String>>? {
        val base = active ?: return null
        val token = link?.deviceToken ?: return null
        return BridgeHttp.endpoint(base, path).toString() to mapOf("Authorization" to "Bearer $token")
    }

    /** Asks the bridge, at its other address too when the first doesn't answer. */
    private suspend fun <T> call(
        path: String,
        method: String = "GET",
        body: String? = null,
        query: Pair<String, String>? = null,
        read: (String) -> T,
    ): T {
        val token = link?.deviceToken
        val first = active
        if (first == null || token == null) throw BridgeHttpException(401, null, UNPAIRED)
        suspend fun attempt(bridge: HttpUrl, token: String): Result<T> {
            val url = BridgeHttp.endpoint(bridge, path).let { endpoint ->
                if (query == null) endpoint else endpoint.newBuilder().addQueryParameter(query.first, query.second).build()
            }
            val request = Request.Builder().url(url).header("Authorization", "Bearer $token").apply {
                when (method) {
                    // With no body, send no content type too: the bridge refuses an empty JSON body.
                    "POST" -> post(body?.toRequestBody(JSON) ?: ByteArray(0).toRequestBody(null))
                    "DELETE" -> delete()
                    else -> get()
                }
            }.build()
            return withContext(Dispatchers.IO) {
                try {
                    http.newCall(request).execute().use { response ->
                        val text = response.body.string()
                        if (response.isSuccessful) Result.success(read(text)) else Result.failure(BridgeHttp.failure(response.code, text))
                    }
                } catch (e: IOException) {
                    Result.failure(BridgeHttpException(0, null, BridgeTrouble.reason(e, null)))
                } catch (e: IllegalArgumentException) {
                    // Not the JSON a bridge answers with.
                    Result.failure(BridgeHttpException(0, null, "That address answers, but not like a Couchside bridge."))
                }
            }
        }
        var result = attempt(first, token)
        val other = addresses.firstOrNull { it != first }
        if (other != null && result.status == 0) {
            val second = attempt(other, token)
            if (second.status != 0) {
                active = other
                result = second
            }
        }
        if (result.status == 401) {
            // Couchside may have paired again since.
            val newer = ask()
            val again = newer?.deviceToken
            if (again != null && again != token) {
                use(newer)
                active?.let { result = attempt(it, again) }
            }
        }
        return result.getOrThrow()
    }

    /** The HTTP status it failed with (0: no answer), or null when it worked. */
    private val Result<*>.status: Int? get() = (exceptionOrNull() as? BridgeHttpException)?.status

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()

        const val UNPAIRED = "Couchside isn't paired with your bridge yet. Open Couchside and pair it in Settings, then come back."
    }
}
