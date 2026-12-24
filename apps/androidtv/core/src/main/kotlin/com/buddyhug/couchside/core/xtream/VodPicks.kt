package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.channels.ChannelFilter
import java.time.Duration
import java.time.Instant

/** What the Movies and Shows tabs lead with: the top ten in the hero, and which titles are new. */
object VodPicks {
    /** How long after a source adds a title it counts as new. */
    private val NEW_FOR: Duration = Duration.ofDays(14)

    /**
     * The most titles marked new in one list. A provider that loads its whole library again
     * dates everything that day, and a badge on every poster says nothing.
     */
    private const val NEW_AT_MOST = 20

    /** What providers call the category they keep in order of what's watched, the surest name first. */
    private val RANKED = listOf(
        Regex("""(?i)\btrending\b"""),
        Regex("""(?i)\btop\s*\d+\b"""),
        Regex("""(?i)\b(most\s+(popular|watched|viewed)|popular)\b"""),
        Regex("""(?i)\btop\s+(movies|films|shows|series|picks|rated)\b"""),
    )

    /** Whether a category's own order is already a ranking, such as "Trending right now". */
    fun isRanked(category: XtreamCategory): Boolean = RANKED.any { it.containsMatchIn(category.name) }

    /**
     * The category to take a top ten from: one that's ranked, or else the source's first. Never an
     * adult one, whatever [filter] says, since the hero is what's on screen when the app opens.
     */
    fun topCategory(categories: List<XtreamCategory>, filter: ChannelFilter = ChannelFilter()): XtreamCategory? {
        val shown = categories.filterNot { ChannelFilter.isAdult(it.name) || filter.hidesFolder(it.name) }
        return RANKED.firstNotNullOfOrNull { name -> shown.firstOrNull { name.containsMatchIn(it.name) } } ?: shown.firstOrNull()
    }

    /**
     * The first [count] of [items]: in their own order when [ranked], else the best rated first.
     * A title the source lists twice, such as in HD and in 4K, counts once, where it comes first.
     */
    fun <T> top(items: List<T>, ranked: Boolean, count: Int = 10, title: (T) -> String, rating: (T) -> String?): List<T> {
        // Each rating is read once, since a sort compares every one of them many times.
        val sorted = if (ranked) items else items.map { it to score(rating(it)) }.sortedByDescending { it.second }.map { it.first }
        // Only as far as it takes to find [count]: telling adult titles apart is slow over thousands.
        return sorted.asSequence()
            .filterNot { ChannelFilter.isAdult(title(it)) }
            .distinctBy { title(it).lowercase() }
            .take(count)
            .toList()
    }

    /** Ratings are out of 10, and a source that sends more than that means something else by it. */
    private fun score(rating: String?): Double = rating?.trim()?.toDoubleOrNull()?.takeIf { it <= 10 } ?: 0.0

    /** The ids of the titles to mark as new, from when the source [added] each one, in seconds. */
    fun newIds(added: List<Pair<Int, Long?>>, now: Instant): Set<Int> {
        val since = now.minus(NEW_FOR).epochSecond
        return added
            .mapNotNull { (id, at) -> at?.takeIf { it in since..now.epochSecond }?.let { id to it } }
            .sortedByDescending { it.second }
            .take(NEW_AT_MOST)
            .mapTo(mutableSetOf()) { it.first }
    }
}
