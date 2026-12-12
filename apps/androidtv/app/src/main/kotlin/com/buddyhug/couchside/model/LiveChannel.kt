package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.channels.ChannelKey
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.m3u.M3UPlaylist
import com.buddyhug.couchside.core.xtream.XtreamLiveStream

/** A channel from any kind of source, as the channel lists show it. */
data class LiveChannel(
    /** Its key in the source's channel list ([ChannelKey]). */
    val id: String,
    val origin: Origin,
) {
    sealed interface Origin {
        data class Xtream(val stream: XtreamLiveStream) : Origin

        /** Its stream address can carry a login: [M3UChannel] keeps it out of descriptions. */
        data class M3U(val channel: M3UChannel) : Origin
    }

    val name: String
        get() = when (origin) {
            is Origin.Xtream -> origin.stream.name
            is Origin.M3U -> origin.channel.name
        }

    /** The number the source gives it, such as 4 or 2.1. */
    val number: String?
        get() = when (origin) {
            is Origin.Xtream -> origin.stream.number?.toString()
            is Origin.M3U -> origin.channel.number
        }

    val iconUrl: String?
        get() = when (origin) {
            is Origin.Xtream -> origin.stream.iconUrl
            is Origin.M3U -> origin.channel.logoUrl
        }
}

/** An M3U source's playlist as folders and channels. */
internal class LoadedPlaylist(val list: ChannelList, private val channels: Map<String, LiveChannel>) {
    /** A folder's channels, in playlist order. */
    fun channels(folderId: String): List<LiveChannel> = list.channels(folderId).mapNotNull { channels[it.id] }

    companion object {
        fun of(playlist: M3UPlaylist): LoadedPlaylist {
            val channels = HashMap<String, LiveChannel>()
            for ((key, channel) in ChannelKey.m3u(playlist.channels).zip(playlist.channels)) {
                channels[key] = LiveChannel(key, LiveChannel.Origin.M3U(channel))
            }
            return LoadedPlaylist(ChannelList.of(playlist), channels)
        }
    }
}
