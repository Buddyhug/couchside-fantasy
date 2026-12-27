package com.buddyhug.couchside.core.m3u

import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.PlayerAnswer
import com.buddyhug.couchside.core.ResponseTooLargeException
import com.buddyhug.couchside.core.TimeWindow
import com.buddyhug.couchside.core.askAsPlayers
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.time.Duration.Companion.hours

/** Fetches an M3U source's playlist and XMLTV guide. */
class M3UClient(val address: M3UAddress, private val http: HttpGetting) {
    /**
     * The playlist. Throws [M3UException.NoChannels] when it has none
     * Couchside can play, and [M3UException.PlaylistTooBig] when it's too
     * big to hold in memory.
     */
    suspend fun playlist(): M3UPlaylist {
        val response = try {
            http.get(address.playlist)
        } catch (e: ResponseTooLargeException) {
            throw M3UException.PlaylistTooBig(e.limit)
        }
        if (response.status !in 200..299) throw M3UException.PlaylistHttpStatus(response.status)
        val playlist = withContext(Dispatchers.Default) { M3UPlaylist.parse(response.body, address.playlist) }
        if (playlist.channels.isEmpty()) throw M3UException.NoChannels
        return playlist
    }

    /**
     * The source's guide, with only the programs that overlap [window]. It's
     * downloaded to a file and read from there, since guides for weeks ahead
     * run to tens of megabytes, and it may be gzip-compressed. Throws
     * [M3UException.NoGuide] when the source has no guide address.
     */
    suspend fun guide(window: TimeWindow): XMLTVGuide {
        val url = address.guide ?: throw M3UException.NoGuide
        val download = http.downloadGuide(url)
        try {
            if (download.status !in 200..299) throw M3UException.GuideHttpStatus(download.status)
            return withContext(Dispatchers.IO) {
                download.file.inputStream().use { XMLTVGuide.parseImport(it, window) }
            }
        } finally {
            download.file.delete()
        }
    }

    /** The guide as the server sends it, saved to a file the caller deletes, to read with a filter. */
    suspend fun downloadGuide(): File {
        val url = address.guide ?: throw M3UException.NoGuide
        val download = http.downloadGuide(url)
        if (download.status !in 200..299) {
            download.file.delete()
            throw M3UException.GuideHttpStatus(download.status)
        }
        return download.file
    }

    /**
     * The guide, checked against the playlist: throws
     * [M3UException.GuideMatchesNoChannels] when it lists none of the
     * playlist's channels.
     */
    suspend fun checkedGuide(playlist: M3UPlaylist, window: TimeWindow): XMLTVGuide {
        val guide = guide(window)
        if (playlist.channels.none { guide.channelId(it) != null }) throw M3UException.GuideMatchesNoChannels
        return guide
    }

    /**
     * Looks for a guide when none was given: the one the playlist names in
     * its header, then Channels DVR's own. Returns the first that reads and
     * lists some of the playlist's channels, or null.
     */
    suspend fun findGuide(playlist: M3UPlaylist, window: TimeWindow): String? {
        val candidates = listOfNotNull(playlist.guideUrl, address.channelsDvrGuide).distinct()
        for (url in candidates) {
            val client = M3UClient(address.withGuide(url), http)
            try {
                client.checkedGuide(playlist, window)
                return url
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                continue
            }
        }
        return null
    }

    /**
     * Checks a new source before it's saved. The playlist has to have
     * channels, and a guide given with it has to read and list some of them.
     * With no guide given, it looks for one ([findGuide]). Returns the
     * address to save, with the guide it found, if any.
     *
     * When the playlist's server turns Couchside away, it asks again as
     * other players ([askAsPlayers]), and the guide is then asked for as the
     * player the server answered. The answer says which one, for the source
     * to keep asking as. Only the playlist is asked for again: when it works
     * and the guide doesn't, the playlist isn't downloaded four times.
     */
    suspend fun checkNewSource(now: Instant = Instant.now()): PlayerAnswer<M3UAddress> {
        val (playlist, player) = askAsPlayers(http) { M3UClient(address, it).playlist() }
        val client = M3UClient(address, http.askingAs(player))
        val window = TimeWindow.starting(now, 1.hours)
        if (address.guide != null) {
            client.checkedGuide(playlist, window)
            return PlayerAnswer(address, player)
        }
        return PlayerAnswer(address.withGuide(client.findGuide(playlist, window)), player)
    }
}
