package com.buddyhug.couchside.core

/**
 * Labels for a stream's audio or caption tracks, no two the same, for a
 * menu to pick from. Each track has a [names] entry, such as its language,
 * and [details] that tell tracks apart, the most telling first, such as
 * whether it's commentary, then its channels, then its format. A detail is
 * added only where tracks would read the same and it differs between them.
 * Tracks still the same after every detail are numbered.
 */
fun distinctTrackLabels(names: List<String>, details: List<List<String?>>): List<String> {
    require(names.size == details.size) { "Each track needs its details" }
    val labels = names.toMutableList()
    val levels = details.maxOfOrNull { it.size } ?: 0
    for (level in 0 until levels) {
        for (same in labels.indices.groupBy { labels[it] }.values) {
            if (same.size < 2) continue
            if (same.map { details[it].getOrNull(level) }.distinct().size < 2) continue
            for (track in same) {
                details[track].getOrNull(level)?.let { labels[track] = "${labels[track]} · $it" }
            }
        }
    }
    val counted = HashMap<String, Int>()
    val totals = labels.groupingBy { it }.eachCount()
    return labels.map { label ->
        if (totals.getValue(label) < 2) {
            label
        } else {
            val number = counted.merge(label, 1, Int::plus)
            "$label ($number)"
        }
    }
}
