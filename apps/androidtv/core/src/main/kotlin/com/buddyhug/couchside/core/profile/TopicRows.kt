package com.buddyhug.couchside.core.profile

/** Sorts what a page's named rows found, so a show is in one row only and no row is nearly empty. */
object TopicRows {
    /** The fewest titles that make a row of their own: about what fits across the screen. */
    const val LEAST = 6

    /**
     * [found] holds each row's titles. A title stays in the first row that has it, one of each [keyOf]. A row
     * left with fewer than [LEAST] goes into the last one, which takes them all.
     */
    fun <T> arrange(found: List<List<T>>, keyOf: (T) -> Any): List<List<T>> {
        if (found.isEmpty()) return found
        val seen = HashSet<Any>()
        val rows = found.map { row -> row.filter { seen.add(keyOf(it)) } }
        val short = rows.dropLast(1).filter { it.size < LEAST }.flatten()
        return rows.dropLast(1).map { if (it.size < LEAST) emptyList() else it } + listOf(rows.last() + short)
    }
}
