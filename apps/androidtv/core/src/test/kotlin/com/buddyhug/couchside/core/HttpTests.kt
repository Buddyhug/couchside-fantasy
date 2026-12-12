package com.buddyhug.couchside.core

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.zip.GZIPOutputStream

class ReadAtMostTest {
    @Test
    fun `an answer up to the limit is read whole`() {
        val answer = "#EXTM3U\n".toByteArray()
        assertArrayEquals(answer, readAtMost(Buffer().write(answer), declaredLength = -1, limit = answer.size.toLong()))
    }

    @Test
    fun `an answer one byte over the limit isn't`() {
        val error = assertThrows(ResponseTooLargeException::class.java) {
            readAtMost(Buffer().writeUtf8("#EXTM3U\n!"), declaredLength = -1, limit = 8)
        }
        assertEquals(8, error.limit)
    }

    @Test
    fun `an endless answer is read no further than about the limit`() {
        val endless = Endless()
        assertThrows(ResponseTooLargeException::class.java) { readAtMost(endless.buffer(), declaredLength = -1, limit = 100_000) }
        assertTrue(endless.produced in 100_001L..(100_000L + 2 * 8_192)) { "read ${endless.produced} bytes" }
    }

    @Test
    fun `a declared length over the limit stops it before anything is read`() {
        assertThrows(ResponseTooLargeException::class.java) {
            readAtMost(Untouchable().buffer(), declaredLength = 9, limit = 8)
        }
    }

    @Test
    fun `the limit is 16 MB, and says so`() {
        assertEquals(16L * 1024 * 1024, MAX_RESPONSE_BYTES)
        assertEquals("The answer is more than 16 MB.", ResponseTooLargeException().message)
    }

    /** Zeros forever, counting how many it gave. */
    private class Endless : Source {
        var produced = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            sink.write(ByteArray(byteCount.toInt()))
            produced += byteCount
            return byteCount
        }

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {}
    }

    /** Fails the test when it's read. */
    private class Untouchable : Source {
        override fun read(sink: Buffer, byteCount: Long): Long = throw AssertionError("It was read")

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() {}
    }
}

/** OkHttp answers from a real server on this machine, read the way the app reads them ([toHttpResponse]). */
class OkHttpAnswerTest {
    /** One entry of a provider's playlist that lists movies too. */
    private val entry = (
        "#EXTINF:-1 group-title=\"Movies\",A Movie\n" +
            "http://iptv.example.com:8080/movie/alice/s3cret/1.mkv\n"
        ).toByteArray()

    @Test
    fun `an answer under the limit comes through whole, with its status`() {
        val body = "Not found".toByteArray()
        val response = serving({ exchange ->
            exchange.sendResponseHeaders(404, body.size.toLong())
            exchange.responseBody.write(body)
        }) { url -> get(url, limit = 1_000_000) }
        assertEquals(404, response.status)
        assertArrayEquals(body, response.body)
    }

    @Test
    fun `an endless answer sent in chunks stops at the limit`() {
        serving({ exchange ->
            exchange.sendResponseHeaders(200, 0)
            while (true) exchange.responseBody.write(entry)
        }) { url -> assertThrows(ResponseTooLargeException::class.java) { get(url, limit = 1_000_000) } }
    }

    @Test
    fun `an answer whose length is over the limit is turned down`() {
        val body = ByteArray(2_000_000)
        serving({ exchange ->
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.write(body)
        }) { url -> assertThrows(ResponseTooLargeException::class.java) { get(url, limit = 1_000_000) } }
    }

    @Test
    fun `a gzip answer counts unzipped, since that's what's held`() {
        serving({ exchange ->
            exchange.responseHeaders.add("Content-Encoding", "gzip")
            exchange.sendResponseHeaders(200, 0)
            // About 4 MB unzipped, a few kilobytes on the wire.
            GZIPOutputStream(exchange.responseBody).use { zip -> repeat(40_000) { zip.write(entry) } }
        }) { url -> assertThrows(ResponseTooLargeException::class.java) { get(url, limit = 1_000_000) } }
    }

    private fun get(url: String, limit: Long): HttpResponse =
        OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use { it.toHttpResponse(limit) }

    /** Answers /get.php with [handler] on this machine while [block] runs. */
    private fun <T> serving(handler: (HttpExchange) -> Unit, block: (String) -> T): T {
        val threads = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.executor = threads
        server.createContext("/get.php") { exchange ->
            try {
                handler(exchange)
            } catch (e: IOException) {
                // Couchside stopped reading and hung up.
            } finally {
                exchange.close()
            }
        }
        server.start()
        try {
            return block("http://127.0.0.1:${server.address.port}/get.php")
        } finally {
            server.stop(0)
            threads.shutdownNow()
        }
    }
}
