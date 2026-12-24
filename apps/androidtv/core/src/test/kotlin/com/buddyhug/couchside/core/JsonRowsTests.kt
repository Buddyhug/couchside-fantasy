package com.buddyhug.couchside.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.InputStream
import kotlin.random.Random

class JsonRowsTest {
    private val fields = arrayOf("id", "name", "icon", "extra")

    /** The kept fields of each row, taken out of the row, which is filled again for the next. */
    private fun rows(json: ByteArray, chunk: Int = Int.MAX_VALUE): List<Map<String, JsonElement>> =
        JsonRows(Chunked(json, chunk), fields).read { row -> fields.mapNotNull { name -> row[name]?.let { name to it } }.toMap() }

    private fun rows(json: String, chunk: Int = Int.MAX_VALUE) = rows(json.toByteArray(), chunk)

    /** The same, from a tree of the whole list. */
    private fun fromTree(json: String): List<Map<String, JsonElement>> =
        (Json.parseToJsonElement(json) as JsonArray).filterIsInstance<JsonObject>()
            .map { row -> fields.mapNotNull { name -> row[name]?.let { name to it } }.toMap() }

    /** Gives at most [chunk] bytes at a time, as a slow connection does. */
    private class Chunked(private val bytes: ByteArray, private val chunk: Int) : InputStream() {
        private var at = 0

        override fun read(): Int = if (at == bytes.size) -1 else bytes[at++].toInt() and 0xFF

        override fun read(into: ByteArray, from: Int, length: Int): Int {
            if (at == bytes.size) return -1
            val count = minOf(length, chunk, bytes.size - at)
            bytes.copyInto(into, from, at, at + count)
            at += count
            return count
        }
    }

    @Test
    fun `keeps the fields asked for and skips the others, whatever they hold`() {
        val json = """[
            {"num": 1, "id": "7", "junk": {"id": "no", "deep": [[{"a": "]}"}], "\"}"]}, "name": "One"},
            {"id": 8, "name": null, "icon": true, "more": [], "none": {}, "extra": ["a", {"b": 1.50}, null]}
        ]"""
        assertEquals(fromTree(json), rows(json))
        assertEquals("""{"id":"7","name":"One"}""", JsonObject(rows(json)[0]).toString())
        assertEquals("""{"id":8,"name":null,"icon":true,"extra":["a",{"b":1.50},null]}""", JsonObject(rows(json)[1]).toString())
    }

    @Test
    fun `escapes, as PHP writes them`() {
        val json = """[{"name":"Ca\u00f1\u00f3n \"HD\" \\ \ud83c\udfc8 \t\n\r\b\f","icon":"http:\/\/logos.example.com\/a.png","na\u006de":"last one wins"}]"""
        assertEquals(fromTree(json), rows(json))
        assertEquals("http://logos.example.com/a.png", (rows(json)[0]["icon"] as kotlinx.serialization.json.JsonPrimitive).content)
        // Half of a pair stands for nothing.
        assertEquals("\"a\uFFFDb\"", rows("""[{"name":"a\ud83cb"}]""")[0]["name"].toString())
    }

    @Test
    fun `rows that aren't objects are skipped, and an empty list has none`() {
        assertEquals(1, rows("""[1, "two", null, [3], {"id": 4}, true]""").size)
        assertEquals(emptyList<Any>(), rows("[]"))
        assertEquals(emptyList<Any>(), rows(" \r\n[ \t ] \n"))
        assertEquals(listOf(emptyMap<String, JsonElement>()), rows("[{}]"))
    }

    @Test
    fun `a byte-order mark at the start is passed over`() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        for (chunk in 1..4) assertEquals(1, rows(bom + """[{"id":1}]""".toByteArray(), chunk).size)
    }

    @Test
    fun `anything but a whole list fails`() {
        val broken = listOf(
            "", " ", "null", "{}", """{"user_info":{"auth":0}}""", "<html></html>", "[", "[{", """[{"id"""", """[{"id":""", """[{"id":1""",
            """[{"id":1}""", """[{"id":1},]""", """[{"id":1}{"id":2}]""", """[{"id" 1}]""", """[{"id":}]""", """[{id:1}]""", """[{"id":1,}]""",
            """[{"other":}]""", """[{"other":[1}]""", """[{"name":"never ends}]""", """[{"name":"\x"}]""", """[{"name":"\u12"}]""", """[{"name":"\u12zz"}]""",
            """[{"id":1}] and more""", "[,]", """[{"extra":[1,]}]""", """[{"extra":""" + "[".repeat(10_000),
        )
        for (json in broken) assertThrows(SerializationException::class.java, { rows(json) }, json.take(60))
    }

    @Test
    fun `a field no one said they need can't be read as missing`() {
        assertThrows(IllegalStateException::class.java) { JsonRows("""[{"id":1}]""".byteInputStream(), fields).read { it["num"] } }
    }

    @Test
    fun `any list reads as its tree does, however it's cut up on the way`() {
        val random = Random(20_261_224)
        repeat(400) {
            val json = list(random)
            val expected = fromTree(json)
            assertEquals(expected, rows(json), json)
            assertEquals(expected, rows(json, chunk = 1 + random.nextInt(9)), json)
        }
    }

    @Test
    fun `a value longer than the buffer is read whole`() {
        val long = "é\\/".repeat(60_000)
        val json = """[{"other":"$long","id":1},{"name":"$long","id":2}]"""
        assertEquals(fromTree(json), rows(json, chunk = 5_000))
    }

    private fun list(random: Random): String = buildString {
        append('[')
        repeat(random.nextInt(6)) { i ->
            if (i > 0) append(space(random)).append(',')
            append(space(random)).append(if (random.nextInt(8) == 0) value(random, 0) else row(random, 0))
        }
        append(space(random)).append(']').append(space(random))
    }

    private fun row(random: Random, depth: Int): String = (0 until random.nextInt(7)).joinToString(",", "{", "}") {
        val name = listOf("\"id\"", "\"name\"", "\"icon\"", "\"extra\"", "\"other\"", "\"ide\"", "\"\"", "\"n\\u0061me\"", "\"é\"").random(random)
        "${space(random)}$name${space(random)}:${space(random)}${value(random, depth + 1)}${space(random)}"
    }

    private fun value(random: Random, depth: Int): String = when (random.nextInt(if (depth > 3) 6 else 8)) {
        0 -> random.nextInt(-5, 100_000).toString()
        1 -> listOf("1.5", "-0.25", "1e9", "2E-3", "0").random(random)
        2 -> listOf("true", "false", "null").random(random)
        6 -> row(random, depth)
        7 -> (0 until random.nextInt(4)).joinToString(",", "[", "]") { space(random) + value(random, depth + 1) + space(random) }
        else -> (0 until random.nextInt(9)).joinToString("", "\"", "\"") {
            listOf("a", "7", " ", "é", "漢", "🏈", "\\\"", "\\\\", "\\/", "\\n", "\\u00e9", "\\u6f22", "\\ud83c\\udfc8", "{", "]", ",", ":").random(random)
        }
    }

    private fun space(random: Random): String = listOf("", "", "", " ", "\n", "\t ", "\r\n").random(random)
}

class WebAddressTest {
    @Test
    fun `an address with nothing to change is given back as it is`() {
        for (address in listOf(
            "http://logos.example.com/a.png",
            "https://image.tmdb.org/t/p/w600_and_h900_bestv2/aBc-1_2.jpg",
            "http://10.0.0.2:8080/live/logo.png?w=200&h=100",
            "http://logos.example.com/",
            "http://logos.example.com/US%20Sports/ESPN%2B.png",
        )) {
            assertTrue(isPlainAddress(address), address)
            assertSame(address, webAddress(address))
        }
    }

    @Test
    fun `any other is written the way OkHttp does`() {
        assertEquals("http://logos.example.com/a%20b.png", webAddress(" HTTP://Logos.Example.com:80/x/../a b.png "))
        assertEquals("http://logos.example.com/", webAddress("http://logos.example.com"))
        assertNull(webAddress("logo.png"))
        assertNull(webAddress("rtmp://logos.example.com/a"))
        assertNull(webAddress("http://"))
    }

    @Test
    fun `nothing OkHttp would change passes for plain`() {
        val random = Random(20_261_224)
        val usual = listOf("a", "b1", "Z", ".png", "-", "_", "/", "/logos/", "%41", "?w=200", "&", "=", "+", "~", ",", ":8080")
        val odd = listOf(
            "http://", "https://", "HTTP://", "http:/", "a", "b1", "Z", ".", "..", "-", "--", "_", ":", "80", "443", "8080", "0", "65536", "/", "//", "/.", "/..",
            "%", "%2e", "%2E", "%41", "%zz", "%2", "?", "&", "=", "+", "#", "@", " ", "é", "[::1]", "xn--", "\\", "|", "'", "\"", "~", "*", "(", ",", ";", "^", "`",
            "{", "example.com", "a".repeat(64), "\t", "$", "!",
        )
        var plain = 0
        repeat(200_000) {
            val text = buildString {
                append(if (random.nextInt(10) == 0) "" else listOf("http://", "https://").random(random))
                if (random.nextInt(4) > 0) append("logos.example.com")
                repeat(random.nextInt(7)) { append((if (random.nextInt(5) == 0) odd else usual).random(random)) }
            }
            if (isPlainAddress(text)) {
                plain += 1
                assertEquals(text, text.toHttpUrlOrNull()?.toString(), text)
            }
        }
        // Enough of them to mean something.
        assertTrue(plain > 10_000, "$plain")
        assertFalse(isPlainAddress("http://${"a.".repeat(130)}com/"))
    }
}
