package com.buddyhug.couchside.core.m3u

import com.buddyhug.couchside.core.httpUrl
import com.buddyhug.couchside.core.nonEmpty
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Objects

/**
 * One channel in an M3U playlist.
 *
 * Its stream URL can carry a login (some servers put one in it), so it
 * doesn't show up in [toString]. Don't log it either.
 */
class M3UChannel(
    /** Its place in the playlist, from 0. */
    val id: Int,
    val name: String,
    /** Where the channel plays from. */
    val url: String,
    /** `tvg-id`: the channel's id in the XMLTV guide. */
    val guideId: String? = null,
    /** `tvg-name`: the name the guide may know the channel by. */
    val guideName: String? = null,
    /** `tvg-logo`, when it's an http(s) URL. */
    val logoUrl: String? = null,
    /** `group-title`, or the `#EXTGRP` line before the channel. */
    val group: String? = null,
    /** `tvg-chno` or `channel-number`, such as 2.1. */
    val number: String? = null,
) {
    override fun toString() = "M3UChannel($id: $name)"

    override fun equals(other: Any?) = other is M3UChannel && id == other.id && name == other.name &&
        url == other.url && guideId == other.guideId && guideName == other.guideName &&
        logoUrl == other.logoUrl && group == other.group && number == other.number

    override fun hashCode() = Objects.hash(id, name, url, guideId, guideName, logoUrl, group, number)
}

/** A playlist's channels that share a `group-title`, in playlist order. */
data class M3UGroup(
    /** The group's name, or "" for the channels that have none. */
    val id: String,
    /** What to show for the group. */
    val name: String,
    val channels: List<M3UChannel>,
)

/** An M3U playlist, such as Channels DVR's `channels.m3u`. */
class M3UPlaylist(
    /** The channels with an http(s) stream, in playlist order. */
    val channels: List<M3UChannel>,
    /** The guide the playlist names in its header (`url-tvg` or `x-tvg-url`), if any. */
    val guideUrl: String?,
    /** Entries left out because their stream isn't an http(s) URL. */
    val skipped: Int,
) {
    /**
     * The channels by group, in the order each group first appears. Channels
     * without a group come last, as Other channels, or as All channels when
     * no channel has a group.
     */
    val groups: List<M3UGroup>
        get() {
            val members = LinkedHashMap<String, MutableList<M3UChannel>>()
            val ungrouped = mutableListOf<M3UChannel>()
            for (channel in channels) {
                val group = channel.group
                if (group == null) ungrouped += channel else members.getOrPut(group) { mutableListOf() } += channel
            }
            val groups = members.map { (name, list) -> M3UGroup(name, name, list) }.toMutableList()
            if (ungrouped.isNotEmpty()) {
                groups += M3UGroup("", if (groups.isEmpty()) "All channels" else "Other channels", ungrouped)
            }
            return groups
        }

    companion object {
        private val lineBreaks = Regex("[\\n\\r\\u000B\\u000C\\u0085\\u2028\\u2029]+")

        /**
         * Reads a playlist. Relative stream and logo addresses are resolved
         * against [baseUrl], the playlist's own address. Throws
         * [M3UException.NotAPlaylist] unless the text starts with `#EXTM3U` or
         * has `#EXTINF` entries.
         */
        fun parse(data: ByteArray, baseUrl: String? = null): M3UPlaylist {
            val base = baseUrl?.toHttpUrlOrNull()
            val lines = text(data).split(lineBreaks).map { it.trim() }.filter { it.isNotEmpty() }
            val first = lines.firstOrNull()
            if (first == null || !(first.startsWith("#EXTM3U") || lines.any { it.startsWith("#EXTINF") })) {
                throw M3UException.NotAPlaylist
            }

            val channels = mutableListOf<M3UChannel>()
            var guideUrl: String? = null
            var skipped = 0
            var entry: Pair<Map<String, String>, String?>? = null
            var extGroup: String? = null

            for (line in lines) {
                when {
                    line.startsWith("#EXTM3U") -> {
                        val header = M3UAttributes.parse(line.removePrefix("#EXTM3U")).first
                        guideUrl = guideUrl ?: headerGuideUrl(header)
                    }
                    line.startsWith("#EXTINF:") -> {
                        val (attributes, rest) = M3UAttributes.parse(droppingDuration(line.removePrefix("#EXTINF:")))
                        entry = attributes to nonEmpty(rest)
                    }
                    line.startsWith("#EXTGRP:") -> extGroup = nonEmpty(line.removePrefix("#EXTGRP:"))
                    // #EXTVLCOPT, #KODIPROP and comments.
                    line.startsWith("#") -> Unit
                    else -> {
                        val attributes = entry?.first ?: emptyMap()
                        val name = entry?.second
                        val group = nonEmpty(attributes["group-title"]) ?: extGroup
                        entry = null
                        extGroup = null
                        val url = httpUrl(line, base)
                        if (url == null) {
                            skipped += 1
                            continue
                        }
                        val guideName = nonEmpty(attributes["tvg-name"])
                        channels += M3UChannel(
                            id = channels.size,
                            name = name ?: guideName ?: "Channel ${channels.size + 1}",
                            url = url.toString(),
                            guideId = nonEmpty(attributes["tvg-id"]),
                            guideName = guideName,
                            logoUrl = attributes["tvg-logo"]?.let { httpUrl(it, base)?.toString() },
                            group = group,
                            number = nonEmpty(attributes["tvg-chno"]) ?: nonEmpty(attributes["channel-number"]),
                        )
                    }
                }
            }
            return M3UPlaylist(channels, guideUrl, skipped)
        }

        /** UTF-8, or Latin-1 for old playlists that aren't, without a byte-order mark. */
        private fun text(data: ByteArray): String {
            val text = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data))
                    .toString()
            } catch (e: CharacterCodingException) {
                String(data, Charsets.ISO_8859_1)
            }
            return text.removePrefix("﻿")
        }

        /** Skips `#EXTINF`'s duration, such as `-1`, up to the attributes or the comma. */
        private fun droppingDuration(text: String): String = text.dropWhile { it != ',' && !it.isWhitespace() }

        /** The first http(s) address in the header's guide attribute. Some playlists list several, separated by commas. */
        private fun headerGuideUrl(header: Map<String, String>): String? {
            for (key in listOf("url-tvg", "x-tvg-url", "tvg-url")) {
                val value = header[key] ?: continue
                for (part in value.split(',')) {
                    httpUrl(part)?.let { return it.toString() }
                }
            }
            return null
        }
    }
}

/** Reads `key="value"` attributes, as on `#EXTM3U` and `#EXTINF` lines. */
internal object M3UAttributes {
    /**
     * The attributes up to the first comma outside quotes, and the text after
     * that comma (the channel's name), if there is one. Keys are lowercased.
     * Values can be in double quotes, single quotes or bare, and quoted ones
     * can hold commas. The first of a repeated key wins.
     */
    fun parse(text: String): Pair<Map<String, String>, String?> {
        val attributes = HashMap<String, String>()
        var index = 0
        while (index < text.length) {
            val char = text[index]
            if (char == ',') return attributes to text.substring(index + 1)
            if (char.isWhitespace()) {
                index += 1
                continue
            }
            val keyStart = index
            while (index < text.length && text[index] != '=' && text[index] != ',' && !text[index].isWhitespace()) {
                index += 1
            }
            val key = text.substring(keyStart, index).lowercase()
            // A word with no value: skip it.
            if (index >= text.length || text[index] != '=') continue
            index += 1
            val value: String
            if (index < text.length && (text[index] == '"' || text[index] == '\'')) {
                val quote = text[index]
                index += 1
                val valueStart = index
                while (index < text.length && text[index] != quote) index += 1
                value = text.substring(valueStart, index)
                if (index < text.length) index += 1
            } else {
                val valueStart = index
                while (index < text.length && text[index] != ',' && !text[index].isWhitespace()) index += 1
                value = text.substring(valueStart, index)
            }
            if (key.isNotEmpty() && key !in attributes) attributes[key] = value
        }
        return attributes to null
    }
}
