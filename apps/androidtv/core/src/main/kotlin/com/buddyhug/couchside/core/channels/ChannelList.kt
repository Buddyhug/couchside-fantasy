package com.buddyhug.couchside.core.channels

import com.buddyhug.couchside.core.m3u.M3UPlaylist
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamLiveStream

/** A folder of channels as a source lists it: an Xtream category or an M3U group. */
data class SourceFolder(
    /** The category's id, or the group's name ("" for a playlist's channels that have no group). */
    val id: String,
    val name: String,
)

/** A channel as a source lists it. */
data class SourceChannel(
    /**
     * The channel's key ([ChannelKey]), which stays the same for as long as
     * the source keeps the channel. Edits are saved by it.
     */
    val id: String,
    val name: String,
    /** The number the source gives it, such as 4 or 2.1. */
    val number: String? = null,
    /** The folder the source puts it in. */
    val folderId: String,
)

/**
 * A source's folders and channels as the source gives them. Where an id
 * repeats, the first with it is kept.
 */
class ChannelList(folders: List<SourceFolder>, channels: List<SourceChannel> = emptyList()) {
    /** The folders, in the source's order. */
    val folders: List<SourceFolder>

    /** The channels, in the source's order. A channel whose folder isn't in [folders] shows in none. */
    val channels: List<SourceChannel>

    private val folderPositions = HashMap<String, Int>()
    private val channelPositions = HashMap<String, Int>()
    private val positionsByFolder = HashMap<String, MutableList<Int>>()

    init {
        val keptFolders = mutableListOf<SourceFolder>()
        for (folder in folders) {
            if (folder.id in folderPositions) continue
            folderPositions[folder.id] = keptFolders.size
            keptFolders += folder
        }
        val keptChannels = mutableListOf<SourceChannel>()
        for (channel in channels) {
            if (channel.id in channelPositions) continue
            channelPositions[channel.id] = keptChannels.size
            positionsByFolder.getOrPut(channel.folderId) { mutableListOf() } += keptChannels.size
            keptChannels += channel
        }
        this.folders = keptFolders
        this.channels = keptChannels
    }

    /** The folder with this id, if the source lists it. */
    fun folder(id: String): SourceFolder? = folderPositions[id]?.let(folders::get)

    /** The channel with this key, if the source has it. */
    fun channel(id: String): SourceChannel? = channelPositions[id]?.let(channels::get)

    /** The channels the source puts in a folder, in order. */
    fun channels(inFolder: String): List<SourceChannel> = positionsByFolder[inFolder]?.map(channels::get) ?: emptyList()

    /** Where the channel with this key is in [channels]. */
    internal fun position(ofChannel: String): Int? = channelPositions[ofChannel]

    /** Where a folder's channels are in [channels], in order. */
    internal fun positions(inFolder: String): List<Int> = positionsByFolder[inFolder] ?: emptyList()

    companion object {
        /** An Xtream source's list: its live categories, and all its live streams keyed by stream id. */
        fun of(categories: List<XtreamCategory>, streams: List<XtreamLiveStream>) = ChannelList(
            folders = categories.map { SourceFolder(it.id, it.name) },
            channels = streams.map { stream ->
                SourceChannel(
                    id = ChannelKey.xtream(stream),
                    name = stream.name,
                    number = stream.number?.toString(),
                    folderId = stream.categoryId.orEmpty(),
                )
            },
        )

        /** An M3U source's list: its playlist's groups, and its channels keyed by their streams. */
        fun of(playlist: M3UPlaylist): ChannelList {
            val keys = ChannelKey.m3u(playlist.channels)
            return ChannelList(
                folders = playlist.groups.map { SourceFolder(it.id, it.name) },
                channels = keys.zip(playlist.channels) { key, channel ->
                    SourceChannel(key, channel.name, channel.number, channel.group.orEmpty())
                },
            )
        }
    }
}
