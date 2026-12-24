package com.buddyhug.couchside.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Why the app last closed by itself, kept on the TV for Settings to show: what went wrong and where
 * in Couchside's own code, with no addresses or logins in it. It never leaves the TV.
 */
@Serializable
data class CrashNote(
    /** When, as an ISO instant. */
    val at: String,
    val version: String,
    val thread: String,
    /** "IllegalStateException: The mic won't start", then what caused it, outermost first. */
    val causes: List<String>,
    /** "MicPitch.pitches (MicPitch.kt:54)", innermost first. */
    val frames: List<String>,
) {
    /** "IllegalStateException in MicPitch.kt:54", for a settings row. */
    val summary: String
        get() {
            val what = causes.lastOrNull()?.substringBefore(':').orEmpty().ifEmpty { "An error" }
            val where = frames.firstOrNull()?.substringAfter('(', "")?.substringBefore(')').orEmpty()
            return if (where.isEmpty()) what else "$what in $where"
        }

    /** "Dec 24, 3:10 PM" in [zone], or the text as kept when it isn't a time. */
    fun time(zone: ZoneId): String = try {
        WHEN.withZone(zone).format(Instant.parse(at))
    } catch (_: Exception) {
        at
    }

    fun encode(): String = FORMAT.encodeToString(serializer(), this)

    companion object {
        private val FORMAT = Json { ignoreUnknownKeys = true }
        private val WHEN = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)
        private const val APP = "com.buddyhug.couchside"
        private const val MOST_CAUSES = 4
        private const val MOST_FRAMES = 10
        private const val LONGEST = 200

        private val ADDRESS = Regex("[A-Za-z][A-Za-z0-9+.-]*://\\S+")
        private val SECRET = Regex("(?i)\\b(pass(?:word)?|user(?:name)?|token|key|secret|authorization|cookie)\\b(\\s*[=:]\\s*)\\S+")

        fun decode(text: String): CrashNote? = try {
            FORMAT.decodeFromString(serializer(), text)
        } catch (_: Exception) {
            null
        }

        /** An error's words without what could be a login: addresses (they carry provider passwords) and anything after "password=". */
        fun scrub(message: String?): String =
            message.orEmpty().replace(ADDRESS, "[address]").replace(SECRET, "$1$2[hidden]").replace(Regex("\\s+"), " ").trim().take(LONGEST)

        fun of(error: Throwable, at: Instant, version: String, thread: String): CrashNote {
            val chain = generateSequence(error) { it.cause?.takeIf { cause -> cause !== it } }.take(MOST_CAUSES).toList()
            val causes = chain.map { e ->
                val words = scrub(e.message)
                e.javaClass.simpleName.ifEmpty { e.javaClass.name } + if (words.isEmpty()) "" else ": $words"
            }
            // Where it began: the innermost cause that has Couchside's own code in it, else the innermost of all.
            val root = chain.lastOrNull { e -> e.stackTrace.any { it.className.startsWith(APP) } } ?: chain.last()
            val own = root.stackTrace.filter { it.className.startsWith(APP) }
            val frames = (own.ifEmpty { root.stackTrace.toList() }).take(MOST_FRAMES).map { f ->
                val type = f.className.substringAfterLast('.').substringBefore('$')
                val place = if (f.fileName != null && f.lineNumber > 0) " (${f.fileName}:${f.lineNumber})" else ""
                "$type.${f.methodName}$place"
            }
            return CrashNote(at.toString(), version, thread.take(60), causes, frames)
        }
    }
}
