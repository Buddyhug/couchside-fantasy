package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import java.time.Instant

/** One tile in Red Zone multiview (HANDOFF §4.7). */
data class MultiviewTile(
    val game: Game,
    val mine: List<FantasyPlayer>,
    val opp: List<FantasyPlayer>,
    /** Best playable matched channel for this tile, or null if placeholder / unmatched. */
    val match: ChannelMatch?,
    /** True when this tile opens a live video stream (counts against stream limit). */
    val usesStream: Boolean,
    /** True when one of your starters in this game is in the red zone (or the game itself is). */
    val myRedZone: Boolean,
    val gameRedZone: Boolean,
)

/** Which tile currently owns audio, and until when a manual pick holds off auto-switching. */
data class MultiviewAudio(
    val activeGameId: String? = null,
    val manualHoldUntil: Instant? = null,
)

/**
 * Red Zone multiview tile selection and audio-follow logic (HANDOFF §4.7; mockup's `#mv`).
 * Pure logic so both the UI and tests read the same answers.
 */
object Multiview {
    const val MAX_TILES = 4
    const val MANUAL_HOLD_SECONDS = 30L

    /** Total simultaneous streams available across playable sources, capped at [MAX_TILES]. */
    fun streamLimit(sources: List<SourceConfig>): Int =
        sources
            .filter { it.kind != SourceKind.APP }
            .sumOf { (it.maxStreams ?: 1).coerceAtLeast(1) }
            .coerceIn(0, MAX_TILES)

    /**
     * Picks up to 4 tiles from the ranked games (your starters first). Live games with a
     * playable match consume a stream up to [maxStreams]; pregame games show as placeholders
     * that never consume a stream.
     */
    fun tiles(
        games: Collection<Game>,
        matchup: Matchup?,
        matches: List<ChannelMatch>,
        maxStreams: Int,
    ): List<MultiviewTile> {
        val ranked = FantasyGuide.cards(games, matchup, matches)
        val cap = maxStreams.coerceIn(0, MAX_TILES)
        var usedStreams = 0
        val out = ArrayList<MultiviewTile>(MAX_TILES)

        for (card in ranked) {
            if (out.size >= MAX_TILES) break
            val playableMatch = card.matches.firstOrNull { !it.sourceId.equals("app", ignoreCase = true) }
            val canStream = card.game.isOn && playableMatch != null && usedStreams < cap
            if (canStream) usedStreams++
            out += MultiviewTile(
                game = card.game,
                mine = card.mine,
                opp = card.opp,
                match = if (canStream) playableMatch else null,
                usesStream = canStream,
                myRedZone = card.mine.any { it.state == PlayerState.RedZone },
                gameRedZone = card.game.redZone,
            )
        }
        return out
    }

    /** Manually moves audio to [gameId], holding off auto-switching for 30 seconds. */
    fun selectManually(gameId: String, now: Instant): MultiviewAudio =
        MultiviewAudio(activeGameId = gameId, manualHoldUntil = now.plusSeconds(MANUAL_HOLD_SECONDS))

    /**
     * Chooses which streaming tile owns audio:
     * 1. Keep manual selection while its 30-second hold is active.
     * 2. Otherwise switch to a streaming tile where your starter is in the red zone.
     * 3. Otherwise switch to a streaming tile where the game is in the red zone.
     * 4. Otherwise keep the current streaming tile, or fall back to the first streaming tile.
     */
    fun pickAudio(current: MultiviewAudio, tiles: List<MultiviewTile>, now: Instant): MultiviewAudio {
        val streaming = tiles.filter { it.usesStream }
        if (streaming.isEmpty()) return MultiviewAudio()

        val holdActive = current.manualHoldUntil != null && now.isBefore(current.manualHoldUntil)
        if (holdActive && streaming.any { it.game.id == current.activeGameId }) {
            return current
        }

        val myRz = streaming.firstOrNull { it.myRedZone }
        if (myRz != null) return MultiviewAudio(activeGameId = myRz.game.id)

        val anyRz = streaming.firstOrNull { it.gameRedZone }
        if (anyRz != null) return MultiviewAudio(activeGameId = anyRz.game.id)

        if (streaming.any { it.game.id == current.activeGameId }) {
            return MultiviewAudio(activeGameId = current.activeGameId)
        }
        return MultiviewAudio(activeGameId = streaming.first().game.id)
    }
}
