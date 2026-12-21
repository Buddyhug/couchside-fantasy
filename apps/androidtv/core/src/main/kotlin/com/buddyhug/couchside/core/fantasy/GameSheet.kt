package com.buddyhug.couchside.core.fantasy

import java.time.Instant
import java.time.ZoneId

/** One key play on the sheet, as a line of text. */
data class SheetPlay(val badge: String, val text: String, val points: String?, val mine: Boolean?)

/** One of the followed team's players in the game, with what he has so far. */
data class SheetPlayer(val name: String, val pos: String, val points: Double, val line: String?, val mine: Boolean)

/**
 * The stats sheet for one game (borrowed from DIRECTV's Sports Mode): score and situation,
 * the key plays so far, and the players of your matchup in it. Built from what the bridge
 * already sends, so it adds no feed. [plays] runs oldest first.
 */
data class GameSheet(
    val game: Game,
    val scoreLine: String,
    val statusLine: String,
    val situation: String?,
    val lineText: String?,
    val plays: List<SheetPlay>,
    val players: List<SheetPlayer>,
) {
    companion object {
        const val MAX_PLAYS = 8

        fun build(state: FantasyState, gameId: String, now: Instant, zone: ZoneId, showLines: Boolean = false): GameSheet? {
            val game = state.game(gameId) ?: return null
            val matchup = state.matchup
            val plays = state.plays
                .filter { it.gameId == gameId }
                .sortedBy { it.wallTime }
                .takeLast(MAX_PLAYS)
                .map { play ->
                    SheetPlay(
                        badge = when (play.kind) {
                            PlayKind.Score -> "🏈"
                            PlayKind.RedZone -> "🔴"
                            PlayKind.Turnover -> "🔄"
                            PlayKind.Big -> "💥"
                            PlayKind.Unknown -> "•"
                        },
                        text = play.text,
                        points = play.fantasyPoints?.let { (if (it >= 0) "+" else "") + String.format(java.util.Locale.US, "%.1f", it) },
                        mine = when (play.side) {
                            PlaySide.Me -> true
                            PlaySide.Opp -> false
                            else -> null
                        },
                    )
                }
            val players = buildList {
                matchup?.me?.startersIn(gameId)?.forEach { add(SheetPlayer(it.name, it.pos, it.points, it.line, mine = true)) }
                matchup?.opp?.startersIn(gameId)?.forEach { add(SheetPlayer(it.name, it.pos, it.points, it.line, mine = false)) }
            }
            return GameSheet(
                game = game,
                scoreLine = FantasyText.score(game),
                statusLine = FantasyText.clock(game, now, zone),
                situation = FantasyText.down(game),
                lineText = if (showLines) FantasyText.lineText(game) else null,
                plays = plays,
                players = players,
            )
        }
    }
}
