package com.buddyhug.couchside.fantasy

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.profile.TeamList
import com.buddyhug.couchside.core.sports.Sports
import com.buddyhug.couchside.core.sports.TeamFeed
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsLeagueChoices
import com.buddyhug.couchside.core.sports.SportsDrives
import com.buddyhug.couchside.core.sports.SportsStandings
import com.buddyhug.couchside.core.sports.TeamGames
import com.buddyhug.couchside.core.vod.AskedTitles
import com.buddyhug.couchside.core.vod.MovieCollections
import com.buddyhug.couchside.core.vod.SpanishTitles
import com.buddyhug.couchside.core.vod.VodThemes
import com.buddyhug.couchside.core.vod.VodExtras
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
import com.buddyhug.couchside.core.sports.SportsState
import com.buddyhug.couchside.core.sports.SportsStore
import com.buddyhug.couchside.core.fantasy.GameReminders
import com.buddyhug.couchside.core.fantasy.TeamSpoilers
import com.buddyhug.couchside.core.fantasy.BridgeFailover
import com.buddyhug.couchside.core.fantasy.BridgeHttp
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.BridgeTrouble
import com.buddyhug.couchside.core.fantasy.CommissionerFeed
import com.buddyhug.couchside.core.fantasy.EspnLeague
import com.buddyhug.couchside.core.fantasy.EspnLeagueHttp
import com.buddyhug.couchside.core.fantasy.EspnLeagueTeams
import com.buddyhug.couchside.core.fantasy.EspnLeagues
import com.buddyhug.couchside.core.fantasy.CommissionerPoll
import com.buddyhug.couchside.core.fantasy.CommissionerPollsFeed
import com.buddyhug.couchside.core.fantasy.CommissionerPost
import com.buddyhug.couchside.core.fantasy.SideBet
import com.buddyhug.couchside.core.fantasy.SideBetsFeed
import com.buddyhug.couchside.core.fantasy.LeagueMoney
import com.buddyhug.couchside.core.fantasy.LeagueStandings
import com.buddyhug.couchside.core.fantasy.MoneyRule
import com.buddyhug.couchside.core.fantasy.FantasyStore
import com.buddyhug.couchside.core.fantasy.IslandColumn
import com.buddyhug.couchside.core.fantasy.IslandSpot
import com.buddyhug.couchside.core.fantasy.LeagueInfo
import com.buddyhug.couchside.core.fantasy.OverlayLayout
import com.buddyhug.couchside.core.fantasy.PairRequest
import com.buddyhug.couchside.core.fantasy.PairStart
import com.buddyhug.couchside.core.fantasy.ServerMessage
import com.buddyhug.couchside.core.fantasy.SleeperAccount
import com.buddyhug.couchside.core.fantasy.StarterOutWatch
import com.buddyhug.couchside.core.fantasy.StreamGuardianMode
import com.buddyhug.couchside.core.fantasy.TeamSwitcher
import com.buddyhug.couchside.core.fantasy.ToastSpot
import com.buddyhug.couchside.core.fantasy.BridgeSettings
import com.buddyhug.couchside.data.BridgeStore
import com.buddyhug.couchside.model.AskAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** How a wait for the phone's sign-in is going (docs/bridge-api.md, Pairing). */
sealed interface PairingEvent {
    data object Paired : PairingEvent

    /** The phone's sign-in didn't finish. The code still works. */
    data class Failed(val message: String) : PairingEvent

    /** The phone signed in, and a TV that's paired already has to say yes. The code still stands. */
    data object Waiting : PairingEvent

    /** The code ran out, or was used: get a new one. */
    data class Expired(val message: String) : PairingEvent

    /** The connection to the bridge dropped; trying again. */
    data class Lost(val reason: String) : PairingEvent
}

/**
 * The fantasy bridge, from this TV: its address and sign-in, the WebSocket
 * that brings the matchup ([store]), pairing, and how the overlay looks.
 *
 * The socket is open only while Couchside is on screen ([start] and [stop]),
 * since the bridge polls Yahoo only while a device is connected. It reconnects
 * by itself, waiting longer each time up to 30 seconds, and stops when the
 * bridge no longer knows this TV. Everything but the HTTP calls runs on the
 * main thread. The device token is never shown or logged.
 */
class FantasyModel(
    private val bridgeStore: BridgeStore,
    /** What [bridgeStore] had when Couchside opened. */
    saved: BridgeSettings,
    private val http: OkHttpClient,
    private val appVersion: String,
    private val scope: CoroutineScope,
) {
    val store = FantasyStore()

    /** Which starters listed out were already told, in the player or outside it. In memory only. */
    val starterOut = StarterOutWatch()

    /** The Sports tab's leagues, from the bridge's `sports` messages. */
    val sports = SportsStore()

    private val _remoteCommands = MutableSharedFlow<ServerMessage.RemoteCommand>(extraBufferCapacity = 16)
    val remoteCommands: SharedFlow<ServerMessage.RemoteCommand> = _remoteCommands.asSharedFlow()

    private val _pairRequests = MutableStateFlow<List<PairRequest>>(emptyList())

    /** The devices waiting for this TV's yes before they pair with the bridge. */
    val pairRequests: StateFlow<List<PairRequest>> = _pairRequests.asStateFlow()

    /** This TV's answer about a waiting device. It's off the list either way, also when the bridge couldn't be told. */
    suspend fun answerPairRequest(id: String, allow: Boolean) {
        _pairRequests.value = _pairRequests.value.filterNot { it.id == id }
        call("pair/requests/$id", method = "POST", body = BridgeProtocol.pairAnswer(allow)) { }
    }

    var settings by mutableStateOf(saved)
        private set

    init {
        store.setHiddenTeams(settings.hiddenTeams)
    }

    var commissionerPosts by mutableStateOf<List<CommissionerPost>>(emptyList())
        private set

    var commissionerPolls by mutableStateOf<List<CommissionerPoll>>(emptyList())
        private set

    var sideBets by mutableStateOf<List<SideBet>>(emptyList())
        private set

    var leagueStandings by mutableStateOf<LeagueStandings?>(null)

    /** League money (survivor pool, pots, payouts), worked out by the bridge from Yahoo each time. In memory only: Yahoo's numbers in it are never saved. */
    var leagueMoney by mutableStateOf<LeagueMoney?>(null)
    var moneyLoading by mutableStateOf(false)

    /** Why there's no league money, in words, when a read fails. */
    var moneyNote by mutableStateOf<String?>(null)
        private set

    /** For sockets: no read timeout, since the bridge can be quiet for minutes, but pings to notice a dead line. */
    private val sockets = http.newBuilder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        // Short, so a home address that can't be reached from away gives way to the fallback quickly.
        .connectTimeout(8, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    /** Writes the settings in order, off the main thread. */
    private val saving = Dispatchers.IO.limitedParallelism(1)

    private var visible = false
    private var floatingOverlayActive = false
    private var socket: WebSocket? = null

    private val shouldStayConnected: Boolean get() = visible || floatingOverlayActive

    /** Bumped for each socket, so a closed one's late callbacks are ignored. */
    private var generation = 0
    private var retry: Job? = null
    private var failures = 0

    private val failover = BridgeFailover()
    private var probe: Job? = null

    /** The bridge's addresses: the main one, then the fallback when there is one. */
    private val addresses: List<HttpUrl> get() = BridgeFailover.addresses(settings.address, settings.fallbackAddress)

    /** True while the TV is using the fallback address because the main one can't be reached. */
    var onFallback by mutableStateOf(false)
        private set

    /** The address in use now: the main one, or the fallback while the main one can't be reached. */
    val bridge: HttpUrl? get() = failover.active(addresses)

    val paired: Boolean get() = bridge != null && settings.deviceToken != null

    private fun syncFallbackFlag() {
        onFallback = failover.onFallback && addresses.size > 1
    }

    /** Couchside is on screen: connect, if paired. */
    fun start() {
        visible = true
        connect()
        scope.launch { refreshCommissionerPosts() }
    }

    /** Fetches latest Commissioner's Room updates from the bridge. */
    suspend fun refreshCommissionerPosts(leagueId: String? = store.state.value.following?.leagueId) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/commissioner/posts")
            .apply { if (!leagueId.isNullOrBlank()) addQueryParameter("leagueId", leagueId) }
            .build()
        val fetched = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).apply {
                    settings.deviceToken?.let { header("Authorization", "Bearer $it") }
                }.build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    CommissionerFeed.fromJson(res.body.string()).posts
                }
            } catch (_: Exception) {
                null
            }
        }
        if (fetched != null) commissionerPosts = fetched
        refreshCommissionerPolls(leagueId)
        refreshSideBets(leagueId)
    }

    /** Fetches friendly league side bets from the bridge. */
    suspend fun refreshSideBets(leagueId: String? = store.state.value.following?.leagueId) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/commissioner/bets")
            .apply { if (!leagueId.isNullOrBlank()) addQueryParameter("leagueId", leagueId) }
            .build()
        val fetched = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).apply {
                    settings.deviceToken?.let { header("Authorization", "Bearer $it") }
                }.build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    SideBetsFeed.fromJson(res.body.string()).bets
                }
            } catch (_: Exception) {
                null
            }
        }
        if (fetched != null) sideBets = fetched
    }

    /** Accepts an open side bet using this TV's team name. */
    suspend fun acceptSideBet(betId: String) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/commissioner/bets")
            .addPathSegment(betId)
            .build()
        val opponent = store.state.value.matchup?.me?.teamName?.ifBlank { "Shield TV" } ?: "Shield TV"
        val body = buildJsonObject {
            put("status", "accepted")
            put("opponent", opponent)
        }.toString()
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .patch(body.toRequestBody(JSON))
                    .apply { settings.deviceToken?.let { header("Authorization", "Bearer $it") } }
                    .build()
                http.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }
        refreshSideBets()
    }

    /** Settles an active side bet with the winning manager's name. */
    suspend fun settleSideBet(betId: String, winner: String) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/commissioner/bets")
            .addPathSegment(betId)
            .build()
        val body = buildJsonObject {
            put("status", "settled")
            put("winner", winner)
        }.toString()
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .patch(body.toRequestBody(JSON))
                    .apply { settings.deviceToken?.let { header("Authorization", "Bearer $it") } }
                    .build()
                http.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }
        refreshSideBets()
    }

    /** Fetches active Commissioner's Room polls from the bridge. */
    suspend fun refreshCommissionerPolls(leagueId: String? = store.state.value.following?.leagueId) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/commissioner/polls")
            .apply { if (!leagueId.isNullOrBlank()) addQueryParameter("leagueId", leagueId) }
            .build()
        val fetched = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).apply {
                    settings.deviceToken?.let { header("Authorization", "Bearer $it") }
                }.build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    CommissionerPollsFeed.fromJson(res.body.string()).polls
                }
            } catch (_: Exception) {
                null
            }
        }
        if (fetched != null) commissionerPolls = fetched
    }

    /** Casts or updates this TV's vote on a Commissioner's Room poll. */
    suspend fun voteCommissionerPoll(pollId: String, optionIdx: Int) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/commissioner/polls")
            .addPathSegment(pollId)
            .addPathSegment("vote")
            .build()
        val voterId = store.state.value.following?.teamId ?: "shield-tv"
        val body = buildJsonObject {
            put("voterId", voterId)
            put("optionIdx", optionIdx)
        }.toString()
        withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .post(body.toRequestBody(JSON))
                    .apply { settings.deviceToken?.let { header("Authorization", "Bearer $it") } }
                    .build()
                http.newCall(req).execute().close()
            } catch (_: Exception) {
            }
        }
        refreshCommissionerPolls()
    }

    /** Pings each address's `/health` endpoint and returns a human-readable status + latency. */
    suspend fun testBridgeHealth(): String {
        val all = addresses
        if (all.isEmpty()) return "No bridge address set."
        val lines = all.mapIndexed { i, base ->
            val label = if (i == 0) "Main" else "Fallback"
            "$label (${BridgeHttp.display(base)}): ${pingHealth(base)}"
        }
        return if (all.size == 1) pingHealth(all[0]) else lines.joinToString(" · ") + if (onFallback) " · Using fallback" else ""
    }

    private suspend fun pingHealth(base: HttpUrl): String {
        val url = base.newBuilder().addPathSegment("health").build()
        return withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            try {
                val req = Request.Builder().url(url).build()
                probeClient.newCall(req).execute().use { res ->
                    val ms = System.currentTimeMillis() - started
                    if (res.isSuccessful) {
                        "Connected · ${ms}ms · HTTP ${res.code} OK"
                    } else {
                        "Bridge replied HTTP ${res.code} (${ms}ms)"
                    }
                }
            } catch (e: Exception) {
                "Unreachable: ${e.message ?: e::class.simpleName}"
            }
        }
    }

    /** Short timeouts, for asking whether an address answers. */
    private val probeClient: OkHttpClient = http.newBuilder()
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    /** Master Sunday Game Day switch: enables or disables Spoiler Shield + Red-Zone Auto-Follow together. */
    fun setGameDayMode(enabled: Boolean) {
        setSpoilerShield(enabled)
        setAutoFollow(enabled)
    }

    /**
     * Reads the Sports tab's scores with `GET /sports`, for a TV that has a bridge address but
     * isn't paired, so it has no socket to send them. The bridge answers it without channels.
     * False when there's no bridge or it didn't answer.
     */
    suspend fun refreshSportsWithoutPairing(): Boolean {
        val base = bridge ?: return false
        val leagues = withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports").newBuilder()
                    .apply { settings.sportsLeagues?.let { addQueryParameter("leagues", it.joinToString(",")) } }
                    .build()
                val req = Request.Builder().url(url).build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    Sports.decodeLeagues(res.body.string())
                }
            } catch (_: Exception) {
                null
            }
        } ?: return false
        leagues.forEach(sports::apply)
        return true
    }

    /** Another day's games (YYYY-MM-DD) from the bridge, with channels when this TV is paired. Null when it gave none. */
    suspend fun sportsDay(date: String): SportsState? {
        val base = bridge ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports/day").newBuilder()
                    .addQueryParameter("date", date)
                    .apply { settings.sportsLeagues?.let { addQueryParameter("leagues", it.joinToString(",")) } }
                    .build()
                val req = Request.Builder().url(url).apply {
                    settings.deviceToken?.let { header("Authorization", "Bearer $it") }
                }.build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    Sports.decodeLeagues(res.body.string()).fold(SportsState(), Sports::reduce)
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * A movie's or show's TMDB score, age rating and trailer, through the bridge (it keeps the TMDB token).
     * Null with no paired bridge, no TMDB token on it, no match, or any failure: the page then shows none of it.
     */
    suspend fun vodExtras(tv: Boolean, title: String, year: String?): VodExtras? {
        val base = bridge ?: return null
        val token = settings.deviceToken ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "vod/extras").newBuilder()
                    .addQueryParameter("kind", if (tv) "tv" else "movie")
                    .addQueryParameter("title", title)
                    .apply { year?.let { addQueryParameter("year", it) } }
                    .build()
                http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use { res ->
                    if (res.isSuccessful) VodExtras.decode(res.body.string()) else null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** What the karaoke page asks of the bridge's room (docs/bridge-api.md, Karaoke). */
    enum class KaraokeAsk(val method: String, val path: String) {
        LOAD("GET", "karaoke/room"),
        NEXT("POST", "karaoke/room/next"),
        RESET("POST", "karaoke/room/reset"),
        REMOVE("DELETE", "karaoke/room/queue"),
        TO_FRONT("POST", "karaoke/room/queue"),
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
        val base = bridge ?: return null
        val token = settings.deviceToken ?: return null
        return BridgeHttp.endpoint(base, path).toString() to mapOf("Authorization" to "Bearer $token")
    }

    /** A team's games on now and next from the bridge, with channels when this TV is paired. [TeamGamesAnswer.problem] says why there are none. */
    suspend fun teamGames(team: String, kind: String, id: String? = null): TeamGamesAnswer {
        val base = bridge ?: return TeamGamesAnswer(null, "No bridge is set up on this TV. Add it in Settings.")
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports/team").newBuilder().addQueryParameter("team", team).addQueryParameter("kind", kind)
                    .apply { id?.let { addQueryParameter("id", it) } }.build()
                val req = Request.Builder().url(url).apply { settings.deviceToken?.let { header("Authorization", "Bearer $it") } }.build()
                http.newCall(req).execute().use { res ->
                    when {
                        res.isSuccessful -> TeamGamesAnswer(TeamGames.decode(res.body.string()), null)
                        res.code == 404 -> TeamGamesAnswer(null, "The bridge doesn't have team schedules yet. Update and restart it on your PC.")
                        res.code == 502 -> TeamGamesAnswer(null, "The bridge couldn't get this schedule from ESPN. Try again in a minute.")
                        else -> TeamGamesAnswer(null, "The bridge answered with an error (${res.code}).")
                    }
                }
            } catch (_: Exception) {
                TeamGamesAnswer(null, "Can't reach the bridge. Is it running on your PC?")
            }
        }
    }

    /** Headlines and clips about "colombia" or "rios". Null when the bridge can't say, or takes too long: the page waits for it. */
    suspend fun teamFeed(about: String): TeamFeed? {
        val base = bridge ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports/feed").newBuilder().addQueryParameter("about", about).build()
                val quick = http.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
                quick.newCall(Request.Builder().url(url).build()).execute().use { res -> if (res.isSuccessful) TeamFeed.decode(res.body.string()) else null }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The leagues to pick banner teams from, or [league]'s teams. Null when the bridge can't say. */
    suspend fun teamList(league: String?): TeamList? {
        val base = bridge ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports/teams").newBuilder().apply { league?.let { addQueryParameter("league", it) } }.build()
                http.newCall(Request.Builder().url(url).build()).execute().use { res -> if (res.isSuccessful) TeamList.decode(res.body.string()) else null }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** TMDB's popular Spanish-language movies or shows, through the bridge. Null with no paired bridge, no TMDB token on it, or any failure. */
    suspend fun spanishTitles(tv: Boolean, reality: Boolean = false): SpanishTitles? {
        val base = bridge ?: return null
        val token = settings.deviceToken ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "vod/spanish").newBuilder().addQueryParameter("kind", if (tv) "tv" else "movie")
                    .apply { if (reality) addQueryParameter("genre", "reality") }.build()
                http.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use { res ->
                    if (res.isSuccessful) SpanishTitles.decode(res.body.string()) else null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** TMDB's movie series, through the bridge. Null with no paired bridge, no TMDB token on it, an older bridge, or any failure. */
    suspend fun movieCollections(): MovieCollections? {
        val base = bridge ?: return null
        val token = settings.deviceToken ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(BridgeHttp.endpoint(base, "vod/collections")).header("Authorization", "Bearer $token").build()
                http.newCall(req).execute().use { res -> if (res.isSuccessful) MovieCollections.decode(res.body.string()) else null }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** For an AI's answer, which takes longer than the bridge's own: up to a minute and a half, with its second try. */
    private val askClient: OkHttpClient by lazy {
        http.newBuilder().readTimeout(95, TimeUnit.SECONDS).callTimeout(100, TimeUnit.SECONDS).build()
    }

    /**
     * The themed collections for Search, through the bridge, by their Spanish titles for [spanish]. The bridge can
     * take a while over the first read after it starts. Null with no paired bridge, no TMDB token on it, or any failure.
     */
    suspend fun vodThemes(spanish: Boolean): VodThemes? {
        val base = bridge ?: return null
        val token = settings.deviceToken ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "vod/themes").newBuilder().addQueryParameter("language", if (spanish) "es" else "en").build()
                askClient.newCall(Request.Builder().url(url).header("Authorization", "Bearer $token").build()).execute().use { res ->
                    if (res.isSuccessful) VodThemes.decode(res.body.string()) else null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** The movies and shows an AI suggests for [text], a request in plain words, through the bridge. [AskAnswer.problem] says why there are none. */
    suspend fun askTitles(text: String): AskAnswer {
        val base = bridge ?: return AskAnswer(null, "AI search needs the bridge. Set it up in Settings.")
        val token = settings.deviceToken ?: return AskAnswer(null, "Pair this TV with the bridge to use AI search.")
        val body = buildJsonObject { put("text", text.take(300)) }.toString()
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(BridgeHttp.endpoint(base, "vod/ask")).header("Authorization", "Bearer $token").post(body.toRequestBody(JSON)).build()
                askClient.newCall(req).execute().use { res ->
                    val answer = res.body.string()
                    when {
                        res.isSuccessful -> AskedTitles.decode(answer)?.let { AskAnswer(it, null) } ?: AskAnswer(null, "The bridge sent an answer this app can't read.")
                        res.code == 404 && "no_ai_key" in answer -> AskAnswer(null, "AI search needs a Claude API key: add ANTHROPIC_API_KEY to the bridge's .env and restart it.")
                        res.code == 404 -> AskAnswer(null, "The bridge doesn't have AI search yet. Update and restart it on your PC.")
                        res.code == 401 -> AskAnswer(null, "Pair this TV with the bridge again to use AI search.")
                        else -> AskAnswer(null, BridgeHttp.failure(res.code, answer).message ?: "The bridge answered with an error (${res.code}).")
                    }
                }
            } catch (_: Exception) {
                AskAnswer(null, "Can't reach the bridge. Is it running on your PC?")
            }
        }
    }

    /** A Sports tab league's standings from the bridge, paired or not. Null when it gave none (an older bridge doesn't have them). */
    suspend fun sportsStandings(league: String): SportsStandings? {
        val base = bridge ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports/standings").newBuilder().addQueryParameter("league", league).build()
                http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                    if (res.isSuccessful) SportsStandings.decode(res.body.string()) else null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** A football game's drives from the bridge, paired or not. Null when it gave none (before kickoff, an older bridge, a replay). */
    suspend fun sportsDrives(league: String, game: String): SportsDrives? {
        val base = bridge ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val url = BridgeHttp.endpoint(base, "sports/drives").newBuilder().addQueryParameter("league", league).addQueryParameter("game", game).build()
                http.newCall(Request.Builder().url(url).build()).execute().use { res ->
                    if (res.isSuccessful) SportsDrives.decode(res.body.string()) else null
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Fetches league standings & weekly matchups from the bridge. */
    suspend fun refreshStandings(leagueId: String? = store.state.value.following?.leagueId) {
        val base = bridge ?: return
        val url = base.newBuilder()
            .addPathSegments("api/league/standings")
            .apply { if (!leagueId.isNullOrBlank()) addQueryParameter("leagueId", leagueId) }
            .build()
        val fetched = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).apply {
                    settings.deviceToken?.let { header("Authorization", "Bearer $it") }
                }.build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) return@withContext null
                    LeagueStandings.fromJson(res.body.string())
                }
            } catch (_: Exception) {
                null
            }
        }
        if (fetched != null) leagueStandings = fetched
    }

    /** Reads the league money from the bridge, which asks Yahoo again every time. */
    suspend fun refreshMoney() {
        val base = bridge ?: return
        if (moneyLoading) return
        moneyLoading = true
        val url = base.newBuilder().addPathSegments("api/league/money").build()
        val (money, note) = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).apply {
                    settings.deviceToken?.let { header("Authorization", "Bearer $it") }
                }.build()
                http.newCall(req).execute().use { res ->
                    val body = res.body.string()
                    if (res.isSuccessful) {
                        LeagueMoney.fromJson(body) to null
                    } else {
                        val message = runCatching {
                            (Json.parseToJsonElement(body) as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.content }
                        }.getOrNull()
                        null to (message ?: "The bridge couldn't work out the league money (HTTP ${res.code}).")
                    }
                }
            } catch (_: Exception) {
                null to "Couldn't reach the bridge."
            }
        }
        if (money != null) leagueMoney = money
        moneyNote = if (money == null) note ?: "The bridge's answer wasn't league money." else null
        moneyLoading = false
    }

    /** Saves one money rule on the bridge (the rules are the league's own, not Yahoo's). */
    suspend fun saveMoneyRule(rule: MoneyRule, value: Double): Boolean {
        val base = bridge ?: return false
        val url = base.newBuilder().addPathSegments("api/league/money/rules").build()
        val payload = buildJsonObject {
            if (rule.isWeek) put(rule.key, value.toInt()) else put(rule.key, value)
        }.toString()
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url)
                    .put(payload.toRequestBody(JSON))
                    .apply { settings.deviceToken?.let { header("Authorization", "Bearer $it") } }
                    .build()
                http.newCall(req).execute().use { it.isSuccessful }
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Saves non-secret TV UI preferences to the bridge's device-authenticated preference store. */
    suspend fun savePreferencesToCloud(profileId: String = "shield-tv"): Boolean {
        val base = bridge ?: return false
        val token = settings.deviceToken ?: return false
        val url = base.newBuilder()
            .addPathSegments("device/preferences")
            .addQueryParameter("profileId", profileId)
            .build()
        val s = settings
        val payload = buildJsonObject {
            if (s.nflTeamTheme != null) put("nflTeamTheme", s.nflTeamTheme) else put("nflTeamTheme", JsonNull)
            put("layout", s.layout.name)
            put("leagueTheme", s.leagueTheme)
            put("islandSpot", s.islandSpot.name)
            put("toastSpot", s.toastSpot.name)
            put("swearFilter", s.swearFilter)
            put("autoFollow", s.autoFollow)
            put("spoilerShield", s.spoilerShield)
        }.toString()
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .put(payload.toRequestBody(JSON))
                    .header("Authorization", "Bearer $token")
                    .build()
                http.newCall(req).execute().use { it.isSuccessful }
            } catch (_: Exception) {
                false
            }
        }
    }

    /** Restores non-secret TV UI preferences from the bridge's device-authenticated preference store. */
    suspend fun restorePreferencesFromCloud(profileId: String = "shield-tv"): Boolean {
        val base = bridge ?: return false
        val token = settings.deviceToken ?: return false
        val url = base.newBuilder()
            .addPathSegments("device/preferences")
            .addQueryParameter("profileId", profileId)
            .build()
        val raw = withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .build()
                http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) null else res.body.string()
                }
            } catch (_: Exception) {
                null
            }
        } ?: return false
        return try {
            val root = Json.parseToJsonElement(raw) as? JsonObject ?: return false
            val prefs = root["preferences"] as? JsonObject ?: return false
            fun str(k: String): String? = (prefs[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun bool(k: String): Boolean? = (prefs[k] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
            val hasTeamKey = "nflTeamTheme" in prefs
            update { cur ->
                cur.copy(
                    nflTeamTheme = if (hasTeamKey) str("nflTeamTheme")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } else cur.nflTeamTheme,
                    layout = str("layout")?.let { runCatching { OverlayLayout.valueOf(it) }.getOrNull() } ?: cur.layout,
                    leagueTheme = bool("leagueTheme") ?: cur.leagueTheme,
                    islandSpot = str("islandSpot")?.let { runCatching { IslandSpot.valueOf(it) }.getOrNull() } ?: cur.islandSpot,
                    toastSpot = str("toastSpot")?.let { runCatching { ToastSpot.valueOf(it) }.getOrNull() } ?: cur.toastSpot,
                    swearFilter = bool("swearFilter") ?: cur.swearFilter,
                    autoFollow = bool("autoFollow") ?: cur.autoFollow,
                    spoilerShield = bool("spoilerShield") ?: cur.spoilerShield,
                )
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Couchside is out of sight: close the socket unless the floating overlay is still active. */
    fun stop() {
        visible = false
        if (!shouldStayConnected) disconnect()
    }

    /** Called by FloatingIslandService when running over another TV app. */
    fun setFloatingOverlayActive(active: Boolean) {
        floatingOverlayActive = active
        if (shouldStayConnected) connect() else disconnect()
    }

    /**
     * Keeps the bridge's address, or forgets it when [text] is blank. False when
     * it isn't an address. Another bridge means pairing again.
     */
    fun setAddress(text: String): Boolean {
        val url = BridgeHttp.address(text)
        if (text.isNotBlank() && url == null) return false
        // The sign-in belongs to the bridge, so it stays when the new address is one the TV already had for it.
        val known = addresses
        val sameBridge = url != null && known.any { it.host == url.host && it.port == url.port }
        update {
            it.copy(
                address = url?.let(BridgeHttp::display),
                deviceToken = if (sameBridge) it.deviceToken else null,
                // Nothing to fall back from without a main address.
                fallbackAddress = if (url == null) null else it.fallbackAddress,
            )
        }
        reconnect()
        return true
    }

    /**
     * Keeps the second address of the same bridge, tried when the main one can't be reached,
     * or forgets it when [text] is blank. False when it isn't an address. The sign-in stays,
     * since both addresses are the one bridge.
     */
    fun setFallbackAddress(text: String): Boolean {
        val url = BridgeHttp.address(text)
        if (text.isNotBlank() && url == null) return false
        update { it.copy(fallbackAddress = url?.let(BridgeHttp::display)) }
        reconnect()
        return true
    }

    /** Forgets this TV's sign-in at the bridge. */
    fun unpair() {
        update { it.copy(deviceToken = null) }
        reconnect()
    }

    fun setLayout(layout: OverlayLayout) = update { it.copy(layout = layout) }

    fun setLeagueTheme(on: Boolean) = update { it.copy(leagueTheme = on) }

    fun setAutoFollow(on: Boolean) = update { it.copy(autoFollow = on) }

    fun setCycleTeams(on: Boolean) = update { it.copy(cycleTeams = on) }

    fun setAutoFollowOpponents(on: Boolean) = update { it.copy(autoFollowOpponents = on) }

    fun setSpoilerShield(on: Boolean) = update { it.copy(spoilerShield = on) }

    /** Adds [team] to, or takes it off, the teams whose games hide their scores (spoiler mode per team). */
    fun toggleHiddenTeam(team: String) {
        val code = TeamSpoilers.normalize(team)
        if (code.isEmpty()) return
        update { it.copy(hiddenTeams = if (code in it.hiddenTeams) it.hiddenTeams - code else it.hiddenTeams + code) }
    }

    fun clearHiddenTeams() = update { it.copy(hiddenTeams = emptySet(), hiddenSportsTeams = emptySet()) }

    /** Every team whose scores are hidden, any league, as the Sports tab's keys ([SportsFollows]). */
    val hiddenSportsKeys: Set<String> get() = SportsFollows.nfl(settings.hiddenTeams) + settings.hiddenSportsTeams

    /** Follows a team on the Sports tab, or stops ("nba:NYK"). */
    fun toggleFollowedTeam(key: String) = update { it.copy(followedTeams = SportsFollows.toggle(it.followedTeams, key)) }

    fun clearFollowedTeams() = update { it.copy(followedTeams = emptySet()) }

    /** Hides a team's scores, or shows them again. An NFL team goes with the player's own spoiler mode. */
    fun toggleHiddenSportsTeam(key: String) {
        if (key.startsWith("${SportsBoard.NFL}:")) toggleHiddenTeam(key.substringAfter(':'))
        else update { it.copy(hiddenSportsTeams = SportsFollows.toggle(it.hiddenSportsTeams, key)) }
    }

    /** Adds [team] to, or takes it off, the teams that get a kickoff toast with Watch. */
    fun toggleRemindTeam(team: String) {
        val code = GameReminders.normalize(team)
        if (code.isEmpty()) return
        update { it.copy(remindTeams = if (code in it.remindTeams) it.remindTeams - code else it.remindTeams + code) }
    }

    fun setChatThreadOnly(on: Boolean) = update { it.copy(chatThreadOnly = on) }

    fun cycleIslandTransparency() = update { it.copy(islandTransparency = it.nextIslandTransparency()) }
    fun cycleScoreBar() = update { it.copy(scoreBar = it.scoreBar.next()) }

    fun setShowLines(on: Boolean) = update { it.copy(showLines = on) }

    /** Turns one of the Sports tab's leagues on or off, and tells the bridge at once. */
    fun toggleSportsLeague(id: String) {
        val next = SportsLeagueChoices.toggle(settings.sportsLeagues, id)
        update { it.copy(sportsLeagues = next) }
        socket?.send(BridgeProtocol.sportsLeagues(next))
    }

    fun setRedZonePopup(on: Boolean) = update { it.copy(redZonePopup = on) }

    fun setStarterOutAlerts(on: Boolean) = update { it.copy(starterOutAlerts = on) }

    fun setScoreReplayCard(on: Boolean) = update { it.copy(scoreReplayCard = on) }

    fun setCatchUp(on: Boolean) = update { it.copy(catchUp = on) }

    fun clearRemindTeams() = update { it.copy(remindTeams = emptySet()) }

    fun setDelayOverrideSec(sec: Int) = update { it.copy(delayOverrideSec = sec.coerceIn(0, 180)) }

    fun setSwearFilter(on: Boolean) = update { it.copy(swearFilter = on) }

    fun setToastSpot(spot: ToastSpot) = update { it.copy(toastSpot = spot) }

    fun setStreamGuardian(mode: StreamGuardianMode) = update { it.copy(streamGuardian = mode) }

    fun setFloatingIslandOverApps(on: Boolean) = update { it.copy(floatingIslandOverApps = on) }

    fun setNflTeamTheme(teamCode: String?) = update {
        it.copy(nflTeamTheme = teamCode?.trim()?.uppercase()?.takeIf { c -> c.isNotEmpty() })
    }

    fun setIsland(spot: IslandSpot = settings.islandSpot, column: IslandColumn = settings.islandColumn, open: Boolean = settings.islandOpen) =
        update { it.copy(islandSpot = spot, islandColumn = column, islandOpen = open) }

    /** Tells the bridge to pin [channelId] on [sourceId] for [gameId], or null to clear the manual pick. */
    fun sendMatchOverride(gameId: String, sourceId: String?, channelId: String?): Boolean =
        socket?.send(BridgeProtocol.matchOverride(gameId, sourceId, channelId)) == true

    fun sendWatching(gameId: String?, channelLabel: String?, delaySec: Int?): Boolean =
        socket?.send(BridgeProtocol.watching(gameId, channelLabel, delaySec)) == true

    fun sendChat(text: String, kind: String = "text", refPlayId: String? = null, gameId: String? = null): Boolean =
        socket?.send(BridgeProtocol.chatSend(text, kind, refPlayId, gameId)) == true

    fun sendReaction(messageId: String, emoji: String): Boolean =
        socket?.send(BridgeProtocol.chatReact(messageId, emoji)) == true

    /**
     * Makes [teamKey] the active team (HANDOFF 4.10): the panel and island switch at once from
     * the matchups the TV already holds, and the bridge remembers it and sends that league's
     * chat. Never touches the stream. False when the TV doesn't follow that team, or it's active.
     */
    fun selectTeam(teamKey: String): Boolean {
        if (!store.switchTeam(teamKey)) return false
        socket?.send(BridgeProtocol.teamSelect(teamKey))
        return true
    }

    /** Steps to the next (1) or previous (-1) followed team. The team's key, or null with one team. */
    fun stepTeam(delta: Int): String? {
        val key = TeamSwitcher.step(store.state.value, delta) ?: return null
        return key.takeIf { selectTeam(it) }
    }

    private fun update(change: (BridgeSettings) -> BridgeSettings) {
        val next = change(settings)
        if (next == settings) return
        settings = next
        store.setHiddenTeams(next.hiddenTeams)
        scope.launch(saving) {
            try {
                bridgeStore.save(next)
            } catch (e: Exception) {
                // Kept for as long as Couchside runs.
            }
        }
    }

    private fun reconnect() {
        disconnect()
        failover.reset()
        syncFallbackFlag()
        sports.clear()
        if (paired) store.clear(BridgeLink.Connecting) else store.clear(BridgeLink.Off)
        connect()
    }

    private fun connect() {
        if (!shouldStayConnected || socket != null) return
        val bridge = bridge
        val token = settings.deviceToken
        if (bridge == null || token == null) {
            store.clear(BridgeLink.Off)
            return
        }
        retry?.cancel()
        retry = null
        val id = ++generation
        if (store.state.value.link !is BridgeLink.Retrying) store.link(BridgeLink.Connecting)
        val request = Request.Builder()
            .url(BridgeHttp.endpoint(bridge, "ws"))
            .header("Authorization", "Bearer $token")
            .build()
        socket = sockets.newWebSocket(request, DeviceListener(id))
    }

    private fun disconnect() {
        retry?.cancel()
        retry = null
        probe?.cancel()
        probe = null
        generation++
        socket?.close(1000, null)
        socket = null
        _pairRequests.value = emptyList()
    }

    /** The socket dropped: try again a little later, longer each time, up to 30 seconds. */
    private fun lost(reason: String) {
        socket = null
        _pairRequests.value = emptyList()
        if (!shouldStayConnected) return
        probe?.cancel()
        probe = null
        if (failover.failed(addresses.size)) {
            // The other address next, at once: it may well answer where this one didn't.
            syncFallbackFlag()
            connect()
            return
        }
        syncFallbackFlag()
        failures++
        val seconds = BACKOFF[(failures - 1).coerceAtMost(BACKOFF.lastIndex)]
        val wait = (seconds * 1000 * (1 + Random.nextDouble(0.0, 0.2))).toLong()
        store.link(BridgeLink.Retrying(Instant.now().plusMillis(wait), reason))
        retry = scope.launch {
            delay(wait)
            retry = null
            connect()
        }
    }

    /** While on the fallback, asks the main address now and then, and goes back to it once it answers. */
    private fun watchMainAddress() {
        probe?.cancel()
        probe = null
        if (!failover.onFallback) return
        probe = scope.launch {
            while (true) {
                delay(PROBE_SECONDS * 1000L)
                val main = addresses.firstOrNull() ?: return@launch
                if (!answers(main)) continue
                probe = null
                failover.switchTo(0)
                syncFallbackFlag()
                disconnect()
                connect()
                return@launch
            }
        }
    }

    private suspend fun answers(base: HttpUrl): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder().url(base.newBuilder().addPathSegment("health").build()).build()
            probeClient.newCall(request).execute().use { it.isSuccessful }
        } catch (e: IOException) {
            false
        }
    }

    private fun onMain(id: Int, block: () -> Unit) {
        scope.launch { if (id == generation) block() }
    }

    private inner class DeviceListener(private val id: Int) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            // sports: the Sports tab is in the app, so the bridge sends every league's games.
            webSocket.send(BridgeProtocol.hello(appVersion, sports = true, sportsLeagues = settings.sportsLeagues))
            onMain(id) {
                failures = 0
                failover.succeeded()
                syncFallbackFlag()
                watchMainAddress()
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = BridgeProtocol.decode(text)
            onMain(id) {
                if (message is ServerMessage.RemoteCommand) {
                    _remoteCommands.tryEmit(message)
                } else if (message is ServerMessage.PairRequests) {
                    _pairRequests.value = message.requests
                } else if (message is ServerMessage.SportsChanged) {
                    sports.apply(message)
                } else {
                    store.apply(message)
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            onMain(id) { lost("The bridge closed the connection.") }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val status = response?.code
            response?.close()
            onMain(id) {
                if (status == 401) {
                    socket = null
                    store.clear(BridgeLink.Unpaired("The bridge doesn't know this TV any more. Pair it again."))
                } else {
                    lost(reason(t, status))
                }
            }
        }
    }

    /** Asks the bridge for a pairing code. */
    /**
     * Asks the bridge for a pairing code. A TV that's paired already says so with its token:
     * the bridge then lets it pair again without asking another TV, and while pairing is locked.
     */
    suspend fun startPairing(): PairStart = call("pair", method = "POST", signedIn = false, offerToken = true) { BridgeHttp.pairStart(it) }

    /**
     * Waits on the bridge for the phone's sign-in with [start]'s pairing token,
     * and keeps the device token it brings. Cancel the job to stop waiting.
     */
    fun awaitPairing(start: PairStart, onEvent: (PairingEvent) -> Unit): Job = scope.launch {
        val bridge = bridge ?: return@launch
        var waiting: WebSocket? = null
        try {
            while (true) {
                val outcome = CompletableDeferred<PairingEvent?>()
                var deviceToken: String? = null
                val request = Request.Builder()
                    .url(BridgeHttp.endpoint(bridge, "ws"))
                    .header("Authorization", "Bearer ${start.pairingToken}")
                    .build()
                waiting = sockets.newWebSocket(request, object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        when (val message = BridgeProtocol.decode(text)) {
                            is ServerMessage.Paired -> {
                                deviceToken = message.deviceToken
                                outcome.complete(PairingEvent.Paired)
                            }
                            // The phone's sign-in didn't finish, but the code still works and the socket stays open.
                            ServerMessage.PairWaiting -> scope.launch { onEvent(PairingEvent.Waiting) }
                            is ServerMessage.Error -> if (message.code == "pairing_failed") {
                                scope.launch { onEvent(PairingEvent.Failed(message.message)) }
                            } else {
                                outcome.complete(PairingEvent.Expired(message.message))
                            }
                            else -> Unit
                        }
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        outcome.complete(null)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val status = response?.code
                        response?.close()
                        outcome.complete(
                            if (status == 401) {
                                PairingEvent.Expired("That code has run out or was used. Get a new one.")
                            } else {
                                PairingEvent.Lost(reason(t, status))
                            },
                        )
                    }
                })
                when (val event = outcome.await()) {
                    PairingEvent.Paired -> {
                        deviceToken?.let(::paired)
                        onEvent(event)
                        return@launch
                    }
                    is PairingEvent.Expired -> {
                        onEvent(event)
                        return@launch
                    }
                    else -> {
                        val expires = start.expires
                        if (expires != null && Instant.now().isAfter(expires)) {
                            onEvent(PairingEvent.Expired("The code ran out. Get a new one."))
                            return@launch
                        }
                        if (event != null) onEvent(event)
                        delay(2_000)
                    }
                }
            }
        } finally {
            waiting?.close(1000, null)
        }
    }

    private fun paired(deviceToken: String) {
        update { it.copy(deviceToken = deviceToken) }
        failures = 0
        reconnect()
    }

    /** This season's leagues the paired Yahoo account has a team in. */
    suspend fun leagues(): List<LeagueInfo> = call("leagues") { BridgeHttp.leagues(it) }

    /** Follows [league]'s team of yours, as the active team. The bridge sends a new snapshot for it. */
    suspend fun follow(league: LeagueInfo) {
        call("device/settings", method = "PUT", body = BridgeHttp.follow(league.leagueId, league.myTeamId)) { }
    }

    /** Follows one more team, [league]'s of yours, keeping the active one (HANDOFF 4.10). The bridge sends a new snapshot. */
    suspend fun addTeam(league: LeagueInfo) {
        call("device/teams", method = "POST", body = BridgeHttp.addTeam(league.leagueId, league.myTeamId)) { }
    }

    /** Stops following [teamKey]. The bridge keeps at least one team, and sends a new snapshot. */
    suspend fun removeTeam(teamKey: String) {
        call(BridgeHttp.teamPath(teamKey), method = "DELETE") { }
    }

    /**
     * This TV's Sleeper username as last read or saved (its [SleeperAccount.label]), or why it
     * couldn't be: Fantasy settings shows it. Null until asked.
     */
    var sleeperStatus by mutableStateOf<String?>(null)
        private set

    /** Asks the bridge for this TV's Sleeper username, for [sleeperStatus]. */
    fun refreshSleeper() {
        scope.launch {
            sleeperStatus = try {
                sleeperAccount().label
            } catch (e: BridgeHttpException) {
                e.message
            }
        }
    }

    /**
     * Saves [typed] as this TV's Sleeper username (empty: back to the bridge's), on the app's
     * own scope so leaving the screen doesn't drop it, then tells [onResult].
     */
    fun saveSleeperUsername(typed: String, onResult: (Result<SleeperAccount>) -> Unit = {}) {
        sleeperStatus = "Checking with Sleeper…"
        scope.launch {
            val result = try {
                Result.success(setSleeperUsername(typed))
            } catch (e: BridgeHttpException) {
                Result.failure(e)
            }
            sleeperStatus = result.fold({ it.label }, { it.message })
            onResult(result)
        }
    }

    /** The Sleeper username this TV's Sleeper leagues come from (`GET /device/sleeper`). */
    suspend fun sleeperAccount(): SleeperAccount = call(BridgeHttp.SLEEPER_PATH) { BridgeHttp.sleeperAccount(it) }

    /**
     * Sets this TV's own Sleeper username, or with an empty one goes back to the bridge's.
     * The bridge checks the name with Sleeper, and the TV's live data follows its leagues.
     */
    suspend fun setSleeperUsername(typed: String): SleeperAccount {
        val name = typed.trim()
        if (name.isEmpty()) {
            call(BridgeHttp.SLEEPER_PATH, method = "DELETE") { }
            return sleeperAccount()
        }
        return call(BridgeHttp.SLEEPER_PATH, method = "PUT", body = BridgeHttp.sleeperUsername(name)) { BridgeHttp.sleeperAccount(it) }
    }

    /**
     * This TV's public ESPN leagues as last read or saved, as a count or why it couldn't be:
     * Fantasy settings shows it. Null until asked.
     */
    var espnStatus by mutableStateOf<String?>(null)
        private set

    private fun espnSummary(list: EspnLeagues): String = when (list.leagues.size) {
        0 -> "None added"
        1 -> list.leagues[0].label
        else -> "${list.leagues.size} leagues"
    }

    /** Asks the bridge for this TV's ESPN leagues, for [espnStatus]. */
    fun refreshEspn() {
        scope.launch {
            espnStatus = try {
                espnSummary(espnLeagues())
            } catch (e: BridgeHttpException) {
                e.message
            }
        }
    }

    /**
     * An ESPN league found from what was typed, whose teams the TV shows to pick from, and where
     * the list starts: the team from a pasted link, or the one already picked. Null when none.
     */
    var espnPick by mutableStateOf<EspnPick?>(null)
        private set

    /**
     * Finds the ESPN league in [typed] (its number or a link) on the app's own scope, so leaving
     * the entry screen doesn't drop it, and shows its teams in [espnPick]; [onProblem] gets why not.
     */
    fun findEspnLeague(typed: String, onProblem: (String) -> Unit = {}) {
        val ref = EspnLeagueHttp.ref(typed)
        espnStatus = "Asking ESPN…"
        scope.launch {
            try {
                val league = espnTeams(typed)
                val current = espnLeagues().leagues.firstOrNull { it.espnId == league.espnId }?.teamNumber
                if (league.teams.isEmpty()) {
                    espnStatus = "ESPN shows no teams in that league yet."
                    onProblem("ESPN shows no teams in that league yet.")
                } else {
                    refreshEspn()
                    espnPick = EspnPick(league, EspnLeagueHttp.startAt(league.teams, ref?.team ?: current))
                }
            } catch (e: BridgeHttpException) {
                espnStatus = e.message
                onProblem(e.message ?: "Try again in a moment.")
            }
        }
    }

    fun closeEspnPick() {
        espnPick = null
    }

    /** The public ESPN leagues this TV added (`GET /device/espn`). */
    suspend fun espnLeagues(): EspnLeagues = call(EspnLeagueHttp.PATH) { EspnLeagueHttp.leagues(it) }

    /** A public ESPN league's teams, to pick this TV's from. [typed] is its number or a link. */
    suspend fun espnTeams(typed: String): EspnLeagueTeams =
        call(EspnLeagueHttp.TEAMS_PATH, query = "league" to typed.trim()) { EspnLeagueHttp.teams(it) }

    /**
     * Adds ESPN league [league] with [team] as this TV's, on the app's own scope, then follows
     * that team too: as the active one when the TV follows none yet. [onResult] gets the league
     * as saved, and whether the TV now follows it (it can already follow 8 teams).
     */
    fun saveEspnLeague(league: String, team: Int, onResult: (Result<Pair<EspnLeague, Boolean>>) -> Unit = {}) {
        espnStatus = "Checking with ESPN…"
        scope.launch {
            val result = try {
                val list = call(EspnLeagueHttp.PATH, method = "PUT", body = EspnLeagueHttp.follow(league, team)) { EspnLeagueHttp.leagues(it) }
                espnStatus = espnSummary(list)
                val saved = list.leagues.first { it.espnId == league }
                val followed = try {
                    if (store.state.value.following == null) {
                        call("device/settings", method = "PUT", body = BridgeHttp.follow(saved.leagueId, saved.teamId)) { }
                    } else if (store.state.value.teams.none { it.teamKey == saved.teamId }) {
                        call("device/teams", method = "POST", body = EspnLeagueHttp.followTeam(saved)) { }
                    }
                    true
                } catch (e: BridgeHttpException) {
                    false
                }
                Result.success(saved to followed)
            } catch (e: BridgeHttpException) {
                espnStatus = e.message
                Result.failure(e)
            } catch (e: NoSuchElementException) {
                Result.failure(BridgeHttpException(0, null, "The bridge didn't keep that league. Try again."))
            }
            onResult(result)
        }
    }

    /**
     * Removes ESPN league [league] from this TV, and stops following its team when the TV
     * follows others too (the bridge keeps at least one).
     */
    fun removeEspnLeague(league: EspnLeague, onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            val result = try {
                val teams = store.state.value.teams
                if (teams.size > 1 && teams.any { it.teamKey == league.teamId }) {
                    try {
                        removeTeam(league.teamId)
                    } catch (_: BridgeHttpException) {
                        // Still remove the league: the team just stays in the list until removed.
                    }
                }
                call(EspnLeagueHttp.leaguePath(league.leagueId), method = "DELETE") { }
                espnStatus = espnSummary(espnLeagues())
                Result.success(Unit)
            } catch (e: BridgeHttpException) {
                Result.failure(e)
            }
            onResult(result)
        }
    }

    /** An ESPN league's teams to pick from, starting at [start]. */
    data class EspnPick(val league: EspnLeagueTeams, val start: Int)

    private suspend fun <T> call(
        path: String,
        method: String = "GET",
        body: String? = null,
        signedIn: Boolean = true,
        query: Pair<String, String>? = null,
        offerToken: Boolean = false,
        read: (String) -> T,
    ): T {
        val first = bridge ?: throw BridgeHttpException(0, null, "Type your bridge's address first.")
        val token = settings.deviceToken
        if (signedIn && token == null) throw BridgeHttpException(401, null, "Pair this TV with the bridge first.")
        suspend fun attempt(bridge: HttpUrl): Result<T> {
            val url = BridgeHttp.endpoint(bridge, path).let { endpoint ->
                if (query == null) endpoint else endpoint.newBuilder().addQueryParameter(query.first, query.second).build()
            }
            val request = Request.Builder().url(url).apply {
                if (signedIn || (offerToken && token != null)) header("Authorization", "Bearer $token")
                when (method) {
                    // With no body, send no content type too: the bridge refuses an empty JSON body.
                    "POST" -> post(body?.toRequestBody(JSON) ?: ByteArray(0).toRequestBody(null))
                    "PUT" -> put((body ?: "").toRequestBody(JSON))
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
                    Result.failure(BridgeHttpException(0, null, reason(e, null)))
                } catch (e: IllegalArgumentException) {
                    // Not the JSON a bridge answers with.
                    Result.failure(BridgeHttpException(0, null, "That address answers, but not like a Couchside bridge."))
                }
            }
        }
        var result = attempt(first)
        val other = addresses.firstOrNull { it != first }
        if (other != null && (result.exceptionOrNull() as? BridgeHttpException)?.status == 0) {
            // The address in use didn't answer: the other one may. If it does, the socket moves there too.
            val second = attempt(other)
            if (second.isSuccess || (second.exceptionOrNull() as? BridgeHttpException)?.status != 0) {
                failover.switchTo(addresses.indexOf(other))
                syncFallbackFlag()
                if (shouldStayConnected) {
                    disconnect()
                    connect()
                }
                result = second
            }
        }
        val failure = result.exceptionOrNull()
        if (failure is BridgeHttpException && failure.unpaired && signedIn) {
            disconnect()
            store.clear(BridgeLink.Unpaired(failure.message ?: "Pair this TV again."))
        }
        return result.getOrThrow()
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()

        /** Seconds before each try after a drop. */
        val BACKOFF = intArrayOf(1, 2, 4, 8, 15, 30)

        /** Seconds between asking the main address whether it answers again, while on the fallback. */
        const val PROBE_SECONDS = 20

        fun reason(t: Throwable, status: Int?): String = BridgeTrouble.reason(t, status)
    }
}

/** A team's games from the bridge, or why there are none. */
data class TeamGamesAnswer(val games: TeamGames?, val problem: String?)
