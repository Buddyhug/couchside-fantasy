package com.buddyhug.couchside.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import java.io.InputStream

/**
 * How the rows of a JSON list are read: the [fields] each one needs, and what they make, or null for a row to
 * leave out. [convert] gets a [Repeated] too, the same one for every row of a list.
 */
internal class RowFormat<T : Any>(private val fields: Array<String>, private val convert: (JsonObject, Repeated) -> T?) {
    /** The rows [input] has, as [JsonRows] reads them. */
    fun read(input: InputStream, beforeEach: () -> Unit = {}): List<T> {
        val repeated = Repeated()
        return JsonRows(input, fields).read(beforeEach) { convert(it, repeated) }
    }
}

/**
 * Reads the rows of a JSON list as they come off [input], keeping only [fields] of each one.
 *
 * A provider's list can hold tens of thousands of rows with a dozen or more fields, of which
 * Couchside uses a few. Making a tree of each row costs several times what its few fields do,
 * in time and in memory, and that shows on a TV box.
 */
internal class JsonRows(private val input: InputStream, private val fields: Array<String>) {
    private val names = Array(fields.size) { fields[it].toByteArray() }
    private val row = Row()

    private var buffer = ByteArray(BUFFER)

    /** The next byte to read in [buffer], and where what's in it ends. */
    private var at = 0
    private var end = 0

    /** Where the string read last is in [buffer], and whether it has escapes in it still. */
    private var textStart = 0
    private var textEnd = 0
    private var textEscaped = false

    /**
     * Every row, as [convert] makes of it. Rows it turns down are skipped, and so is anything that
     * isn't an object, so one malformed row doesn't cost the whole list. [convert] gets the same
     * object each time, filled again, so it keeps nothing of it. [beforeEach] runs before each row.
     *
     * Throws [SerializationException] when [input] isn't a JSON list.
     */
    fun <T : Any> read(beforeEach: () -> Unit = {}, convert: (JsonObject) -> T?): List<T> {
        skipBom()
        if (next() != '['.code) fail("a list")
        val kept = ArrayList<T>()
        val fieldsOfRow = JsonObject(row)
        if (peek() == ']'.code) {
            at += 1
        } else {
            while (true) {
                beforeEach()
                if (peek() == '{'.code) {
                    at += 1
                    readRow()
                    convert(fieldsOfRow)?.let(kept::add)
                } else {
                    skipValue()
                }
                when (next()) {
                    ','.code -> continue
                    ']'.code -> break
                    else -> fail("a comma or the end of the list")
                }
            }
        }
        if (next() != END) fail("nothing after the list")
        return kept
    }

    private fun readRow() {
        row.clear()
        eachField {
            val field = field()
            if (next() != ':'.code) fail("a colon")
            if (field < 0) skipValue() else row[field] = value(depth = 1)
        }
    }

    /** Runs [read] at each field's name in the object that has just begun, with its opening quote read. */
    private inline fun eachField(read: () -> Unit) {
        if (peek() == '}'.code) {
            at += 1
            return
        }
        while (true) {
            if (next() != '"'.code) fail("a field's name")
            read()
            when (next()) {
                ','.code -> continue
                '}'.code -> return
                else -> fail("a comma or the end of the object")
            }
        }
    }

    /** Which of [fields] the name being read is, or -1. */
    private fun field(): Int {
        readText()
        if (textEscaped) return fields.indexOf(text())
        val length = textEnd - textStart
        for (i in names.indices) {
            val name = names[i]
            if (name.size != length) continue
            var same = 0
            while (same < length && buffer[textStart + same] == name[same]) same += 1
            if (same == length) return i
        }
        return -1
    }

    /** The next value, as the element a tree of the whole row would have. */
    @OptIn(ExperimentalSerializationApi::class)
    private fun value(depth: Int): JsonElement {
        if (depth > DEEPEST) fail("fewer values inside each other")
        return when (next()) {
            '"'.code -> {
                readText()
                JsonPrimitive(text())
            }
            '{'.code -> {
                val inside = LinkedHashMap<String, JsonElement>()
                eachField {
                    readText()
                    val name = text()
                    if (next() != ':'.code) fail("a colon")
                    inside[name] = value(depth + 1)
                }
                JsonObject(inside)
            }
            '['.code -> {
                val inside = ArrayList<JsonElement>()
                if (peek() == ']'.code) {
                    at += 1
                } else {
                    while (true) {
                        inside += value(depth + 1)
                        when (next()) {
                            ','.code -> continue
                            ']'.code -> break
                            else -> fail("a comma or the end of the list")
                        }
                    }
                }
                JsonArray(inside)
            }
            END -> fail("a value")
            else -> {
                at -= 1
                readBare()
                val bare = text()
                if (bare == "null") JsonNull else JsonUnquotedLiteral(bare)
            }
        }
    }

    private fun skipValue() {
        var depth = 0
        do {
            when (next()) {
                '"'.code -> skipText()
                '{'.code, '['.code -> depth += 1
                '}'.code, ']'.code -> if (--depth < 0) fail("a value")
                ','.code, ':'.code -> if (depth == 0) fail("a value")
                END -> fail("a value")
                else -> {
                    at -= 1
                    readBare()
                }
            }
        } while (depth > 0)
    }

    /** Reads a string whose opening quote has just been read. */
    private fun readText() {
        textStart = at
        textEscaped = false
        while (!throughQuote()) {
            if (!more(keepFrom = textStart)) fail("the end of a string")
            textStart = 0
        }
        textEnd = at - 1
    }

    /** Goes past a string whose opening quote has just been read. */
    private fun skipText() {
        while (!throughQuote()) {
            // An escape can be cut in two, with what it escapes still to come.
            if (!more(keepFrom = minOf(at, end))) fail("the end of a string")
        }
    }

    /** Goes on to just past the closing quote. False when it isn't in the buffer yet. */
    private fun throughQuote(): Boolean {
        val bytes = buffer
        val last = end
        var i = at
        while (i < last) {
            when (bytes[i]) {
                QUOTE -> {
                    at = i + 1
                    return true
                }
                BACKSLASH -> {
                    textEscaped = true
                    // Past what it escapes too, which can be a quote.
                    i += 2
                }
                else -> i += 1
            }
        }
        at = i
        return false
    }

    /** Reads a value without quotes: a number, true, false or null. */
    private fun readBare() {
        textStart = at
        textEscaped = false
        while (true) {
            while (at < end) {
                when (buffer[at].toInt()) {
                    ','.code, ']'.code, '}'.code, ' '.code, '\n'.code, '\r'.code, '\t'.code -> {
                        textEnd = at
                        if (textEnd == textStart) fail("a value")
                        return
                    }
                    else -> at += 1
                }
            }
            if (!more(keepFrom = textStart)) fail("the end of the list")
            textStart = 0
        }
    }

    /** The string read last. */
    private fun text(): String {
        if (textEscaped) unescape()
        return String(buffer, textStart, textEnd - textStart, Charsets.UTF_8)
    }

    /** Writes what each escape stands for over it, in place: it's never longer than the escape. */
    private fun unescape() {
        var from = textStart
        var to = textStart
        while (from < textEnd) {
            val byte = buffer[from++]
            if (byte != BACKSLASH) {
                buffer[to++] = byte
                continue
            }
            when (val escaped = buffer[from++].toInt().toChar()) {
                '"', '\\', '/' -> buffer[to++] = escaped.code.toByte()
                'n' -> buffer[to++] = '\n'.code.toByte()
                't' -> buffer[to++] = '\t'.code.toByte()
                'r' -> buffer[to++] = '\r'.code.toByte()
                'b' -> buffer[to++] = '\b'.code.toByte()
                'f' -> buffer[to++] = 0x0C
                'u' -> {
                    var code = hex(from)
                    from += 4
                    if (code in 0xD800..0xDFFF) {
                        // Half of a pair: the other half has to follow.
                        val low = if (from + 6 <= textEnd && buffer[from] == BACKSLASH && buffer[from + 1] == 'u'.code.toByte()) hex(from + 2) else 0
                        if (code < 0xDC00 && low in 0xDC00..0xDFFF) {
                            code = 0x10000 + ((code - 0xD800) shl 10) + (low - 0xDC00)
                            from += 6
                        } else {
                            code = 0xFFFD
                        }
                    }
                    to = writeUtf8(code, to)
                }
                else -> fail("an escape")
            }
        }
        textEnd = to
        textEscaped = false
    }

    private fun hex(from: Int): Int {
        if (from + 4 > textEnd) fail("four hex digits")
        var code = 0
        for (i in from until from + 4) {
            val digit = Character.digit(buffer[i].toInt(), 16)
            if (digit < 0) fail("four hex digits")
            code = code * 16 + digit
        }
        return code
    }

    private fun writeUtf8(code: Int, at: Int): Int {
        var to = at
        when {
            code < 0x80 -> buffer[to++] = code.toByte()
            code < 0x800 -> {
                buffer[to++] = (0xC0 or (code shr 6)).toByte()
                buffer[to++] = (0x80 or (code and 0x3F)).toByte()
            }
            code < 0x10000 -> {
                buffer[to++] = (0xE0 or (code shr 12)).toByte()
                buffer[to++] = (0x80 or (code shr 6 and 0x3F)).toByte()
                buffer[to++] = (0x80 or (code and 0x3F)).toByte()
            }
            else -> {
                buffer[to++] = (0xF0 or (code shr 18)).toByte()
                buffer[to++] = (0x80 or (code shr 12 and 0x3F)).toByte()
                buffer[to++] = (0x80 or (code shr 6 and 0x3F)).toByte()
                buffer[to++] = (0x80 or (code and 0x3F)).toByte()
            }
        }
        return to
    }

    /** The next byte that isn't white space, or [END]. */
    private fun next(): Int {
        while (true) {
            while (at < end) {
                val byte = buffer[at++].toInt()
                if (byte != ' '.code && byte != '\n'.code && byte != '\r'.code && byte != '\t'.code) return byte and 0xFF
            }
            if (!more(keepFrom = at)) return END
        }
    }

    /** The same, without going past it. */
    private fun peek(): Int {
        val byte = next()
        if (byte != END) at -= 1
        return byte
    }

    /** Reads more of the input, keeping what's in the buffer from [keepFrom] on, which moves to its start. False at the end. */
    private fun more(keepFrom: Int): Boolean {
        if (keepFrom > 0) {
            System.arraycopy(buffer, keepFrom, buffer, 0, end - keepFrom)
            at -= keepFrom
            end -= keepFrom
        } else if (end == buffer.size) {
            buffer = buffer.copyOf(buffer.size * 2)
        }
        val read = input.read(buffer, end, buffer.size - end)
        if (read <= 0) return false
        end += read
        return true
    }

    /** Some servers start with a UTF-8 byte-order mark. */
    private fun skipBom() {
        while (end < 3) if (!more(keepFrom = 0)) break
        if (end >= 3 && buffer[0] == 0xEF.toByte() && buffer[1] == 0xBB.toByte() && buffer[2] == 0xBF.toByte()) at = 3
    }

    private fun fail(expected: String): Nothing = throw SerializationException("Expected $expected")

    /** The [fields] of the row being read. */
    private inner class Row : AbstractMap<String, JsonElement>() {
        private val kept = arrayOfNulls<JsonElement>(fields.size)

        fun clear() = kept.fill(null)

        operator fun set(field: Int, value: JsonElement) {
            kept[field] = value
        }

        override fun get(key: String): JsonElement? {
            val field = fields.indexOf(key)
            // Reading it as missing would hide that the list was never asked to keep it.
            check(field >= 0) { "$key isn't one of the fields asked for" }
            return kept[field]
        }

        override fun containsKey(key: String): Boolean = get(key) != null

        override val entries: Set<Map.Entry<String, JsonElement>>
            get() = fields.indices.mapNotNullTo(LinkedHashSet()) { i -> kept[i]?.let { java.util.AbstractMap.SimpleImmutableEntry(fields[i], it) } }
    }

    private companion object {
        const val BUFFER = 32 * 1024

        /** Far deeper than any row is. */
        const val DEEPEST = 64

        const val END = -1
        const val QUOTE = '"'.code.toByte()
        const val BACKSLASH = '\\'.code.toByte()
    }
}
