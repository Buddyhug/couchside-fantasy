package com.buddyhug.couchside.core.vod

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A movie or show in the bridge's collections (docs/bridge-api.md, GET /vod/collections). */
@Serializable
data class CollectionTitle(
    val kind: String,
    val title: String,
    val original: String? = null,
    val year: String? = null,
    /** The path of a wide picture on TMDB. */
    val backdrop: String? = null,
)

/** A themed collection: [titles] are places in [VodCollections.titles], in the order to show them. */
@Serializable
data class VodCollection(
    val id: String,
    val title: String,
    /** The color its picture is washed in, as "#1b2a5e". */
    val tint: String = "",
    /** Its titles come from JustWatch, who must be named beside them. */
    val justWatch: Boolean = false,
    val titles: List<Int> = emptyList(),
)

/** A collection as the sources have it: the [items] found, and a picture for its tile. */
class FilledCollection<T>(val collection: VodCollection, val items: List<T>, val pictureUrl: String?)

/**
 * The themed collections the bridge fills from TMDB, for the tiles under the search bar. It doesn't know
 * what the sources have, so each title is found in their libraries by name, as [SpanishTitles] does.
 */
@Serializable
class VodCollections(val titles: List<CollectionTitle> = emptyList(), val collections: List<VodCollection> = emptyList()) {
    /** The places on [titles] that have a name, movies and shows apart, the best known first. */
    private fun places(tv: Boolean): Map<String, List<Int>> = buildMap<String, MutableList<Int>> {
        titles.forEachIndexed { i, t ->
            if ((t.kind == "tv") != tv) return@forEachIndexed
            for (key in listOfNotNull(t.title, t.original).map(SpanishTitles::key).distinct()) {
                if (key.isNotEmpty()) getOrPut(key) { ArrayList(1) } += i
            }
        }
    }

    /**
     * What the sources have of each title, null for one they don't. [nameOf] is the name as the source writes
     * it: a year in it tells a remake from the original, and without one it's taken for the better known. Of a
     * title that's there several times ("EN - ", "FR - ", "4K"), one that isn't [foreign] comes before one that is, then
     * one whose year says it's right, then the first.
     */
    fun <T : Any> find(movies: List<T>, shows: List<T>, nameOf: (T) -> String, foreign: (T) -> Boolean = { false }): List<T?> {
        val found = arrayOfNulls<Any>(titles.size)
        val scores = IntArray(titles.size)
        for ((tv, items) in listOf(false to movies, true to shows)) {
            val places = places(tv)
            for (item in items) {
                val name = nameOf(item)
                val at = places[SpanishTitles.key(name)] ?: continue
                val written = yearIn(name)
                // The year that's right before one that's a year off: sources and TMDB can differ by one.
                val place = at.firstOrNull { written != null && titles[it].year?.toIntOrNull() == written }
                    ?: at.firstOrNull { fits(titles[it].year?.toIntOrNull(), written) }
                    ?: continue
                val score = 1 + (if (foreign(item)) 0 else 2) + (if (written != null) 1 else 0)
                if (score > scores[place]) {
                    scores[place] = score
                    found[place] = item
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        return found.asList() as List<T?>
    }

    /**
     * The collections with at least [fewest] of the titles [found] ([find]) that [shows] keeps. Each one's picture is
     * of a title it has, and not one that's on a tile already while there's another.
     */
    fun <T : Any> fill(found: List<T?>, fewest: Int = FEWEST, shows: (T) -> Boolean = { true }): List<FilledCollection<T>> {
        val used = HashSet<String>()
        return collections.mapNotNull { collection ->
            val places = collection.titles.filter { place -> found.getOrNull(place)?.let(shows) == true }
            if (places.size < fewest) return@mapNotNull null
            val pictures = places.mapNotNull { titles[it].backdrop }
            val picture = pictures.firstOrNull { it !in used } ?: pictures.firstOrNull()
            picture?.let(used::add)
            FilledCollection(collection, places.map { found[it]!! }, picture?.takeIf { it.startsWith("/") }?.let { PICTURES + it })
        }
    }

    private fun fits(wanted: Int?, written: Int?) = wanted == null || written == null || kotlin.math.abs(wanted - written) <= 1

    companion object {
        /** A collection with fewer titles than this isn't worth a tile. */
        const val FEWEST = 5

        private const val PICTURES = "https://image.tmdb.org/t/p/w780"

        private val YEAR = Regex("""\(((?:19|20)\d{2})\)""")

        private fun yearIn(name: String): Int? = if ('(' in name) YEAR.findAll(name).lastOrNull()?.groupValues?.get(1)?.toInt() else null

        private val json = Json { ignoreUnknownKeys = true }

        fun decode(body: String): VodCollections? = try {
            json.decodeFromString<VodCollections>(body)
        } catch (_: Exception) {
            null
        }

        /** "#1b2a5e" as an opaque color, or null when it isn't one. */
        fun argb(tint: String): Long? = tint.takeIf { it.length == 7 && it[0] == '#' }?.substring(1)?.toLongOrNull(16)?.let { 0xFF000000 or it }
    }
}
