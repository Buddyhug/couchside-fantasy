package com.buddyhug.couchside.core.channels

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A channel played lately: the source it's in, its key in the source's list
 * ([ChannelKey]), and the folder the source lists it in, so that a source
 * loaded a folder at a time can find it again without loading every channel.
 */
data class RecentChannel(val sourceId: String, val channelId: String, val folderId: String) {
    internal fun isSameChannel(other: RecentChannel) = sourceId == other.sourceId && channelId == other.channelId
}

/**
 * The channels played lately, the latest first, each once, at most [MAX] of
 * them. They're kept on the device as JSON ([toStorageBytes]), and hold no
 * login: only source ids, channel keys and folder ids, never a stream's
 * address.
 */
data class RecentChannels(val entries: List<RecentChannel> = emptyList()) {
    /** With [channel] played just now: first, and moved up when it was here already. */
    fun played(channel: RecentChannel): RecentChannels =
        RecentChannels((listOf(channel) + entries.filter { !it.isSameChannel(channel) }).take(MAX))

    /** Without one channel. */
    fun without(sourceId: String, channelId: String): RecentChannels =
        RecentChannels(entries.filter { it.sourceId != sourceId || it.channelId != channelId })

    /** Without a source's channels, as when the source is removed. */
    fun withoutSource(sourceId: String): RecentChannels = RecentChannels(entries.filter { it.sourceId != sourceId })

    /** Only the channels of these sources. */
    fun onlySources(sourceIds: Set<String>): RecentChannels = RecentChannels(entries.filter { it.sourceId in sourceIds })

    /** As they're kept on the device: `{"channels":[{"source":…,"channel":…,"folder":…}]}`. */
    fun toStorageBytes(): ByteArray {
        val channels = entries.map {
            JsonObject(mapOf("source" to JsonPrimitive(it.sourceId), "channel" to JsonPrimitive(it.channelId), "folder" to JsonPrimitive(it.folderId)))
        }
        return JsonObject(mapOf("channels" to JsonArray(channels))).toString().encodeToByteArray()
    }

    companion object {
        /** The most channels kept. */
        const val MAX = 10

        /**
         * The channels as they were kept ([toStorageBytes]), leaving out any
         * that can't be read, and any after the first [MAX] or seen already.
         * Throws IllegalArgumentException when they can't be read at all.
         */
        fun fromStorageBytes(bytes: ByteArray): RecentChannels {
            val root = Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
                ?: throw IllegalArgumentException("Not a JSON object")
            val channels = root["channels"] as? JsonArray ?: return RecentChannels()
            val entries = ArrayList<RecentChannel>()
            for (element in channels) {
                val fields = element as? JsonObject ?: continue
                fun text(name: String) = (fields[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val entry = RecentChannel(text("source") ?: continue, text("channel") ?: continue, text("folder") ?: continue)
                if (entries.none { it.isSameChannel(entry) }) entries += entry
                if (entries.size == MAX) break
            }
            return RecentChannels(entries)
        }
    }
}
