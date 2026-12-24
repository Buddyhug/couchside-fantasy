package com.buddyhug.couchside.core.vod

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** One movie of a series, as the bridge sends it from TMDB. [date] is its release date; one without isn't out, and has no date yet. */
@Serializable
data class CollectionPart(val title: String, val names: List<String> = emptyList(), val date: String? = null, val poster: String? = null) {
    val year: Int? get() = date?.take(4)?.toIntOrNull()

    /** Whether it's out by [today], a date such as "2026-12-24". */
    fun isOut(today: String): Boolean = date != null && date <= today
}

/** A movie series, such as all the Avengers movies, in the order they came out. */
@Serializable
data class MovieCollection(
    val id: String,
    val name: String,
    val overview: String? = null,
    val poster: String? = null,
    val backdrop: String? = null,
    val parts: List<CollectionPart> = emptyList(),
)

/** A series with what a library has of it: for each movie, the library's own, or null when it isn't there. */
class FoundCollection<T>(val collection: MovieCollection, val items: List<T?>) {
    /** The library's movies of the series, in the order they came out. */
    val here: List<Pair<CollectionPart, T>> = collection.parts.zip(items).mapNotNull { (part, item) -> item?.let { part to it } }

    val missing: List<CollectionPart> = collection.parts.filterIndexed { i, _ -> items[i] == null }

    /** "4 of 5 movies" of those that are out by [today], or "5 movies" when that's all of them. */
    fun countText(today: String): String {
        val out = here.size + missing.count { it.isOut(today) }
        return if (here.size == out) "${here.size} movies" else "${here.size} of $out movies"
    }

    /** "2012 – 2019", from the first one that came out to the last. */
    fun yearsText(today: String): String? {
        val years = collection.parts.filter { it.isOut(today) }.mapNotNull { it.year }
        if (years.isEmpty()) return null
        return if (years.min() == years.max()) "${years.min()}" else "${years.min()} – ${years.max()}"
    }

    /** What the library doesn't have, a line each: "Avengers: Doomsday (2026, not out yet)". */
    fun missingLines(today: String): List<String> = missing.map { part ->
        val facts = listOfNotNull(part.year?.toString(), "not out yet".takeIf { !part.isOut(today) })
        if (facts.isEmpty()) part.title else "${part.title} (${facts.joinToString(", ")})"
    }
}

/**
 * The movie series the bridge knows of, best known first (docs/bridge-api.md, GET /vod/collections), to find in
 * a provider's library by name. [building]: the bridge is still putting its list together, and has more soon.
 */
@Serializable
class MovieCollections(val building: Boolean = false, val collections: List<MovieCollection> = emptyList()) {
    private class Place(val collection: Int, val part: Int)

    /** Where a name is in the series. A movie can be in two of them, and two movies can have one name. */
    private val places: Map<String, List<Place>> by lazy {
        val map = HashMap<String, MutableList<Place>>()
        collections.forEachIndexed { c, collection ->
            collection.parts.forEachIndexed { p, part ->
                for (key in (part.names + part.title).mapTo(HashSet()) { key(it) }) {
                    if (key.isNotEmpty()) map.getOrPut(key) { ArrayList(1) } += Place(c, p)
                }
            }
        }
        map
    }

    /**
     * The series [items] has at least two movies of, best known first. [nameOf] is the provider's own name for one.
     * A provider often has a movie several times: the one with the right year in its name wins, and
     * before that one that [isForeign] doesn't call dubbed.
     */
    fun <T> find(items: List<T>, isForeign: (T) -> Boolean = { false }, nameOf: (T) -> String): List<FoundCollection<T>> {
        val found = arrayOfNulls<Array<Any?>>(collections.size)
        val scores = HashMap<Long, Int>()
        for (item in items) {
            val name = nameOf(item)
            var key = key(name)
            var year = yearIn(name)
            var at = places[key]?.let { fitting(it, year) }.orEmpty()
            if (at.isEmpty()) {
                // "Avengers Endgame 2019": a year without brackets. It's tried second, for "Wonder Woman 1984".
                val last = key.substringAfterLast(' ', "")
                if (last.length != 4 || !(last.startsWith("19") || last.startsWith("20"))) continue
                year = last.toIntOrNull() ?: continue
                key = key.substringBeforeLast(' ')
                at = places[key]?.let { fitting(it, year) }.orEmpty()
                if (at.isEmpty()) continue
            }
            val score = 1 + (if (isForeign(item)) 0 else 2) + (if (year != null) 1 else 0)
            for (place in at) {
                val id = place.collection.toLong() shl 32 or place.part.toLong()
                if (score <= (scores[id] ?: 0)) continue
                scores[id] = score
                val row = found[place.collection] ?: arrayOfNulls<Any?>(collections[place.collection].parts.size).also { found[place.collection] = it }
                row[place.part] = item
            }
        }
        return collections.mapIndexedNotNull { i, collection ->
            @Suppress("UNCHECKED_CAST")
            val row = found[i]?.asList() as List<T?>? ?: return@mapIndexedNotNull null
            if (row.count { it != null } < 2) null else FoundCollection(collection, row)
        }
    }

    /** The one place in each series that a movie of [year] can be: the nearest year, a year off at most, or the first of that name when there's no year to go by. */
    private fun fitting(places: List<Place>, year: Int?): List<Place> {
        fun off(place: Place): Int {
            val own = collections[place.collection].parts[place.part].year
            return if (year == null || own == null) 0 else Math.abs(own - year)
        }
        if (places.size == 1) return if (off(places[0]) <= 1) places else emptyList()
        return places.groupBy { it.collection }.values.mapNotNull { same -> same.minBy { off(it) }.takeIf { off(it) <= 1 } }
    }

    companion object {
        /** Null when the answer isn't one. */
        fun decode(body: String): MovieCollections? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: SerializationException) {
            null
        }

        /**
         * A movie's name to compare. Providers and TMDB write a series in their own ways ("Rocky II" and "Rocky 2",
         * "Dune: Part Two" and "Dune 2", "Fast & Furious" and "Fast and Furious"), so numbers are digits and
         * words that only join are left out. It runs for a whole library, and makes no pattern.
         */
        fun key(name: String): String {
            val bracket = yearBracket(name)
            // What a provider writes after the year is about the file. A mark in front may start with a line: "|EN| Up".
            val end = if (bracket > 0) bracket else name.length
            var start = 0
            while (start < end && (name[start] == '|' || name[start].isWhitespace())) start++
            val words = SpanishTitles.key(name.substring(start, end))
            val out = StringBuilder(words.length)
            var from = 0
            while (from < words.length) {
                val to = words.indexOf(' ', from).let { if (it < 0) words.length else it }
                val word = words.substring(from, to)
                if (word !in JOINING) {
                    if (out.isNotEmpty()) out.append(' ')
                    out.append(NUMBERS[word] ?: word)
                }
                from = to + 1
            }
            return if (out.isEmpty()) words else out.toString()
        }

        /** The year a provider wrote in brackets, or null. */
        fun yearIn(name: String): Int? = yearBracket(name).takeIf { it >= 0 }?.let { name.substring(it + 1, it + 5).toInt() }

        /** Where the last "(1995)" starts, or -1. */
        private fun yearBracket(name: String): Int {
            var i = name.lastIndexOf('(')
            while (i >= 0) {
                if (i + 5 < name.length && name[i + 5] == ')' && (name[i + 1] == '1' || name[i + 1] == '2') && (i + 2..i + 4).all { name[it] in '0'..'9' }) return i
                i = if (i == 0) -1 else name.lastIndexOf('(', i - 1)
            }
            return -1
        }

        private val JOINING = setOf("the", "and", "part", "vol", "volume", "chapter", "episode")

        private val NUMBERS: Map<String, String> = buildMap {
            listOf("i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii", "xiii").forEachIndexed { i, n -> put(n, "${i + 1}") }
            listOf("one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten").forEachIndexed { i, n -> put(n, "${i + 1}") }
        }
    }
}
