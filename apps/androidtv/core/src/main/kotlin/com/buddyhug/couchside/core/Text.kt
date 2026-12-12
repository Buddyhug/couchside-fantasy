package com.buddyhug.couchside.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.toJavaDuration

/** Text with the spaces around it trimmed, or null when nothing is left. */
internal fun nonEmpty(text: CharSequence?): String? = text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

/**
 * An http(s) URL, resolved against [base] when it's relative. Other schemes
 * (rtmp, udp, file) give null.
 */
internal fun httpUrl(text: String, base: HttpUrl? = null): HttpUrl? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    return if (base != null) base.resolve(trimmed) else trimmed.toHttpUrlOrNull()
}

/** An http(s) URL with a host, from text that may lack the scheme. */
internal fun webUrl(text: String): HttpUrl? {
    var trimmed = nonEmpty(text) ?: return null
    if (!trimmed.contains("://")) trimmed = "http://$trimmed"
    return trimmed.toHttpUrlOrNull()
}

/**
 * The host of a link someone typed or pasted, which may lack the scheme, or
 * null when it isn't a web link. For showing a link without the login it may carry.
 */
fun hostOfLink(text: String): String? = webUrl(text)?.host

/** The host of an address, for showing which server a source uses. */
internal fun hostOf(url: String, fallback: String): String = url.toHttpUrlOrNull()?.host ?: fallback

/** `host[:port]`, with the port left out when it's the scheme's own. */
internal fun authority(url: HttpUrl): String {
    val host = if (url.host.contains(':')) "[${url.host}]" else url.host
    return if (url.port == HttpUrl.defaultPort(url.scheme)) host else "$host:${url.port}"
}

/**
 * Undoes percent-encoding, reading the bytes as UTF-8. Unlike form decoding,
 * a + stays a plus. A malformed escape is kept as it is.
 */
internal fun percentDecode(text: String): String {
    if ('%' !in text) return text
    val bytes = java.io.ByteArrayOutputStream()
    var plainStart = 0
    var index = 0
    while (index < text.length) {
        if (text[index] == '%' && index + 2 < text.length) {
            val high = Character.digit(text[index + 1], 16)
            val low = Character.digit(text[index + 2], 16)
            if (high >= 0 && low >= 0) {
                bytes.write(text.substring(plainStart, index).toByteArray(Charsets.UTF_8))
                bytes.write(high * 16 + low)
                index += 3
                plainStart = index
                continue
            }
        }
        index += 1
    }
    bytes.write(text.substring(plainStart).toByteArray(Charsets.UTF_8))
    // Not ByteArrayOutputStream.toString(Charset): Android only has it from API 33.
    return String(bytes.toByteArray(), Charsets.UTF_8)
}

internal operator fun Instant.plus(duration: Duration): Instant = plus(duration.toJavaDuration())

/** A stretch of time, such as the part of a guide to keep. */
data class TimeWindow(val start: Instant, val end: Instant) {
    companion object {
        fun starting(start: Instant, length: Duration) = TimeWindow(start, start + length)
    }
}
