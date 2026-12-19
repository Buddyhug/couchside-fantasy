package com.buddyhug.couchside.core.channels

import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.xtream.XtreamLiveStream
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * The keys channels go by in a [ChannelList], which their edits are saved by.
 * A key stays the same for as long as the source keeps the channel, and never
 * holds a login. They're made the same way as in the Apple TV app.
 */
object ChannelKey {
    /** An Xtream channel's key: its stream id, which the provider keeps for the life of the stream. */
    fun xtream(stream: XtreamLiveStream): String = stream.id.toString()

    /**
     * A playlist's channels' keys, in its order. A playlist numbers its
     * channels by place, which shifts when one is added, so a key comes from
     * the channel's stream instead: a hash of its path, which stays put when
     * the server's address changes, or a token in the query does. Channels
     * that share a path add their query to it, and any that still match are
     * told apart by order (#2, #3…). Hashed, because a path can carry a
     * login. Don't change how: saved edits would no longer match.
     */
    fun m3u(channels: List<M3UChannel>): List<String> {
        val urls = channels.map { it.url.toHttpUrlOrNull() }
        val paths = urls.map { it?.encodedPath.orEmpty() }
        val pathCounts = paths.groupingBy { it }.eachCount()
        val seen = HashMap<String, Int>()
        return paths.mapIndexed { index, path ->
            val text = if (pathCounts[path] == 1) path else path + "?" + urls[index]?.encodedQuery.orEmpty()
            val key = "u" + hex(fnv1a(text))
            val count = (seen[key] ?: 0) + 1
            seen[key] = count
            if (count == 1) key else "$key#$count"
        }
    }

    /** 64-bit FNV-1a: short, and the same on every device and every run. */
    internal fun fnv1a(text: String): ULong {
        var hash = 0xcbf29ce484222325uL
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            hash = hash xor byte.toUByte().toULong()
            hash *= 0x100000001b3uL
        }
        return hash
    }

    /** Sixteen hex digits. */
    internal fun hex(value: ULong): String = value.toString(16).padStart(16, '0')
}
