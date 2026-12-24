package com.buddyhug.couchside.core.vod

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A movie or show the bridge's AI suggests for a request in plain words (docs/bridge-api.md, POST /vod/ask). */
@Serializable
data class AskedTitle(
    val kind: String,
    val title: String,
    val original: String = "",
    val year: String? = null,
)

@Serializable
private data class AskedAnswer(val titles: List<AskedTitle> = emptyList())

/**
 * The titles suggested for a request, best first, to pick them out of the sources' libraries by name:
 * the AI doesn't know what's in them.
 */
class AskedTitles(val titles: List<AskedTitle>) {
    /** The places on the list that have a name, movies and shows apart: two movies can share one. */
    private val places: Map<Pair<Boolean, String>, List<Int>> = buildMap<Pair<Boolean, String>, MutableList<Int>> {
        titles.forEachIndexed { i, t ->
            for (key in listOf(t.title, t.original).map(SpanishTitles::key).distinct()) {
                if (key.isNotEmpty()) getOrPut((t.kind == "tv") to key) { ArrayList(1) } += i
            }
        }
    }

    /**
     * The [movies] and [shows] that were suggested, the best fits first, each once. A source that has one
     * several times ("EN - ", "4K") gives its first, and of several sources the first given does.
     * [nameOf] is the name as the source writes it: a year in it tells a remake from the original.
     */
    fun <T> pick(movies: List<T>, shows: List<T>, nameOf: (T) -> String): List<T> {
        val found = arrayOfNulls<Any>(titles.size)
        for ((tv, items) in listOf(false to movies, true to shows)) {
            for (item in items) {
                val name = nameOf(item)
                val at = places[tv to SpanishTitles.key(name)] ?: continue
                val year = YEAR.findAll(name).lastOrNull()?.groupValues?.get(1)?.toInt()
                val place = at.firstOrNull { fits(titles[it].year?.toIntOrNull(), year) } ?: continue
                if (found[place] == null) found[place] = item
            }
        }
        @Suppress("UNCHECKED_CAST")
        return found.filterNotNull() as List<T>
    }

    /** Sources and the AI can be a year apart on when something came out. */
    private fun fits(wanted: Int?, written: Int?) = wanted == null || written == null || kotlin.math.abs(wanted - written) <= 1

    companion object {
        private val YEAR = Regex("""\(((?:19|20)\d{2})\)""")

        /** The fewest words that read as a request rather than a name. */
        private const val REQUEST_WORDS = 3

        fun decode(body: String): AskedTitles? = try {
            AskedTitles(Json { ignoreUnknownKeys = true }.decodeFromString<AskedAnswer>(body).titles)
        } catch (_: Exception) {
            null
        }

        /** Whether [text] is long enough to be a request, which is asked by itself when nothing has that name. */
        fun isRequest(text: String): Boolean = text.split(' ').count { it.isNotBlank() } >= REQUEST_WORDS
    }
}
