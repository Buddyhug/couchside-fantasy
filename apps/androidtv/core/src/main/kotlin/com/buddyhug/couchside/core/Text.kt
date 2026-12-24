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

/**
 * An http(s) address the way OkHttp writes it, or null for text that isn't one. Most are written
 * that way already, and [isPlainAddress] only looks those over: a provider's list has tens of
 * thousands, and taking each one apart and putting it back together was half the work of reading it.
 */
internal fun webAddress(text: String): String? = if (isPlainAddress(text)) text else text.toHttpUrlOrNull()?.toString()

/**
 * Whether OkHttp would give [text] back unchanged: an http(s) address with nothing in it to encode,
 * resolve or leave out. It says no whenever it isn't sure.
 */
internal fun isPlainAddress(text: String): Boolean {
    val https = text.startsWith("https://")
    if (!https && !text.startsWith("http://")) return false
    val length = text.length
    val host = if (https) 8 else 7

    // The host: small letters, digits and single hyphens, in parts with a dot between them.
    var at = host
    var part = at
    while (at < length) {
        val char = text[at]
        if (char == '/' || char == ':') break
        when (char) {
            in 'a'..'z', in '0'..'9' -> {}
            '-' -> if (at == part || text[at - 1] == '-') return false
            '.' -> {
                if (at == part || text[at - 1] == '-' || at - part > MOST_IN_HOST_PART) return false
                part = at + 1
            }
            else -> return false
        }
        at += 1
    }
    if (at == part || text[at - 1] == '-' || at - part > MOST_IN_HOST_PART || at - host > MOST_IN_HOST) return false

    if (at < length && text[at] == ':') {
        at += 1
        val digits = at
        var port = 0
        while (at < length && text[at] in '0'..'9') {
            port = port * 10 + (text[at] - '0')
            if (port > 65_535) return false
            at += 1
        }
        // The scheme's own port is left out of an address.
        if (at == digits || text[digits] == '0' || port == (if (https) 443 else 80)) return false
    }

    // The path, which starts even the shortest address, and the query.
    if (at == length || text[at] != '/') return false
    var inQuery = false
    while (at < length) {
        val char = text[at]
        when {
            char.code >= PLAIN.size || !PLAIN[char.code] -> return false
            // The start of "." or "..", perhaps, which stand for other folders.
            char == '/' -> if (!inQuery && at + 1 < length && text[at + 1] == '.') return false
            char == '?' -> if (inQuery) return false else inQuery = true
            char == '%' -> {
                if (at + 2 >= length || Character.digit(text[at + 1], 16) < 0 || Character.digit(text[at + 2], 16) < 0) return false
                // A dot, which could be one of those too.
                if (text[at + 1] == '2' && text[at + 2].lowercaseChar() == 'e') return false
            }
        }
        at += 1
    }
    return true
}

/** How long a host, and each part of it between dots, can be. */
private const val MOST_IN_HOST = 253
private const val MOST_IN_HOST_PART = 63

/** What a path and a query can have in them without being encoded. */
private val PLAIN = BooleanArray(128).also { plain ->
    for (char in ('a'..'z') + ('A'..'Z') + ('0'..'9')) plain[char.code] = true
    for (char in "/?%-._~!$&()*+,;=:@") plain[char.code] = true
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
