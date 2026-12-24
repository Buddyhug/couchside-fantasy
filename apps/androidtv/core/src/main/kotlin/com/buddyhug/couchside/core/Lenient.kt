package com.buddyhug.couchside.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import kotlin.math.abs
import kotlin.math.floor

// Xtream panels disagree about JSON types: the same field is a number on one
// server and a string on another, and an empty string often stands in for
// null. These read a field whichever way it comes, and return null when they
// can't.

/** A string, or a whole number written as a string. Trimmed; empty becomes null. */
internal fun JsonObject.lenientString(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value.isString) return value.content.trim().ifEmpty { null }
    return value.content.toLongOrNull()?.toString()
}

/** A whole number, given as a number or as a string of digits. */
internal fun JsonObject.lenientLong(key: String): Long? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value.isString) return value.content.trim().toLongOrNull()
    value.content.toLongOrNull()?.let { return it }
    val double = value.content.toDoubleOrNull() ?: return null
    return if (double == floor(double) && abs(double) < 9.0E18) double.toLong() else null
}

internal fun JsonObject.lenientInt(key: String): Int? =
    lenientLong(key)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }?.toInt()

/** true/false, 1/0, "1"/"0", or "yes"/"no". */
internal fun JsonObject.lenientBool(key: String): Boolean? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (!value.isString) value.content.toBooleanStrictOrNull()?.let { return it }
    lenientLong(key)?.let { return it != 0L }
    return when (lenientString(key)?.lowercase()) {
        "true", "yes" -> true
        "false", "no" -> false
        else -> null
    }
}

/** A Unix timestamp, given as a number or a string. Zero means none. */
internal fun JsonObject.lenientDate(key: String): Instant? =
    lenientLong(key)?.takeIf { it > 0 }?.let(Instant::ofEpochSecond)
