package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.lenientBool
import com.buddyhug.couchside.core.lenientDate
import com.buddyhug.couchside.core.lenientString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Base64

/** `get_short_epg`'s answer: `{"epg_listings": [...]}`. */
internal object XtreamShortEpg {
    private val nonDigits = Regex("[^0-9]+")

    /**
     * The listings as programs, in start order. Listings without a title or
     * usable times are dropped. Null when the answer isn't a guide at all.
     */
    fun programs(root: JsonElement): List<GuideProgram>? = read(root)?.map { it.first }

    /** The listings as shows that may be in the archive, from `get_simple_data_table`. */
    fun shows(root: JsonElement): List<CatchupShow>? =
        read(root)?.map { (program, listing) -> CatchupShow(program, listing.startText, listing.hasArchive) }

    private fun read(root: JsonElement): List<Pair<GuideProgram, Listing>>? {
        val listings = when (root) {
            // A channel without a guide comes back with an empty list, null,
            // false or no list at all.
            is JsonObject -> (root["epg_listings"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: emptyList()
            // Some panels send a bare list instead.
            is JsonArray -> root.filterIsInstance<JsonObject>()
            else -> return null
        }.map(::Listing)

        val texts = listings.flatMap { listOfNotNull(it.title, it.summary) }
        val encoded = GuideText.isBase64(texts)
        fun readable(raw: String?): String? {
            raw ?: return null
            val text = (if (encoded) GuideText.base64Decoded(raw) else null) ?: raw
            return text.trim().ifEmpty { null }
        }
        return listings
            .mapNotNull { listing ->
                val title = readable(listing.title) ?: return@mapNotNull null
                val start = listing.start ?: return@mapNotNull null
                val end = listing.end(start) ?: return@mapNotNull null
                if (end <= start) return@mapNotNull null
                GuideProgram(title, readable(listing.summary), start, end) to listing
            }
            .sortedBy { it.first.start }
    }

    /** One entry in `epg_listings`, as the server sends it. */
    private class Listing(json: JsonObject) {
        /** `title` and `description`, which may be base64 (see [GuideText]). */
        val title = json.lenientString("title")
        val summary = json.lenientString("description")

        /** `start_timestamp` and `stop_timestamp`, as Unix times. */
        val start = json.lenientDate("start_timestamp")
        val stop = json.lenientDate("stop_timestamp")

        /** `start` and `end`: wall-clock times in the server's time zone, such as "2026-12-13 13:00:00". */
        val startText = json.lenientString("start")
        val endText = json.lenientString("end")

        /** `has_archive`. A list that doesn't say is taken to have it: the channel's flag decides. */
        val hasArchive = json.lenientBool("has_archive") ?: true

        /**
         * When the program ends: `stop_timestamp`, or, from a panel that leaves
         * that out, `start` plus the gap between the `start` and `end` texts.
         */
        fun end(start: Instant): Instant? {
            stop?.let { return it }
            val from = startText?.let(::wallClock) ?: return null
            val to = endText?.let(::wallClock) ?: return null
            return start.plus(Duration.between(from, to))
        }
    }

    /**
     * Reads "2026-12-13 16:15:00" as if it were UTC. Only the gap between two
     * of these is used, so the server's real time zone doesn't matter.
     */
    fun wallClock(text: String): Instant? {
        val numbers = text.split(nonDigits).filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: return null }
        if (numbers.size < 5) return null
        return try {
            LocalDateTime.of(numbers[0], numbers[1], numbers[2], numbers[3], numbers[4], numbers.getOrElse(5) { 0 })
                .toInstant(ZoneOffset.UTC)
        } catch (e: DateTimeException) {
            null
        }
    }
}

/**
 * Xtream panels send guide titles and descriptions either as base64 or as
 * plain text, and don't say which.
 */
internal object GuideText {
    /**
     * Whether to read a whole answer's texts as base64: only if every one of
     * them decodes. Panels encode all of an answer or none of it, so a single
     * plain title (one with a space, say) means none are encoded, even though
     * a plain word such as "Kids" happens to be valid base64 too.
     */
    fun isBase64(texts: List<String>): Boolean = texts.isNotEmpty() && texts.all { base64Decoded(it) != null }

    /** [text] decoded from base64, or null unless it's well-formed base64 of readable UTF-8 text. */
    fun base64Decoded(text: String): String? {
        if (text.isEmpty() || text.length % 4 != 0) return null
        val padding = text.takeLastWhile { it == '=' }.length
        if (padding > 2) return null
        if (!text.dropLast(padding).all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '+' || it == '/' }) {
            return null
        }
        val bytes = try {
            Base64.getDecoder().decode(text)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val decoded = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (e: CharacterCodingException) {
            return null
        }
        return decoded.takeUnless { it.codePoints().anyMatch(::isUnreadable) }
    }

    /**
     * Control characters, apart from tabs and line breaks. Real titles and
     * descriptions don't have them; plain words misread as base64 often do.
     */
    private fun isUnreadable(codePoint: Int): Boolean =
        Character.getType(codePoint) == Character.CONTROL.toInt() && codePoint !in setOf(9, 10, 13)
}
