package com.buddyhug.couchside.core

import okhttp3.Response
import okio.BufferedSource
import java.io.File

/** A response body and its HTTP status code. */
class HttpResponse(val body: ByteArray, val status: Int)

/** A response body saved to a file, and its HTTP status code. The caller deletes the file. */
class HttpDownload(val file: File, val status: Int)

/**
 * Fetches a URL. The app uses OkHttp; tests use fakes. URLs can carry a
 * login, so implementations never log them.
 */
interface HttpGetting {
    /**
     * The response body and its HTTP status code. The body is held in
     * memory, so an implementation reads at most [MAX_RESPONSE_BYTES] of it
     * and throws [ResponseTooLargeException] past that ([readAtMost]).
     */
    suspend fun get(url: String): HttpResponse

    /**
     * Saves the response body to a new temporary file, for answers too big to
     * hold in memory. By default it gets the body in memory and writes it out.
     */
    suspend fun download(url: String): HttpDownload {
        val response = get(url)
        val file = File.createTempFile("couchside", ".download")
        file.writeBytes(response.body)
        return HttpDownload(file, response.status)
    }

    /** Guide files have a separate size and free-space budget in the Android transport. */
    suspend fun downloadGuide(url: String): HttpDownload = download(url)

    /**
     * The same, asking as [player] instead of as Couchside, for servers that
     * answer only players they know. Null asks as Couchside, whoever this
     * one asks as.
     */
    fun askingAs(player: PlayerAgent?): HttpGetting
}

/**
 * The most an [HttpGetting.get] answer may hold, since it's held in memory.
 * The Shield gives an app 192 MB, and reading a playlist takes a few times
 * its size. A live channel list of tens of thousands of channels fits. A
 * provider's playlist that lists every movie and series too can run to
 * 100 MB, and doesn't: it once made the Shield run out of memory.
 */
const val MAX_RESPONSE_BYTES: Long = 16L * 1024 * 1024

/**
 * An answer bigger than [limit] bytes, read no further than that. It isn't
 * an IOException, because the server did answer: the network is fine.
 */
class ResponseTooLargeException(val limit: Long = MAX_RESPONSE_BYTES) :
    Exception("The answer is more than ${limit / (1024 * 1024)} MB.")

/**
 * Reads [source] to its end, or throws [ResponseTooLargeException] as soon
 * as it holds more than [limit] bytes, without reading the rest. A
 * [declaredLength] over the limit, such as a Content-Length, throws before
 * anything is read; -1 means it isn't known.
 */
fun readAtMost(source: BufferedSource, declaredLength: Long, limit: Long = MAX_RESPONSE_BYTES): ByteArray {
    if (declaredLength > limit || source.request(limit + 1)) throw ResponseTooLargeException(limit)
    return source.readByteArray()
}

/**
 * An OkHttp answer as an [HttpResponse], read with [readAtMost]. A gzip
 * answer is counted unzipped, since that's what's held.
 */
fun Response.toHttpResponse(limit: Long = MAX_RESPONSE_BYTES): HttpResponse =
    HttpResponse(readAtMost(body.source(), body.contentLength(), limit), code)

/**
 * Percent-encodes everything outside RFC 3986's unreserved characters, so a
 * password with &, +, / or = reaches the server intact. Works on UTF-8 bytes,
 * as the Apple TV app does.
 */
internal fun percentEncode(text: String): String {
    val hex = "0123456789ABCDEF"
    val encoded = StringBuilder()
    for (byte in text.toByteArray(Charsets.UTF_8)) {
        val value = byte.toInt() and 0xFF
        val char = value.toChar()
        if (char in 'A'..'Z' || char in 'a'..'z' || char in '0'..'9' || char in "-._~") {
            encoded.append(char)
        } else {
            encoded.append('%').append(hex[value shr 4]).append(hex[value and 0x0F])
        }
    }
    return encoded.toString()
}
