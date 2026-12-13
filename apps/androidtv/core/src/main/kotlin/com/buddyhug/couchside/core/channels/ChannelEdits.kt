package com.buddyhug.couchside.core.channels

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.text.BreakIterator

/**
 * What the person changed about a source's channels in Couchside: folders
 * and channels hidden, renamed, renumbered, reordered or moved, favorites,
 * and guides picked by hand. They're saved on the Shield by the keys in
 * [ChannelList], so they apply again each time the source's list loads.
 * Edits for folders and channels the source drops are kept, in case they
 * come back. [EditedChannelList] applies them.
 *
 * Edits never change in place: each change gives a changed copy.
 */
data class ChannelEdits(
    val hiddenFolders: Set<String> = emptySet(),
    val hiddenChannels: Set<String> = emptySet(),
    /** Folder names given in Couchside, by folder id. */
    val folderNames: Map<String, String> = emptyMap(),
    /** Channel names given in Couchside, by channel key. */
    val channelNames: Map<String, String> = emptyMap(),
    /** Channel numbers given in Couchside, by channel key. */
    val channelNumbers: Map<String, String> = emptyMap(),
    /** The folders' order. Folders it leaves out follow, in the source's order. */
    val folderOrder: List<String> = emptyList(),
    /** Each folder's order for its channels, by folder id. */
    val channelOrders: Map<String, List<String>> = emptyMap(),
    /** The folder each moved channel is in now, by channel key. */
    val channelFolders: Map<String, String> = emptyMap(),
    /** The favorite channels' keys, in order. */
    val favorites: List<String> = emptyList(),
    /** Guides picked by hand, by channel key. */
    val guides: Map<String, GuideChoice> = emptyMap(),
) {
    /** True when nothing has been changed. */
    val isEmpty: Boolean
        get() = this == NONE

    /** Hides a folder, or shows it again. */
    fun withFolderHidden(id: String, hidden: Boolean): ChannelEdits =
        copy(hiddenFolders = if (hidden) hiddenFolders + id else hiddenFolders - id)

    /** Hides these folders. */
    fun withFoldersHidden(ids: Collection<String>): ChannelEdits = copy(hiddenFolders = hiddenFolders + ids)

    /** Shows every folder again. */
    fun withAllFoldersShown(): ChannelEdits = copy(hiddenFolders = emptySet())

    /** Names a folder. An empty name, or the source's own, goes back to the source's. */
    fun withFolderName(folder: EditedFolder, name: String): ChannelEdits =
        copy(folderNames = folderNames.with(folder.id, customName(name, folder.sourceName)))

    /** Puts the folders in this order. Ones it leaves out follow, in the source's order. */
    fun withFolderOrder(ids: List<String>): ChannelEdits = copy(folderOrder = ids.distinct())

    /**
     * Undoes a folder's changes: its name, whether it's hidden, and its
     * channels' order. Its channels keep their own changes.
     */
    fun withFolderReset(folder: EditedFolder): ChannelEdits = copy(
        hiddenFolders = hiddenFolders - folder.id,
        folderNames = folderNames - folder.id,
        channelOrders = channelOrders - folder.id,
    )

    /** Hides a channel, or shows it again. */
    fun withChannelHidden(id: String, hidden: Boolean): ChannelEdits =
        copy(hiddenChannels = if (hidden) hiddenChannels + id else hiddenChannels - id)

    /** Hides these channels. */
    fun withChannelsHidden(ids: Collection<String>): ChannelEdits = copy(hiddenChannels = hiddenChannels + ids)

    /** Shows these channels again. */
    fun withChannelsShown(ids: Collection<String>): ChannelEdits = copy(hiddenChannels = hiddenChannels - ids.toSet())

    /** Names a channel. An empty name, or the source's own, goes back to the source's. */
    fun withChannelName(channel: EditedChannel, name: String): ChannelEdits =
        copy(channelNames = channelNames.with(channel.id, customName(name, channel.sourceName)))

    /**
     * Gives a channel a number: up to nine digits, with one dot at most,
     * such as 4 or 2.1. An empty number, or the source's own, goes back to
     * the source's. Throws [ChannelEditException.InvalidNumber] for anything
     * else.
     */
    fun withChannelNumber(channel: EditedChannel, number: String): ChannelEdits {
        val trimmed = number.trim()
        if (trimmed.isEmpty() || trimmed == channel.sourceNumber) return copy(channelNumbers = channelNumbers - channel.id)
        if (!isValidNumber(trimmed)) throw ChannelEditException.InvalidNumber
        return copy(channelNumbers = channelNumbers + (channel.id to trimmed))
    }

    /**
     * Numbers channels in their order, counting up from [start]. Throws
     * [ChannelEditException.InvalidNumber] if a number would be negative or
     * over nine digits.
     */
    fun withChannelsNumbered(channels: List<EditedChannel>, start: Int): ChannelEdits {
        if (start < 0 || start > MAX_NUMBER - maxOf(channels.size - 1, 0)) throw ChannelEditException.InvalidNumber
        return channels.foldIndexed(this) { offset, edits, channel -> edits.withChannelNumber(channel, (start + offset).toString()) }
    }

    /** Moves a channel to another folder. Moving it back to the source's folder undoes the move. */
    fun withChannelMoved(channel: EditedChannel, folderId: String): ChannelEdits =
        copy(channelFolders = channelFolders.with(channel.id, folderId.takeIf { it != channel.sourceFolderId }))

    /**
     * Puts a folder's channels in this order. Ones it leaves out follow: the
     * source's in its order, then the ones moved in.
     */
    fun withChannelOrder(ids: List<String>, folderId: String): ChannelEdits =
        copy(channelOrders = channelOrders.with(folderId, ids.distinct().takeIf { it.isNotEmpty() }))

    /** Makes a channel a favorite, last in the list, or stops it being one. */
    fun withFavorite(id: String, favorite: Boolean): ChannelEdits = when {
        !favorite -> copy(favorites = favorites.filter { it != id })
        id in favorites -> this
        else -> copy(favorites = favorites + id)
    }

    /**
     * Puts the favorites in this order. Favorites it leaves out, such as
     * ones the source has dropped for now, follow.
     */
    fun withFavoriteOrder(ids: List<String>): ChannelEdits {
        val current = favorites.toSet()
        val ordered = ids.filter { it in current }.distinct()
        val placed = ordered.toSet()
        return copy(favorites = ordered + favorites.filter { it !in placed })
    }

    /** Picks the guide to show for a channel, or null for the source's own. */
    fun withGuide(choice: GuideChoice?, id: String): ChannelEdits = copy(guides = guides.with(id, choice))

    /**
     * Undoes a channel's changes: its name, number, folder, guide and
     * whether it's hidden. It stays a favorite if it is one.
     */
    fun withChannelReset(channel: EditedChannel): ChannelEdits = copy(
        hiddenChannels = hiddenChannels - channel.id,
        channelNames = channelNames - channel.id,
        channelNumbers = channelNumbers - channel.id,
        channelFolders = channelFolders - channel.id,
        guides = guides - channel.id,
    )

    /**
     * The edits as they're kept on the device: JSON with its keys sorted,
     * leaving out what's unchanged so a source with few edits takes little
     * room, as the Apple TV keeps them. Throws [ChannelEditException.TooLarge]
     * past [STORAGE_LIMIT].
     */
    fun toStorageBytes(): ByteArray {
        val fields = sortedMapOf<String, JsonElement>()
        if (hiddenFolders.isNotEmpty()) fields["hiddenFolders"] = strings(hiddenFolders.sorted())
        if (hiddenChannels.isNotEmpty()) fields["hiddenChannels"] = strings(hiddenChannels.sorted())
        if (folderNames.isNotEmpty()) fields["folderNames"] = obj(folderNames.mapValues { JsonPrimitive(it.value) })
        if (channelNames.isNotEmpty()) fields["channelNames"] = obj(channelNames.mapValues { JsonPrimitive(it.value) })
        if (channelNumbers.isNotEmpty()) fields["channelNumbers"] = obj(channelNumbers.mapValues { JsonPrimitive(it.value) })
        if (folderOrder.isNotEmpty()) fields["folderOrder"] = strings(folderOrder)
        if (channelOrders.isNotEmpty()) fields["channelOrders"] = obj(channelOrders.mapValues { strings(it.value) })
        if (channelFolders.isNotEmpty()) fields["channelFolders"] = obj(channelFolders.mapValues { JsonPrimitive(it.value) })
        if (favorites.isNotEmpty()) fields["favorites"] = strings(favorites)
        if (guides.isNotEmpty()) fields["guides"] = obj(guides.mapValues { it.value.toJson() })
        val bytes = JsonObject(fields).toString().encodeToByteArray()
        if (bytes.size > STORAGE_LIMIT) throw ChannelEditException.TooLarge
        return bytes
    }

    companion object {
        /** No edits. */
        val NONE = ChannelEdits()

        /** The longest name kept. Longer ones are cut. */
        const val MAX_NAME_LENGTH = 60

        /** The highest channel number, nine digits. */
        const val MAX_NUMBER = 999_999_999

        /** The most room one source's edits may take, as on the Apple TV. */
        const val STORAGE_LIMIT = 256 * 1024

        /**
         * Edits as they were kept on the device ([toStorageBytes]), with
         * anything missing taken as unchanged, so edits saved before a field
         * existed still read. A guide picked in a way this version doesn't
         * know is left out. Throws IllegalArgumentException when they can't
         * be read.
         */
        fun fromStorageBytes(bytes: ByteArray): ChannelEdits {
            val root = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
                ?: throw IllegalArgumentException("Not a JSON object")
            fun strings(name: String): List<String> = root[name]?.jsonArray?.map(::string) ?: emptyList()
            fun stringMap(name: String): Map<String, String> = root[name]?.jsonObject?.mapValues { string(it.value) } ?: emptyMap()
            return ChannelEdits(
                hiddenFolders = strings("hiddenFolders").toSet(),
                hiddenChannels = strings("hiddenChannels").toSet(),
                folderNames = stringMap("folderNames"),
                channelNames = stringMap("channelNames"),
                channelNumbers = stringMap("channelNumbers"),
                folderOrder = strings("folderOrder"),
                channelOrders = root["channelOrders"]?.jsonObject
                    ?.mapValues { (_, order) -> order.jsonArray.map(::string) } ?: emptyMap(),
                channelFolders = stringMap("channelFolders"),
                favorites = strings("favorites"),
                guides = root["guides"]?.jsonObject
                    ?.mapNotNull { (id, choice) -> GuideChoice.fromJson(choice)?.let { id to it } }
                    ?.toMap() ?: emptyMap(),
            )
        }

        /** A name to keep, trimmed and cut to [MAX_NAME_LENGTH], or null when it's empty or the source's own. */
        internal fun customName(name: String, sourceName: String): String? {
            val trimmed = name.trim().takeCharacters(MAX_NAME_LENGTH)
            return trimmed.takeIf { it.isNotEmpty() && it != sourceName.trim() }
        }

        /** Up to nine digits, with one dot at most between digits. */
        internal fun isValidNumber(text: String): Boolean {
            val parts = text.split(".")
            return text.length <= 9 && parts.size in 1..2 && parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }
        }

        private fun strings(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

        private fun obj(values: Map<String, JsonElement>) = JsonObject(values.toSortedMap())

        /** A JSON string's text. Throws IllegalArgumentException for anything else. */
        private fun string(element: JsonElement): String {
            val primitive = element as? JsonPrimitive
            require(primitive != null && primitive.isString) { "Not a string" }
            return primitive.content
        }

        /**
         * The text cut to [count] characters as people see them, which is how
         * the Apple TV counts, so a flag or an emoji with a skin tone is
         * never split.
         */
        private fun String.takeCharacters(count: Int): String {
            val characters = BreakIterator.getCharacterInstance()
            characters.setText(this)
            var end = 0
            repeat(count) {
                val next = characters.next()
                if (next == BreakIterator.DONE) return this
                end = next
            }
            return substring(0, end)
        }

        /** The map with [key] set to [value], or without it when [value] is null. */
        private fun <K, V : Any> Map<K, V>.with(key: K, value: V?): Map<K, V> = if (value == null) this - key else this + (key to value)
    }
}

/** The guide to show for a channel in place of the one its source matches. */
sealed interface GuideChoice {
    /**
     * Another channel's guide in the same source, by its key. For Xtream
     * sources, which give each channel a guide of its own.
     */
    data class Channel(val id: String) : GuideChoice

    /** A channel in the source's XMLTV guide, by its id there. For M3U sources. */
    data class GuideChannel(val id: String) : GuideChoice

    /** No guide: the source's match is wrong, and there's no right one. */
    data object NoGuide : GuideChoice

    /** As the Apple TV writes it: `{"channel":{"id":…}}`, `{"guideChannel":{"id":…}}` or `{"noGuide":{}}`. */
    fun toJson(): JsonObject = when (this) {
        is Channel -> JsonObject(mapOf("channel" to JsonObject(mapOf("id" to JsonPrimitive(id)))))
        is GuideChannel -> JsonObject(mapOf("guideChannel" to JsonObject(mapOf("id" to JsonPrimitive(id)))))
        NoGuide -> JsonObject(mapOf("noGuide" to JsonObject(emptyMap())))
    }

    companion object {
        /** A choice as [toJson] writes it, or null for one this version doesn't know. */
        fun fromJson(element: JsonElement): GuideChoice? {
            val choice = element as? JsonObject ?: return null
            fun id(name: String): String? = ((choice[name] as? JsonObject)?.get("id") as? JsonPrimitive)?.takeIf { it.isString }?.content
            return when {
                "noGuide" in choice -> NoGuide
                "channel" in choice -> id("channel")?.let(::Channel)
                "guideChannel" in choice -> id("guideChannel")?.let(::GuideChannel)
                else -> null
            }
        }
    }
}

/** Why an edit couldn't be made. The messages are written for the person at the TV. */
sealed class ChannelEditException(message: String) : Exception(message) {
    /** A channel number has to be up to nine digits, with one dot at most. */
    data object InvalidNumber : ChannelEditException(
        "A channel number is up to nine digits, with one dot at most, such as 4 or 2.1.",
    )

    /** The edits would take more room than Couchside keeps for one source. */
    data object TooLarge : ChannelEditException(
        "That's more changes than Couchside keeps for one source. Hide whole folders rather than their channels " +
            "one by one, or undo changes you don't need.",
    )
}

/**
 * The list with [element] moved [by] places later, or earlier when it's
 * negative, stopping at either end. Unchanged when it isn't there.
 */
fun <T> List<T>.moving(element: T, by: Int): List<T> {
    val from = indexOf(element)
    if (from < 0) return this
    val moved = toMutableList()
    moved.removeAt(from)
    moved.add((from + by).coerceIn(0, moved.size), element)
    return moved
}
