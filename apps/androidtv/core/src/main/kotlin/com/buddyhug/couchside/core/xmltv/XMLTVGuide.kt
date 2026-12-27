package com.buddyhug.couchside.core.xmltv

import com.buddyhug.couchside.core.TimeWindow
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.httpUrl
import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.nonEmpty
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xml.sax.Attributes
import org.xml.sax.EntityResolver
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import javax.xml.parsers.SAXParserFactory

/** A channel as an XMLTV guide lists it. */
data class XMLTVChannel(
    /** The id its programs refer to, such as `2.1` or `espn.us`. */
    val id: String,
    /** Its `display-name`s, in the guide's order. */
    val names: List<String>,
    /** Its icon, when it's an http(s) URL. */
    val iconUrl: String?,
)

/**
 * An XMLTV guide, such as Channels DVR's `/devices/ANY/guide/xmltv`: the
 * channels it lists and their programs.
 */
class XMLTVGuide private constructor(
    /** The channels, in the guide's order. */
    val channels: List<XMLTVChannel>,
    private val programsByChannel: Map<String, List<GuideProgram>>,
) {
    private val knownIds: Set<String>
    private val idsByLowercasedId: Map<String, String>
    private val idsByNameKey: Map<String, String>

    init {
        val ids = channels.map { it.id } + programsByChannel.keys.sorted()
        knownIds = ids.toSet()
        val byLowercased = HashMap<String, String>()
        for (id in ids) byLowercased.putIfAbsent(id.lowercase(), id)
        idsByLowercasedId = byLowercased

        // A name's whole key first, for every channel, so "Big Game Network"
        // keeps its own name even when an earlier "Big Game Network HD" could
        // also answer to it without the HD.
        val byNameKey = HashMap<String, String>()
        for (pass in 0..1) {
            for (channel in channels) {
                for (name in channel.names) {
                    val keys = MatchKey.keys(name)
                    if (pass < keys.size) byNameKey.putIfAbsent(keys[pass], channel.id)
                }
            }
        }
        idsByNameKey = byNameKey
    }

    /**
     * The guide's id for a playlist channel: its `tvg-id` as the guide has
     * it, then in any case, then by name (`tvg-name`, then the name shown),
     * ignoring case, spaces, punctuation and a trailing HD, SD, UHD or 4K.
     */
    fun channelId(channel: M3UChannel): String? {
        channel.guideId?.let { id ->
            if (id in knownIds) return id
            idsByLowercasedId[id.lowercase()]?.let { return it }
        }
        for (name in listOfNotNull(channel.guideName, channel.name)) {
            for (key in MatchKey.keys(name)) {
                idsByNameKey[key]?.let { return it }
            }
        }
        return null
    }

    /** A playlist channel's programs, in start order. Empty when the guide doesn't list the channel. */
    fun programs(channel: M3UChannel): List<GuideProgram> = channelId(channel)?.let(::programs) ?: emptyList()

    /** The guide ids that have programs. */
    val programIds: Set<String> get() = programsByChannel.keys

    /** The programs for a guide channel id, in start order. */
    fun programs(channelId: String): List<GuideProgram> = programsByChannel[channelId] ?: emptyList()

    companion object {
        /**
         * Reads a guide, keeping only the programs that overlap [window] (all
         * of them when it's null), so a guide for weeks ahead doesn't fill
         * memory. A gzip-compressed guide is uncompressed as it's read. A
         * guide cut off partway keeps what came before the break. Throws
         * [M3UException.NotAGuide] unless the data has a `<tv>` element.
         */
        fun parse(input: InputStream, window: TimeWindow? = null, titleFilter: ((String) -> Boolean)? = null): XMLTVGuide =
            readGuide(input, window, titleFilter, limit = null) {}

        /** A network refresh must finish cleanly before it can replace the last good guide. */
        suspend fun parseImport(
            input: InputStream,
            window: TimeWindow? = null,
            maxBytes: Long = GuideImport.XML_BYTES,
            titleFilter: ((String) -> Boolean)? = null,
        ): XMLTVGuide {
            val context = currentCoroutineContext()
            return readGuide(input, window, titleFilter, maxBytes) { context.ensureActive() }
        }

        private fun readGuide(
            input: InputStream,
            window: TimeWindow?,
            titleFilter: ((String) -> Boolean)?,
            limit: Long?,
            checkActive: () -> Unit,
        ): XMLTVGuide {
            checkActive()
            val reader = Reader(window, titleFilter, strict = limit != null)
            try {
                val buffered = BufferedInputStream(input)
                buffered.mark(2)
                val compressed = buffered.read() == 0x1F && buffered.read() == 0x8B
                buffered.reset()
                val source = if (compressed) GZIPInputStream(buffered) else buffered
                val factory = SAXParserFactory.newInstance().apply {
                    isNamespaceAware = false
                    isValidating = false
                }
                // Never fetch a DTD or an external entity.
                for (feature in listOf(
                    "http://xml.org/sax/features/external-general-entities",
                    "http://xml.org/sax/features/external-parameter-entities",
                    "http://apache.org/xml/features/nonvalidating/load-external-dtd",
                )) {
                    try {
                        factory.setFeature(feature, false)
                    } catch (e: Exception) {
                        // Not every parser knows every feature; the resolver below covers it.
                    }
                }
                val xml = factory.newSAXParser().xmlReader
                xml.contentHandler = reader
                // Throws on a fatal error instead of printing it.
                xml.errorHandler = reader
                xml.entityResolver = EntityResolver { _, _ -> InputSource(StringReader("")) }
                source.use {
                    val budget = limit?.let { bytes -> GuideImport.BudgetInput(source, bytes, checkActive) }
                    try {
                        xml.parse(InputSource(budget ?: source))
                        // Some readers accept EOFException from a missing gzip trailer as a normal end.
                        // Only a successful -1 from the decompressor proves that it checked the trailer.
                        if (budget != null && !budget.reachedEnd) throw M3UException.NotAGuide
                    } finally {
                        // Some SAX implementations turn an exception from read() into a syntax error.
                        checkActive()
                        budget?.checkLimit()
                    }
                }
            } catch (e: SAXException) {
                checkActive()
                if (limit != null) throw M3UException.NotAGuide
            } catch (e: IOException) {
                checkActive()
                if (limit != null) throw M3UException.NotAGuide
            }
            checkActive()
            if (!reader.sawTv || (limit != null && reader.channels.isEmpty() && reader.programs.isEmpty())) {
                throw M3UException.NotAGuide
            }

            val programsByChannel = HashMap<String, List<GuideProgram>>()
            for ((id, pending) in reader.programs) {
                checkActive()
                val programs = finished(pending, window)
                if (programs.isNotEmpty()) programsByChannel[id] = programs
            }
            return XMLTVGuide(reader.channels, programsByChannel)
        }

        fun parse(data: ByteArray, window: TimeWindow? = null): XMLTVGuide = parse(ByteArrayInputStream(data), window)

        /**
         * One channel's programs, sorted, with a missing stop time taken from
         * the next program's start, and trimmed to the window.
         */
        private fun finished(pending: Reader.ChannelPrograms, window: TimeWindow?): List<GuideProgram> {
            val sorted = pending.kept.sortedBy { it.start }
            val programs = mutableListOf<GuideProgram>()
            for ((index, program) in sorted.withIndex()) {
                val title = program.title ?: continue
                val end = program.stop ?: pending.endOfOpenProgram(program, sorted, index) ?: continue
                if (end <= program.start) continue
                if (window != null && !(end > window.start && program.start < window.end)) continue
                programs += GuideProgram(title, program.summary, program.start, end)
            }
            return programs
        }
    }

    /** Collects channels and programs as the SAX parser reads a guide. */
    private class Reader(
        private val window: TimeWindow?,
        private val titleFilter: ((String) -> Boolean)?,
        private val strict: Boolean,
    ) : DefaultHandler() {
        class Program(val start: Instant, var stop: Instant?) {
            var title: String? = null
            var summary: String? = null
        }

        /** One channel's programs in the window, and what's known of the ones left out. */
        class ChannelPrograms {
            val kept = mutableListOf<Program>()

            /** With a filter, a kept program still waiting for the next start to say when it ends. */
            var open: Program? = null

            /** The latest start among programs left out for ending before the window. */
            var lastStartBefore: Instant? = null

            /** The earliest start among programs left out for starting after it. */
            var firstStartAfter: Instant? = null

            /**
             * When a program without a stop time ends: when the next one
             * starts. Null when a program left out for ending before the
             * window starts after it, since it ended before the window too.
             */
            fun endOfOpenProgram(program: Program, sorted: List<Program>, index: Int): Instant? {
                lastStartBefore?.let { if (it > program.start) return null }
                for (next in index + 1 until sorted.size) {
                    if (sorted[next].start > program.start) return sorted[next].start
                }
                return firstStartAfter
            }
        }

        private class OpenChannel(val id: String) {
            val names = mutableListOf<String>()
            var icon: String? = null
        }

        var sawTv = false
        val channels = mutableListOf<XMLTVChannel>()
        val programs = HashMap<String, ChannelPrograms>()

        private var channel: OpenChannel? = null
        private var program: Pair<String, Program>? = null
        private var text: StringBuilder? = null

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val element = elementName(localName, qName)
            if (strict && !sawTv && element != "tv") throw M3UException.NotAGuide
            when (element) {
                "tv" -> sawTv = true
                "channel" -> nonEmpty(attributes.getValue("id"))?.let { channel = OpenChannel(it) }
                "display-name" -> if (channel != null) text = StringBuilder()
                "icon" -> {
                    val open = channel
                    if (open != null && program == null && open.icon == null) {
                        open.icon = attributes.getValue("src")?.let { httpUrl(it)?.toString() }
                    }
                }
                "programme" -> {
                    val id = nonEmpty(attributes.getValue("channel")) ?: return
                    val start = attributes.getValue("start")?.let(XMLTVTime::date) ?: return
                    val stop = attributes.getValue("stop")?.let(XMLTVTime::date)
                    program = id to Program(start, stop)
                }
                "title", "desc" -> if (program != null) text = StringBuilder()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            val field = text ?: return
            // A single unfinished title or description must not grow to the whole import budget.
            if (strict && field.length + length > 64 * 1024) throw M3UException.NotAGuide
            field.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            when (elementName(localName, qName)) {
                "display-name" -> {
                    nonEmpty(text)?.let { channel?.names?.add(it) }
                    text = null
                }
                "channel" -> {
                    channel?.let { channels += XMLTVChannel(it.id, it.names.toList(), it.icon) }
                    channel = null
                }
                "title" -> {
                    // The first title wins, when a guide gives one in several languages.
                    program?.second?.let { if (it.title == null) it.title = nonEmpty(text) }
                    text = null
                }
                "desc" -> {
                    program?.second?.let { if (it.summary == null) it.summary = nonEmpty(text) }
                    text = null
                }
                "programme" -> {
                    program?.let { (id, value) -> add(id, value) }
                    program = null
                }
            }
        }

        private fun elementName(localName: String?, qName: String?): String =
            qName?.takeIf { it.isNotEmpty() } ?: localName.orEmpty()

        /**
         * Keeps a program that might fall in the window. One without a stop
         * time is kept until its end is known, if it starts before the window
         * ends. Of the rest, only their starts matter, for working out when
         * programs without a stop time end.
         */
        private fun add(id: String, program: Program) {
            val channel = programs.getOrPut(id) { ChannelPrograms() }
            val filter = titleFilter
            if (filter != null) {
                // The programs left out still say when an open one before them ends.
                channel.open?.let { if (program.start > it.start) { it.stop = program.start; channel.open = null } }
                val title = program.title
                if (title == null || !filter(title)) return
                if (program.stop == null) channel.open = program
            }
            val window = window
            val stop = program.stop
            when {
                window == null -> channel.kept += program
                program.start >= window.end ->
                    channel.firstStartAfter = channel.firstStartAfter?.let { minOf(it, program.start) } ?: program.start
                stop != null && stop <= window.start ->
                    channel.lastStartBefore = channel.lastStartBefore?.let { maxOf(it, program.start) } ?: program.start
                else -> channel.kept += program
            }
        }
    }
}

/** Names cut down for matching a playlist's channels to a guide's. */
internal object MatchKey {
    private val qualityWords = setOf("hd", "fhd", "uhd", "sd", "4k")
    private val separators = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /**
     * The keys a name answers to: its letters and digits in lowercase, then
     * the same without a last word such as HD. "ESPN HD" gives espnhd and
     * espn; "WSD" gives only wsd.
     */
    fun keys(name: String): List<String> {
        val words = name.lowercase().split(separators).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val keys = mutableListOf(words.joinToString(""))
        if (words.size > 1 && words.last() in qualityWords) keys += words.dropLast(1).joinToString("")
        return keys
    }
}

/**
 * XMLTV's times, such as `20261213180000 +0000`. Seconds and the zone are
 * optional; with no zone, the time is UTC.
 */
internal object XMLTVTime {
    fun date(text: String): Instant? {
        var index = 0
        fun number(count: Int): Int? {
            if (index + count > text.length) return null
            var value = 0
            for (char in text.substring(index, index + count)) {
                if (char !in '0'..'9') return null
                value = value * 10 + (char - '0')
            }
            index += count
            return value
        }
        val year = number(4) ?: return null
        val month = number(2) ?: return null
        val day = number(2) ?: return null
        val hour = number(2) ?: return null
        val minute = number(2) ?: return null
        if (month !in 1..12 || day !in 1..31 || hour >= 24 || minute >= 60) return null
        var second = 0
        if (index + 2 <= text.length && text[index] in '0'..'9' && text[index + 1] in '0'..'9') {
            second = number(2) ?: 0
        }
        if (second > 60) return null
        val days = daysFromCivil(year, month, day)
        val wallClock = days * 86_400L + hour * 3_600 + minute * 60 + second
        val offset = zoneOffset(text.substring(index), Instant.ofEpochSecond(wallClock)) ?: return null
        return Instant.ofEpochSecond(wallClock - offset)
    }

    /**
     * Seconds east of UTC for `+0100`, `-05:00`, `+01`, `Z`, `UTC`, `GMT` or
     * nothing. Other names are looked up as zone abbreviations, such as EST,
     * at about [around]; an unknown one counts as UTC. Null when the text is
     * malformed.
     */
    fun zoneOffset(text: String, around: Instant = Instant.EPOCH): Int? {
        val zone = text.trim()
        if (zone.isEmpty() || zone.uppercase() in setOf("Z", "UTC", "GMT")) return 0
        val sign = zone.first()
        if (sign != '+' && sign != '-') {
            if (!zone.all { it in 'A'..'Z' || it in 'a'..'z' }) return null
            return try {
                ZoneId.of(zone.uppercase(), ZoneId.SHORT_IDS).rules.getOffset(around).totalSeconds
            } catch (e: DateTimeException) {
                0
            }
        }
        val digits = zone.drop(1).filter { it != ':' }
        if ((digits.length != 2 && digits.length != 4) || !digits.all { it in '0'..'9' }) return null
        val hours = digits.substring(0, 2).toInt()
        val minutes = if (digits.length == 4) digits.substring(2, 4).toInt() else 0
        if (hours > 14 || minutes >= 60) return null
        val total = hours * 3_600 + minutes * 60
        return if (sign == '-') -total else total
    }

    /**
     * Days from 1970-01-01 to a date in the proleptic Gregorian calendar
     * (Howard Hinnant's days_from_civil).
     */
    fun daysFromCivil(year: Int, month: Int, day: Int): Long {
        val y = (if (month <= 2) year - 1 else year).toLong()
        val era = (if (y >= 0) y else y - 399) / 400
        val yearOfEra = y - era * 400
        val shiftedMonth = if (month > 2) month - 3 else month + 9
        val dayOfYear = (153 * shiftedMonth + 2) / 5 + day - 1
        val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
        return era * 146_097 + dayOfEra - 719_468
    }
}
