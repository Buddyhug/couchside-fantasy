package com.buddyhug.couchside.core.channels

/** A folder with the person's edits applied. */
data class EditedFolder(
    val id: String,
    /** The name to show: the one given in Couchside, or else the source's. */
    val name: String,
    /** The name the source gives it. */
    val sourceName: String,
    val isHidden: Boolean,
) {
    /** Whether it's renamed or hidden. */
    val isEdited: Boolean
        get() = name != sourceName || isHidden
}

/** A channel with the person's edits applied. */
data class EditedChannel(
    /** Its key ([ChannelKey]). */
    val id: String,
    /** The name to show: the one given in Couchside, or else the source's. */
    val name: String,
    /** The name the source gives it. */
    val sourceName: String,
    /** The number to show: the one given in Couchside, or else the source's. */
    val number: String?,
    /** The number the source gives it. */
    val sourceNumber: String?,
    /** The folder it shows in: the one it was moved to, or else the source's. */
    val folderId: String,
    /** The folder the source puts it in. */
    val sourceFolderId: String,
    val isHidden: Boolean,
    val isFavorite: Boolean,
    /** The guide picked for it by hand, if one was. */
    val guide: GuideChoice?,
) {
    /**
     * Whether anything about it differs from what the source gives, apart
     * from being a favorite and its place in a list.
     */
    val isEdited: Boolean
        get() = name != sourceName || number != sourceNumber || folderId != sourceFolderId || isHidden || guide != null
}

/**
 * A source's channel list with the person's edits applied: what Live TV
 * shows, and what the editor changes.
 */
class EditedChannelList(val list: ChannelList, val edits: ChannelEdits) {
    private val favoriteIds = edits.favorites.toSet()

    /** Every folder, hidden ones too, in the order to show them. */
    val folders: List<EditedFolder>
        get() {
            val ranks = ranks(edits.folderOrder)
            return list.folders.withIndex()
                .sortedWith(compareBy({ ranks[it.value.id] ?: Int.MAX_VALUE }, { it.index }))
                .map { editedFolder(it.value) }
        }

    /** The folders to browse: all but the hidden ones. */
    val shownFolders: List<EditedFolder>
        get() = folders.filter { !it.isHidden }

    /** The folder with this id, if the source lists it. */
    fun folder(id: String): EditedFolder? = list.folder(id)?.let(::editedFolder)

    /**
     * A folder's channels, hidden ones too, in the order to show them: the
     * folder's own order if it has one, then the channels the source puts
     * there that haven't moved out, then the ones moved in. None for a
     * folder the source doesn't list.
     */
    fun channels(inFolder: String): List<EditedChannel> {
        if (list.folder(inFolder) == null) return emptyList()
        val members = mutableListOf<Member>()
        for (position in list.positions(inFolder)) {
            if (currentFolderId(list.channels[position]) == inFolder) members += Member(position, movedIn = false)
        }
        for ((channelId, target) in edits.channelFolders) {
            if (target != inFolder) continue
            val position = list.position(channelId) ?: continue
            if (list.channels[position].folderId != inFolder) members += Member(position, movedIn = true)
        }
        val ranks = ranks(edits.channelOrders[inFolder].orEmpty())
        return members
            .sortedWith(
                compareBy<Member>({ ranks[list.channels[it.position].id] ?: Int.MAX_VALUE }, { it.movedIn }, { it.position }),
            )
            .map { editedChannel(list.channels[it.position]) }
    }

    /** A folder's channels to browse: all but the hidden ones. */
    fun shownChannels(inFolder: String): List<EditedChannel> = channels(inFolder).filter { !it.isHidden }

    /**
     * The favorites, hidden ones too, in their order. A favorite the source
     * no longer has is left out, and comes back if the source does.
     * Favorites show whether or not their folders are hidden.
     */
    val favorites: List<EditedChannel>
        get() = edits.favorites.distinct().mapNotNull { id -> list.channel(id)?.let(::editedChannel) }

    /** The favorites to browse: all but the hidden ones. */
    val shownFavorites: List<EditedChannel>
        get() = favorites.filter { !it.isHidden }

    /** The channel with this key, if the source has it. */
    fun channel(id: String): EditedChannel? = list.channel(id)?.let(::editedChannel)

    /**
     * The channel with this key, if Live TV shows it: it isn't hidden, and
     * it's a favorite or in a folder that isn't hidden.
     */
    fun shownChannel(id: String): EditedChannel? {
        val channel = channel(id) ?: return null
        if (channel.isHidden) return null
        return channel.takeIf { it.isFavorite || folder(it.folderId)?.isHidden == false }
    }

    /**
     * The folder a channel shows in: the one it was moved to, while the
     * source still lists that folder, or else the source's.
     */
    private fun currentFolderId(channel: SourceChannel): String {
        val moved = edits.channelFolders[channel.id]
        return if (moved != null && list.folder(moved) != null) moved else channel.folderId
    }

    private fun editedFolder(folder: SourceFolder) = EditedFolder(
        id = folder.id,
        name = edits.folderNames[folder.id] ?: folder.name,
        sourceName = folder.name,
        isHidden = folder.id in edits.hiddenFolders,
    )

    private fun editedChannel(channel: SourceChannel) = EditedChannel(
        id = channel.id,
        name = edits.channelNames[channel.id] ?: channel.name,
        sourceName = channel.name,
        number = edits.channelNumbers[channel.id] ?: channel.number,
        sourceNumber = channel.number,
        folderId = currentFolderId(channel),
        sourceFolderId = channel.folderId,
        isHidden = channel.id in edits.hiddenChannels,
        isFavorite = channel.id in favoriteIds,
        guide = edits.guides[channel.id],
    )

    /** A channel in a folder: where it is in the source's list, and whether it was moved in. */
    private class Member(val position: Int, val movedIn: Boolean)

    private companion object {
        /** Each id's place in an order, where it first appears. */
        fun ranks(ids: List<String>): Map<String, Int> {
            val ranks = HashMap<String, Int>()
            ids.forEachIndexed { index, id -> ranks.putIfAbsent(id, index) }
            return ranks
        }
    }
}
