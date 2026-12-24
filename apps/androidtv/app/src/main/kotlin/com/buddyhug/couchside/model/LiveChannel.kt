package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.channels.ChannelKey
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.GuideChoice
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.m3u.M3UPlaylist
import com.buddyhug.couchside.core.xtream.XtreamLiveStream

/** A channel from any kind of source, as the channel lists show it, with the person's edits. */
data class LiveChannel(
    /** Its key in the source's channel list ([ChannelKey]). */
    val id: String,
    val origin: Origin,
    /** The name given in Couchside, shown in place of the source's. */
    val editedName: String? = null,
    /** The number given in Couchside, shown in place of the source's. */
    val editedNumber: String? = null,
    /** The guide picked by hand, if one was. */
    val guide: GuideChoice? = null,
) {
    sealed interface Origin {
        data class Xtream(val stream: XtreamLiveStream) : Origin

        /** Its stream address can carry a login: [M3UChannel] keeps it out of descriptions. */
        data class M3U(val channel: M3UChannel) : Origin
    }

    /** The name to show. */
    val name: String
        get() = editedName ?: sourceName

    /** The name the source gives it. */
    val sourceName: String
        get() = when (origin) {
            is Origin.Xtream -> origin.stream.name
            is Origin.M3U -> origin.channel.name
        }

    /** The number to show, such as 4 or 2.1. */
    val number: String?
        get() = editedNumber ?: when (origin) {
            is Origin.Xtream -> origin.stream.number?.toString()
            is Origin.M3U -> origin.channel.number
        }

    /** The folder the source lists it in: its Xtream category, or its playlist group ("" for none). */
    val sourceFolderId: String
        get() = when (origin) {
            is Origin.Xtream -> origin.stream.categoryId.orEmpty()
            is Origin.M3U -> origin.channel.group.orEmpty()
        }

    /** How many days of past shows the source keeps for this channel. 0 for none. Xtream only. */
    val archiveDays: Int
        get() = (origin as? Origin.Xtream)?.stream?.archiveDays ?: 0

    val iconUrl: String?
        get() = when (origin) {
            is Origin.Xtream -> origin.stream.iconUrl
            is Origin.M3U -> origin.channel.logoUrl
        }

    /** The channel with the person's edits to it. */
    fun withEdits(edited: EditedChannel) = copy(editedName = edited.name, editedNumber = edited.number, guide = edited.guide)

    /** Whether this channel is the one a bridge [ChannelMatch] points to (within a matching source). */
    fun matchesBridge(match: ChannelMatch): Boolean {
        if (id == match.channelId) return true
        if ((origin as? Origin.M3U)?.channel?.guideId == match.channelId) return true
        if (sourceName.equals(match.channelName, ignoreCase = true)) return true
        val num = FantasyGuide.channelNumber(match.channelNumber)
        return num != null && number == num
    }
}

/** What a channel list shows: one folder's channels, or a source's favorites. */
sealed interface ChannelListContent {
    data class Folder(val folder: SourceFolder) : ChannelListContent

    data object Favorites : ChannelListContent
}

/**
 * Channels as a source gives them: a [ChannelList] for the person's edits
 * to apply to, and each channel to play. It's an M3U source's playlist, an
 * Xtream source's whole list, or one Xtream folder's channels.
 */
class LoadedChannels(
    val list: ChannelList,
    private val channels: Map<String, LiveChannel>,
    /** Whether it has every channel the source has, not just one folder's. */
    val isWhole: Boolean,
) {
    /** A folder's channels as the source gives them, in its order. */
    fun channels(folderId: String): List<LiveChannel> = list.channels(folderId).mapNotNull { channels[it.id] }

    /** Every channel the list shows, folder by folder, as the source gives them. */
    fun all(): List<LiveChannel> = list.folders.flatMap { channels(it.id) }

    /** The channel with this key, as the source gives it. */
    fun channel(id: String): LiveChannel? = channels[id]

    /** Whether the source says the same in [other]. */
    fun isSameAs(other: LoadedChannels): Boolean =
        isWhole == other.isWhole && list.folders == other.list.folders && list.channels == other.list.channels && channels == other.channels

    /** An Xtream source's streams, in its order: all of them, or one folder's. */
    fun streams(folderId: String? = null): List<XtreamLiveStream> =
        (if (folderId == null) list.channels else list.channels(folderId)).mapNotNull { (channels[it.id]?.origin as? LiveChannel.Origin.Xtream)?.stream }

    /** The channels to play for these, with their edits. */
    fun live(edited: List<EditedChannel>): List<LiveChannel> = edited.mapNotNull { channel -> channels[channel.id]?.withEdits(channel) }

    /**
     * The same channels without the folders and channels [filter] leaves
     * out. Channels stay findable by key, for one already playing.
     */
    fun filtered(filter: ChannelFilter): LoadedChannels {
        val kept = filter.apply(list)
        return if (kept === list) this else LoadedChannels(kept, channels, isWhole)
    }

    /** Finds the local channel matching a bridge [ChannelMatch], if this source carries it. */
    fun findMatch(match: ChannelMatch): LiveChannel? {
        channels[match.channelId]?.let { return it }
        val all = channels.values
        all.firstOrNull { ch ->
            (ch.origin as? LiveChannel.Origin.M3U)?.channel?.guideId == match.channelId
        }?.let { return it }
        val num = FantasyGuide.channelNumber(match.channelNumber)
        if (num != null) {
            all.firstOrNull { it.sourceName.equals(match.channelName, ignoreCase = true) && it.number == num }
                ?.let { return it }
        }
        all.firstOrNull { it.sourceName.equals(match.channelName, ignoreCase = true) }?.let { return it }
        if (num != null) {
            all.firstOrNull { it.number == num }?.let { return it }
        }
        return null
    }

    /** Finds the highest-quality NFL RedZone channel in this source, if carried. */
    fun findRedZone(): LiveChannel? = channels.values
        .filter { FantasyGuide.isRedZoneChannel(it.name) }
        .minByOrNull { ch ->
            val name = ch.name.uppercase()
            when {
                "4K" in name || "UHD" in name -> 0
                "FHD" in name || "HD" in name || "1080" in name -> 1
                else -> 2
            }
        }

    companion object {
        val EMPTY = LoadedChannels(ChannelList(emptyList()), emptyMap(), isWhole = true)

        fun of(playlist: M3UPlaylist): LoadedChannels {
            val channels = HashMap<String, LiveChannel>()
            for ((key, channel) in ChannelKey.m3u(playlist.channels).zip(playlist.channels)) {
                channels.putIfAbsent(key, LiveChannel(key, LiveChannel.Origin.M3U(channel)))
            }
            return LoadedChannels(ChannelList.of(playlist), channels, isWhole = true)
        }

        /**
         * An Xtream source's [folders] and [streams]. Each stream is in its
         * own category, or in [folderId] when they're that folder's: a
         * folder's channels stay in it, whatever their categories say.
         */
        fun of(folders: List<SourceFolder>, streams: List<XtreamLiveStream>, folderId: String? = null): LoadedChannels {
            val channels = HashMap<String, LiveChannel>()
            val sourceChannels = ArrayList<SourceChannel>(streams.size)
            for (stream in streams) {
                val key = ChannelKey.xtream(stream)
                if (channels.putIfAbsent(key, LiveChannel(key, LiveChannel.Origin.Xtream(stream))) != null) continue
                sourceChannels += SourceChannel(key, stream.name, stream.number?.toString(), folderId ?: stream.categoryId.orEmpty())
            }
            return LoadedChannels(ChannelList(folders, sourceChannels), channels, isWhole = folderId == null)
        }
    }
}
