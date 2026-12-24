package com.buddyhug.couchside.core.vod

import com.buddyhug.couchside.core.xtream.TitleText
import java.text.Normalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One Spanish-language movie or show TMDB lists, as the bridge sends it (docs/bridge-api.md, GET /vod/spanish). */
@Serializable
data class SpanishTitle(
    val title: String,
    val original: String = "",
    val year: String? = null,
    val colombian: Boolean = false,
)

@Serializable
private data class SpanishAnswer(val titles: List<SpanishTitle> = emptyList())

/**
 * TMDB's popular Spanish-language titles, to pick them out of a provider's library by name: a provider
 * names its categories however it likes, but a title is a title.
 */
class SpanishTitles(val titles: List<SpanishTitle>) {
    /** A name's place on TMDB's list: 0 is the most popular. The provider's tags and TMDB's two names both count. */
    private val rank: Map<String, Int> = buildMap {
        titles.forEachIndexed { i, t ->
            for (name in listOf(t.original, t.title)) {
                val key = key(name)
                if (key.length >= 3) putIfAbsent(key, i)
            }
        }
    }

    /**
     * The same list by its Spanish names alone. "Gran Hermano" is also "Big Brother" on TMDB, and an English
     * library has one of its own.
     */
    fun inSpanish() = SpanishTitles(titles.map { it.copy(title = it.original) })

    /** True when [name] (as a provider writes it) is one of the titles. */
    fun has(name: String): Boolean = key(name) in rank

    /** The [items] that are on the list, the most popular first, each name once, at most [limit]. */
    fun <T> pick(items: List<T>, limit: Int, nameOf: (T) -> String): List<T> {
        val found = HashMap<String, Pair<Int, T>>()
        for (item in items) {
            val key = key(nameOf(item))
            val place = rank[key] ?: continue
            if (key !in found) found[key] = place to item
        }
        return found.values.sortedBy { it.first }.take(limit).map { it.second }
    }

    companion object {
        fun decode(body: String): SpanishTitles? = try {
            SpanishTitles(Json { ignoreUnknownKeys = true }.decodeFromString<SpanishAnswer>(body).titles)
        } catch (_: Exception) {
            null
        }

        /**
         * A name to compare: no country mark, tags or year, no accents or capitals, only letters and digits.
         * It runs for every title of a library, tens of thousands of them, so it makes no pattern and
         * only takes accents apart in a name that has any.
         */
        fun key(name: String): String {
            val plain = TitleText.plain(TitleText.shown(name))
            var ascii = true
            for (c in plain) {
                if (c.code >= 128) {
                    ascii = false
                    break
                }
            }
            val text = if (ascii) plain else Normalizer.normalize(plain.lowercase(), Normalizer.Form.NFD)
            val out = StringBuilder(text.length)
            var gap = false
            var i = 0
            while (i < text.length) {
                var point = text.codePointAt(i)
                i += Character.charCount(point)
                if (point in 'A'.code..'Z'.code) point += 32
                if (point in 'a'.code..'z'.code || point in '0'.code..'9'.code) {
                    if (gap && out.isNotEmpty()) out.append(' ')
                    gap = false
                    out.append(point.toChar())
                } else if (!isMark(point)) {
                    gap = true
                }
            }
            return out.toString()
        }

        /** An accent or other mark that sits on the letter before it: left out, so the letters around it stay together. */
        private fun isMark(point: Int): Boolean = when (Character.getType(point)) {
            Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt() -> true
            else -> false
        }
    }
}
