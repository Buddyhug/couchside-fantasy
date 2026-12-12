package com.buddyhug.couchside.core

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
    /** The response body and its HTTP status code. */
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

    /**
     * The same, asking as [player] instead of as Couchside, for servers that
     * answer only players they know. Null asks as Couchside, whoever this
     * one asks as.
     */
    fun askingAs(player: PlayerAgent?): HttpGetting
}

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
