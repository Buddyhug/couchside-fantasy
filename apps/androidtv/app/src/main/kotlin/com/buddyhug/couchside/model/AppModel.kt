package com.buddyhug.couchside.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.CheckedSource
import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.TimeWindow
import com.buddyhug.couchside.core.checkM3USource
import com.buddyhug.couchside.core.checkXtreamSource
import com.buddyhug.couchside.core.channels.ChannelKey
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.guide.ChannelGuide
import com.buddyhug.couchside.core.guide.GuideCache
import com.buddyhug.couchside.core.guide.SharedValue
import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamException
import com.buddyhug.couchside.core.xtream.XtreamStreamFormat
import com.buddyhug.couchside.data.SourceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * The app's state: the saved sources, and the calls that load from them. Use
 * it from the main thread; the loads move their own work off it.
 */
class AppModel(
    private val store: SourceStore,
    private val http: HttpGetting,
    /** Where shared loads run, so a screen that closes doesn't stop them for the next. */
    private val scope: CoroutineScope,
) {
    /** The saved sources, in priority order. */
    var sources: List<SourceConfig> by mutableStateOf(emptyList())
        private set

    /** Set when the saved sources couldn't be read or written. */
    var storeProblem: String? by mutableStateOf(null)
        private set

    /** Xtream channels' guides, shared by all the channel lists. */
    private val guides = GuideCache<GuideKey>()

    /** Each source's folders, for a few minutes, so going back to Live TV is instant. */
    private val folders = TimedLoads<String, List<SourceFolder>>(scope, KEEP_LISTS)

    /** Xtream channels by source and category. Asking a category at a time keeps big providers quick. */
    private val xtreamChannels = TimedLoads<Pair<String, String>, List<LiveChannel>>(scope, KEEP_LISTS)

    /** Each M3U source's playlist, so opening one group after another doesn't fetch it every time. */
    private val playlists = TimedLoads<String, LoadedPlaylist>(scope, KEEP_LISTS)

    /** Each M3U source's whole XMLTV guide, loaded once for all its channels. */
    private val xmltvGuides = HashMap<String, SharedValue<XMLTVGuide>>()

    init {
        try {
            sources = store.load()
        } catch (e: Exception) {
            storeProblem = "Couldn't read your saved sources. Add them again."
        }
    }

    fun source(id: String): SourceConfig? = sources.firstOrNull { it.id == id }

    /**
     * Checks an Xtream login with its server, then saves it as a new source.
     * When the server turns Couchside away and answers another player, the
     * source keeps asking as that one. When the login was read out of the
     * provider's [link] and the server turns away the login check, the link
     * is tried as an M3U playlist, and saved as one when that works
     * ([checkXtreamSource]).
     */
    suspend fun addXtreamSource(server: String, username: String, password: String, link: String?) {
        val credentials = XtreamCredentials.create(server, username, password)
        save(sources + newSource(checkXtreamSource(credentials, link?.takeIf { it.isNotBlank() }, http), "", null))
    }

    /**
     * Checks an M3U playlist with its server, and the guide given with it or
     * one it finds, then saves it as a new source. When the server turns
     * Couchside away and answers another player, the source keeps asking as
     * that one. When the server turns away the playlist and its link carries
     * an Xtream login, the login is tried, and saved as an Xtream source when
     * that works ([checkM3USource]).
     */
    suspend fun addM3USource(name: String, playlist: String, guide: String, maxStreams: Int?) {
        save(sources + newSource(checkM3USource(M3UAddress.create(playlist, guide), http), name, maxStreams))
    }

    /** A source to save for one its server answered, named [name] unless that's empty. */
    private fun newSource(checked: CheckedSource, name: String, maxStreams: Int?): SourceConfig {
        val label = name.trim()
        return when (checked) {
            is CheckedSource.Xtream -> SourceConfig(
                kind = SourceKind.XTREAM,
                label = label.ifEmpty { checked.credentials.host },
                maxStreams = maxStreams ?: checked.account.maxConnections,
                priority = nextPriority,
                xtream = checked.credentials,
                liveFormat = checked.account.preferredFormat,
                player = checked.player,
            )
            is CheckedSource.M3U -> SourceConfig(
                kind = SourceKind.M3U,
                label = label.ifEmpty { checked.address.host },
                maxStreams = maxStreams,
                priority = nextPriority,
                m3u = checked.address,
                player = checked.player,
            )
        }
    }

    /** Forgets a source, with its login or addresses. */
    suspend fun remove(source: SourceConfig) {
        save(sources.filter { it.id != source.id })
        folders.forget { it == source.id }
        xtreamChannels.forget { it.first == source.id }
        playlists.forget { it == source.id }
        xmltvGuides.remove(source.id)
    }

    /** A source's folders, if they loaded a moment ago. */
    fun cachedFolders(source: SourceConfig): List<SourceFolder>? = folders.cached(source.id)

    /** A source's folders as the source lists them: Xtream categories, or the playlist's groups. */
    suspend fun folders(source: SourceConfig): List<SourceFolder> = folders.get(source.id) {
        when (source.kind) {
            SourceKind.XTREAM -> xtreamClient(source).liveCategories().map { SourceFolder(it.id, it.name) }
            SourceKind.M3U -> playlist(source).list.folders
            SourceKind.APP -> emptyList()
        }
    }

    /** A folder's channels, if they loaded a moment ago. */
    fun cachedChannels(source: SourceConfig, folderId: String): List<LiveChannel>? = when (source.kind) {
        SourceKind.XTREAM -> xtreamChannels.cached(source.id to folderId)
        SourceKind.M3U -> playlists.cached(source.id)?.channels(folderId)
        SourceKind.APP -> emptyList()
    }

    /** A folder's channels, in the source's order. */
    suspend fun channels(source: SourceConfig, folderId: String): List<LiveChannel> = when (source.kind) {
        SourceKind.XTREAM -> xtreamChannels.get(source.id to folderId) {
            xtreamClient(source).liveStreams(folderId)
                .map { LiveChannel(ChannelKey.xtream(it), LiveChannel.Origin.Xtream(it)) }
                .distinctBy { it.id }
        }
        SourceKind.M3U -> playlist(source).channels(folderId)
        SourceKind.APP -> emptyList()
    }

    /**
     * What's on a channel. Xtream guides are remembered while they're fresh
     * and fetched a few channels at a time; an M3U source's guide is one
     * download for all its channels. Throws when the caller is cancelled,
     * or when the source has no login or no guide.
     */
    suspend fun guide(channel: LiveChannel, source: SourceConfig): ChannelGuide = when (val origin = channel.origin) {
        is LiveChannel.Origin.Xtream -> {
            val client = xtreamClient(source)
            guides.guide(GuideKey(source.id, origin.stream.id)) { client.shortEpg(origin.stream.id) }
        }
        is LiveChannel.Origin.M3U -> {
            val shared = xmltvGuide(source) ?: throw M3UException.NoGuide
            val guide = shared.value()
            currentCoroutineContext().ensureActive()
            // The shared guide reloads by itself every two hours. Ask it again
            // in half an hour, or in five minutes if it hasn't loaded yet.
            val again = Instant.now().plus(Duration.ofMinutes(if (guide == null) 5 else 30))
            ChannelGuide(guide?.programs(origin.channel) ?: emptyList(), again)
        }
    }

    /** Where to play a channel from. It can carry a login: don't log it. */
    fun streamUrl(channel: LiveChannel, source: SourceConfig): String? = when (val origin = channel.origin) {
        is LiveChannel.Origin.Xtream ->
            source.xtream?.liveStreamUrl(origin.stream.id, source.liveFormat ?: XtreamStreamFormat.MPEG_TS)
        is LiveChannel.Origin.M3U -> origin.channel.url
    }

    private val nextPriority: Int
        get() = (sources.maxOfOrNull { it.priority } ?: -1) + 1

    private fun xtreamClient(source: SourceConfig): XtreamClient =
        XtreamClient(source.xtream ?: throw XtreamException.MissingLogin, http.askingAs(source.player))

    private suspend fun playlist(source: SourceConfig): LoadedPlaylist = playlists.get(source.id) {
        val address = source.m3u ?: throw M3UException.InvalidPlaylistAddress
        val playlist = M3UClient(address, http.askingAs(source.player)).playlist()
        withContext(Dispatchers.Default) { LoadedPlaylist.of(playlist) }
    }

    /** The source's shared guide, made the first time it's needed. Null when the source has no guide address. */
    private fun xmltvGuide(source: SourceConfig): SharedValue<XMLTVGuide>? {
        val address = source.m3u?.takeIf { it.guide != null } ?: return null
        return xmltvGuides.getOrPut(source.id) {
            val client = M3UClient(address, http.askingAs(source.player))
            // Twelve hours of programs from when it loads, reloaded every two hours.
            SharedValue(maxAge = 2.hours, retryAfter = 5.minutes, scope = scope) {
                client.guide(TimeWindow.starting(Instant.now(), 12.hours))
            }
        }
    }

    /**
     * Writes the sources, then shows them. It finishes even when the caller
     * gives up halfway, so the file and the screen never disagree.
     */
    private suspend fun save(updated: List<SourceConfig>) = withContext(NonCancellable) {
        try {
            withContext(Dispatchers.IO) { store.save(updated) }
        } catch (e: Exception) {
            val problem = "Couldn't save your sources on this Shield."
            storeProblem = problem
            throw StoreException(problem, e)
        }
        sources = updated
        storeProblem = null
    }

    private companion object {
        val KEEP_LISTS: Duration = Duration.ofMinutes(10)
    }
}

/** Which Xtream channel, in which source, a guide belongs to. */
private data class GuideKey(val source: String, val stream: Int)

/** The saved sources couldn't be written. The message is for the person at the TV. */
class StoreException(message: String, cause: Throwable) : Exception(message, cause)
