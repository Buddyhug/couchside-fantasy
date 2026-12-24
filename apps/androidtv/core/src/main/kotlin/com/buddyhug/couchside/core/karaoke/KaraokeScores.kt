package com.buddyhug.couchside.core.karaoke

import kotlinx.serialization.Serializable

/** A song sung to its end in Sing mode, for the scoreboard. */
@Serializable
data class KaraokeScore(
    val singer: String,
    val title: String,
    val artist: String = "",
    /** Out of 10,000 ([SingScorer]). */
    val score: Int,
    /** When it was sung, in ms since 1970. */
    val at: Long = 0,
    val duet: Boolean = false,
) {
    /** "Neon Harbor · The Midnight Fleet" */
    val song: String get() = if (artist.isBlank()) title else "$title · $artist"

    private fun sameTurn(other: KaraokeScore): Boolean =
        singer.equals(other.singer, ignoreCase = true) && title.equals(other.title, ignoreCase = true) && artist.equals(other.artist, ignoreCase = true)

    companion object {
        /** How many a profile keeps. */
        const val MAX = 50

        private val BEST_FIRST = compareByDescending<KaraokeScore> { it.score }.thenBy { it.at }

        /** [scores] with [new] in it, best first. Each singer's best try at a song counts, not every try. */
        fun adding(scores: List<KaraokeScore>, new: KaraokeScore): List<KaraokeScore> {
            if (scores.any { it.sameTurn(new) && it.score >= new.score }) return scores
            return (scores.filterNot { it.sameTurn(new) } + new).sortedWith(BEST_FIRST).take(MAX)
        }

        /** Every profile's scores on one board. */
        fun together(boards: List<List<KaraokeScore>>): List<KaraokeScore> = boards.flatten().sortedWith(BEST_FIRST).take(MAX)
    }
}
