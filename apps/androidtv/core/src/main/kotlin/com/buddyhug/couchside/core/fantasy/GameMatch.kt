package com.buddyhug.couchside.core.fantasy

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Which of the week's games a channel is showing, from what its guide says is
 * on: a program whose title names both of a game's teams, by nickname
 * ("Eagles at Cowboys") or by place ("Philadelphia at Dallas"). Failing the
 * title, its description. Only a single game counts: when the words fit more
 * than one, as "Los Angeles at New York" can, it's none.
 *
 * Phase 2 needs this for the ON SCREEN tags. Phase 3's matching on the bridge,
 * which knows each source's channels, replaces it (HANDOFF 4.3).
 */
object GameMatch {
    /** Each team's place, as broadcasters name it, by ESPN's abbreviation. */
    private val places = mapOf(
        "ARI" to "Arizona", "ATL" to "Atlanta", "BAL" to "Baltimore", "BUF" to "Buffalo",
        "CAR" to "Carolina", "CHI" to "Chicago", "CIN" to "Cincinnati", "CLE" to "Cleveland",
        "DAL" to "Dallas", "DEN" to "Denver", "DET" to "Detroit", "GB" to "Green Bay",
        "HOU" to "Houston", "IND" to "Indianapolis", "JAX" to "Jacksonville", "KC" to "Kansas City",
        "LV" to "Las Vegas", "LAC" to "Los Angeles", "LAR" to "Los Angeles", "MIA" to "Miami",
        "MIN" to "Minnesota", "NE" to "New England", "NO" to "New Orleans", "NYG" to "New York",
        "NYJ" to "New York", "PHI" to "Philadelphia", "PIT" to "Pittsburgh", "SF" to "San Francisco",
        "SEA" to "Seattle", "TB" to "Tampa Bay", "TEN" to "Tennessee", "WSH" to "Washington",
        "WAS" to "Washington",
    )

    fun gameFor(title: String?, description: String?, games: Collection<Game>): Game? {
        val inTitle = words(title)
        val inBoth = words(listOfNotNull(title, description).joinToString(" "))
        for (text in listOf(inTitle, inBoth)) {
            if (text.isBlank()) continue
            only(games.filter { names(it.home, text) && names(it.away, text) })?.let { return it }
            only(games.filter { named(it.home, text) && named(it.away, text) })?.let { return it }
        }
        return null
    }

    private fun only(games: List<Game>): Game? = games.singleOrNull()

    /** The team's nickname is in [text]. */
    private fun names(team: TeamRef, text: String): Boolean = has(text, team.name)

    /** The team's nickname or its place is in [text]. */
    private fun named(team: TeamRef, text: String): Boolean =
        names(team, text) || places[team.abbr.uppercase(Locale.US)]?.let { has(text, it) } == true

    private fun has(text: String, phrase: String): Boolean {
        val words = phraseWords.getOrPut(phrase) { words(phrase) }
        return words.isNotBlank() && text.contains(words)
    }

    /**
     * The words of the team names and places asked about so far. The guide asks for every
     * program on the rows it shows, against each game, so they're worked out once, not each
     * time. Only names from the scoreboard and [places] go in, so it stays small.
     */
    private val phraseWords = ConcurrentHashMap<String, String>()

    /** What separates words. Compiled once: [words] runs for every program the guide shows. */
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    /** Lowercase words with single spaces between them, and a space at each end. */
    private fun words(text: String?): String {
        if (text.isNullOrBlank()) return ""
        val words = text.lowercase(Locale.US).split(separators).filter { it.isNotEmpty() }
        return if (words.isEmpty()) "" else words.joinToString(" ", prefix = " ", postfix = " ")
    }
}
