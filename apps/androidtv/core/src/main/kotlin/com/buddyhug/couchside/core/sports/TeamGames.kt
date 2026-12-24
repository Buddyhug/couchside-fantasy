package com.buddyhug.couchside.core.sports

import com.buddyhug.couchside.core.fantasy.BridgeProtocol
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.serialization.Serializable

/** One team's games on now and next, as the bridge answers `GET /sports/team` (docs/bridge-api.md). */
@Serializable
data class TeamGames(
    val team: String = "",
    val kind: String = "",
    val games: List<SportsGame> = emptyList(),
    val recent: SportsGame? = null,
    val matches: List<ChannelMatch> = emptyList(),
) {
    /** The game a banner features: the one on now, else the next, else the one that just finished. */
    val featured: SportsGame? get() = games.firstOrNull { it.isOn } ?: games.firstOrNull() ?: recent

    /** The featured game's channels on the bridge's sources, best first. */
    val channels: List<ChannelMatch>
        get() = featured?.let { game -> matches.filter { it.gameId == game.id }.sortedByDescending { it.confidence } }.orEmpty()

    companion object {
        fun decode(body: String): TeamGames? = try {
            BridgeProtocol.json.decodeFromString(serializer(), body)
        } catch (_: Exception) {
            null
        }

        private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
        private val CLOCK = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

        /** What a banner says about when: "LIVE 67' · 1–0", "Tonight 8:30 PM", "Tomorrow 8:30 PM", "Sat, Mar 28 · 8:30 PM", "Final 2–1". */
        fun when_(game: SportsGame, now: Instant, zone: ZoneId): String {
            val score = "${game.home.score}–${game.away.score}"
            return when {
                game.isOn -> "LIVE ${game.clock ?: game.detail} · $score".replace("  ", " ")
                game.isDone -> "Final $score"
                else -> {
                    val start = game.startTime?.atZone(zone) ?: return game.detail
                    val today = now.atZone(zone).toLocalDate()
                    val clock = CLOCK.format(start)
                    when (start.toLocalDate()) {
                        today -> if (start.hour >= 17) "Tonight $clock" else "Today $clock"
                        today.plusDays(1) -> "Tomorrow $clock"
                        else -> "${DAY.format(start)} · $clock"
                    }
                }
            }
        }
    }
}
