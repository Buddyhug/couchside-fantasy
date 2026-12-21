package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.ChannelMatch
import java.text.Normalizer
import java.util.Locale

/** When the player shows the score of the game on screen, for any league. */
enum class ScoreBarMode(val label: String) {
    /** For a few seconds when you tune in, and when the score or the period changes. */
    Changes("When it changes"),
    Always("Always"),
    Off("Off"),
    ;

    fun next(): ScoreBarMode = entries[(ordinal + 1) % entries.size]
}

/** Finds the game a channel is showing, in any league, for the player's score bar. */
object ScoreBar {
    /** How long the bar stays after a change, and after the game ends. */
    const val CHANGE_MS = 10_000L
    const val FINAL_MS = 30_000L

    /**
     * The game on the channel on screen, or null. First the bridge's channel matches ([shows]
     * says whether one is this channel), then the [texts] the guide gives for what's on now (the
     * channel's name, the program's title and description), which is all a TV that isn't paired
     * has. Only a game that's on counts, since a channel carries several in a day; but the one
     * already showing ([current], a [SportsRow.key]) stays once it ends. Games with hidden scores never show.
     */
    fun game(
        state: SportsState,
        nflMatches: List<ChannelMatch>,
        texts: List<String?>,
        current: String? = null,
        shows: (ChannelMatch) -> Boolean,
    ): SportsGame? {
        val games = state.leagues.flatMap { it.games }
        val on = games.filter { it.isOn }
        val matched = state.leagues.flatMap { league ->
            val matches = if (league.league == SportsBoard.NFL) nflMatches else league.matches
            val byGame = matches.filter(shows).associateBy { it.gameId }
            league.games.mapNotNull { g -> byGame[g.id]?.takeIf { g.isOn }?.let { g to it } }
        }.maxByOrNull { (_, match) -> if (match.isManual) 2.0 else match.confidence }?.first
        val found = matched ?: byText(on, texts) ?: games.firstOrNull { key(it) == current && it.status == SportsStatus.Final }
        return found?.takeIf { !it.scoreHidden }
    }

    fun key(game: SportsGame): String = "${game.league}:${game.id}"

    /** Changes when the bar should come up again: the score, the period, a break or the end. */
    fun moment(game: SportsGame): String = listOf(key(game), game.away.score, game.home.score, game.period, game.status).joinToString("|")

    /** The one game whose two teams are both named. None when several fit: "New York at Boston" is a game in three leagues. */
    private fun byText(games: List<SportsGame>, texts: List<String?>): SportsGame? {
        val text = words(texts.filterNotNull().joinToString(" . "))
        if (text.isBlank()) return null
        return games.filter { names(it.home, text, false) && names(it.away, text, false) }.singleOrNull()
            ?: games.filter { names(it.home, text, true) && names(it.away, text, true) }.singleOrNull()
    }

    private fun names(team: SportsTeam, text: String, byPlace: Boolean): Boolean =
        listOfNotNull(team.displayName, team.name, team.location.takeIf { byPlace }).any { name -> name.isNotBlank() && text.contains(words(name)) }

    /** [text] as lowercase words with a space around each, so "Jets" isn't found in "Jetsons". */
    private fun words(text: String): String =
        " " + Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.US).replace(OTHER, " ").trim() + " "

    private val MARKS = Regex("\\p{M}+")
    private val OTHER = Regex("[^a-z0-9]+")
}
