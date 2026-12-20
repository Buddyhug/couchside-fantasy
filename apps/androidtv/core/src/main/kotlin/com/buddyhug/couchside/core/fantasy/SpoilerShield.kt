package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.SourceKind
import java.time.Instant
import java.time.format.DateTimeParseException
import kotlin.math.abs

/**
 * Stream-delay alignment / spoiler shield (HANDOFF §4.5): holds incoming plays and
 * play-linked chat messages until `wallTime + streamDelaySec` so a slower IPTV stream
 * isn't spoiled by a faster antenna or feed. Own messages are never held.
 */
object SpoilerShield {
    const val DEFAULT_IPTV_DELAY_SEC = 35
    const val DEFAULT_M3U_DELAY_SEC = 5

    /** Default stream delay by source kind when neither calibration nor HLS PROGRAM-DATE-TIME is available. */
    fun defaultDelaySec(kind: SourceKind): Int = when (kind) {
        SourceKind.XTREAM -> DEFAULT_IPTV_DELAY_SEC
        SourceKind.M3U -> DEFAULT_M3U_DELAY_SEC
        SourceKind.APP -> 0
    }

    /** Effective stream delay in seconds: manual override > measured HLS delay > per-source default. */
    fun effectiveDelaySec(
        enabled: Boolean,
        overrideSec: Int,
        measuredSec: Int?,
        kind: SourceKind,
    ): Int {
        if (!enabled) return 0
        if (overrideSec > 0) return overrideSec
        if (measuredSec != null && measuredSec >= 0) return measuredSec
        return defaultDelaySec(kind)
    }

    /** Whether an event stamped at [wallTime] is ready to show at [now] given [delaySec]. */
    fun isReleased(wallTime: String, delaySec: Int, now: Instant, isOwn: Boolean = false): Boolean {
        if (isOwn || delaySec <= 0) return true
        val stamped = try {
            Instant.parse(wallTime)
        } catch (_: DateTimeParseException) {
            return true
        }
        return !stamped.plusSeconds(delaySec.toLong()).isAfter(now)
    }

    /**
     * Filters chat messages until the stream catches up, never holding own messages.
     * When [holdAllOthers] is true (Universal Spoiler Shield), plain Trash Talk and
     * GroupMe messages from others are held too so "TD!!" texts never beat the video.
     */
    fun visibleMessages(
        messages: List<ChatMessage>,
        myTeamId: String?,
        delaySec: Int,
        now: Instant,
        holdAllOthers: Boolean = false,
    ): List<ChatMessage> = messages.filter { msg ->
        val isOwn = myTeamId != null && msg.userId == myTeamId
        if (!holdAllOthers && msg.refPlayId == null) true
        else isReleased(msg.wallTime, delaySec, now, isOwn = isOwn)
    }

    /** Filters bridge plays until the stream catches up. */
    fun visiblePlays(plays: List<Play>, delaySec: Int, now: Instant): List<Play> =
        plays.filter { isReleased(it.wallTime, delaySec, now) }

    /** Filters scoring point-change entries until the stream catches up. */
    fun visibleChanges(changes: List<PointsChange>, delaySec: Int, now: Instant): List<PointsChange> {
        if (delaySec <= 0) return changes
        return changes.filter { !it.at.plusSeconds(delaySec.toLong()).isAfter(now) }
    }

    /** Estimates stream delay in seconds from a snap calibration tap, clamped to 0..180s. */
    fun calibrateSnap(feedSnapAt: Instant, pressedAt: Instant): Int {
        val diff = pressedAt.epochSecond - feedSnapAt.epochSecond
        return diff.toInt().coerceIn(0, 180)
    }

    /** Human-readable delay comparison for presence ("12 s ahead of you" / "8 s behind you"). */
    fun presenceDelta(myDelaySec: Int, otherDelaySec: Int?): String? {
        if (otherDelaySec == null) return null
        val diff = myDelaySec - otherDelaySec
        if (abs(diff) < 3) return null
        return if (diff > 0) "$diff s ahead of you" else "${-diff} s behind you"
    }
}

/**
 * Universal Spoiler Shield timeline buffer: records timestamped snapshots of [Matchup]
 * and per-game [Game] states as they arrive from the bridge, and serves the delayed view
 * matching `streamDelaySec + pauseExtraSec` so scores, win probabilities, red-zone badges,
 * scorebugs, and GroupMe/Trash Talk stay aligned with a delayed IPTV broadcast.
 */
class SpoilerBuffer(private val maxHistoryPerStream: Int = 120) {
    private data class Stamped<T>(val arrivedAt: Instant, val value: T)

    private var matchupKey: String? = null
    private val matchupHistory = ArrayDeque<Stamped<Matchup>>()
    private val gameHistory = HashMap<String, ArrayDeque<Stamped<Game>>>()
    /** Each followed team's matchups (HANDOFF 4.10), so the switcher and its alerts are shielded too. */
    private val teamHistory = HashMap<String, Pair<String, ArrayDeque<Stamped<Matchup>>>>()

    /** Records the latest raw state arrived at [arrivedAt]. Safe to call repeatedly with identical state. */
    fun record(state: FantasyState, arrivedAt: Instant) {
        val matchup = state.matchup
        if (matchup == null) {
            matchupKey = null
            matchupHistory.clear()
        } else {
            val key = "${matchup.week}|${matchup.me.teamId}|${matchup.opp.teamId}"
            if (key != matchupKey) {
                matchupKey = key
                matchupHistory.clear()
                // Seed the new matchup immediately so the TV never blanks out for 35s on connect/switch.
                matchupHistory.addLast(Stamped(Instant.EPOCH, matchup))
            } else if (matchupHistory.lastOrNull()?.value != matchup) {
                matchupHistory.addLast(Stamped(arrivedAt, matchup))
                while (matchupHistory.size > maxHistoryPerStream) matchupHistory.removeFirst()
            }
        }

        teamHistory.keys.retainAll(state.teams.map { it.teamKey }.toSet())
        for (team in state.teams) {
            val m = team.matchup
            if (m == null) {
                teamHistory.remove(team.teamKey)
                continue
            }
            val key = "${m.week}|${m.me.teamId}|${m.opp.teamId}"
            val held = teamHistory[team.teamKey]
            if (held == null || held.first != key) {
                teamHistory[team.teamKey] = key to ArrayDeque<Stamped<Matchup>>().also { it.addLast(Stamped(Instant.EPOCH, m)) }
            } else if (held.second.lastOrNull()?.value != m) {
                held.second.addLast(Stamped(arrivedAt, m))
                while (held.second.size > maxHistoryPerStream) held.second.removeFirst()
            }
        }

        val currentGameIds = state.games.keys
        gameHistory.keys.retainAll(currentGameIds)
        for ((id, game) in state.games) {
            val queue = gameHistory.getOrPut(id) {
                ArrayDeque<Stamped<Game>>().also { it.addLast(Stamped(Instant.EPOCH, game)) }
            }
            if (queue.lastOrNull()?.value != game) {
                queue.addLast(Stamped(arrivedAt, game))
                while (queue.size > maxHistoryPerStream) queue.removeFirst()
            }
        }
    }

    /** Returns the spoiler-safe view of [raw] at [now] given [delaySec] and any accumulated [pauseExtraSec]. */
    fun displayed(
        raw: FantasyState,
        delaySec: Int,
        now: Instant,
        pauseExtraSec: Int = 0,
    ): FantasyState {
        val totalDelay = (delaySec + pauseExtraSec).coerceAtLeast(0)
        if (totalDelay <= 0) return raw

        val cutoff = now.minusSeconds(totalDelay.toLong())
        val shownMatchup = matchupHistory.lastOrNull { !it.arrivedAt.isAfter(cutoff) }?.value
            ?: matchupHistory.firstOrNull()?.value
            ?: raw.matchup

        val shownGames = if (gameHistory.isEmpty()) {
            raw.games
        } else {
            raw.games.mapValues { (id, latest) ->
                val queue = gameHistory[id]
                queue?.lastOrNull { !it.arrivedAt.isAfter(cutoff) }?.value
                    ?: queue?.firstOrNull()?.value
                    ?: latest
            }
        }

        val shownTeams = raw.teams.map { team ->
            val queue = teamHistory[team.teamKey]?.second ?: return@map team
            team.copy(matchup = queue.lastOrNull { !it.arrivedAt.isAfter(cutoff) }?.value ?: queue.firstOrNull()?.value ?: team.matchup)
        }

        val shownPlays = SpoilerShield.visiblePlays(raw.plays, totalDelay, now)
        val shownChanges = SpoilerShield.visibleChanges(raw.changes, totalDelay, now)
        val shownChat = SpoilerShield.visibleMessages(
            messages = raw.chat,
            myTeamId = raw.following?.teamId,
            delaySec = totalDelay,
            now = now,
            holdAllOthers = true,
        )
        val hiddenChatCount = (raw.chat.size - shownChat.size).coerceAtLeast(0)
        val shownUnread = (raw.unreadChat - hiddenChatCount).coerceAtLeast(0)

        // The player asks for this view every second while the overlay shows. Each piece that
        // reads the same as last time is handed back as the same object, and the whole view too
        // when nothing moved, so Compose skips the panel, lineups and scorebug instead of
        // redrawing all of them every second over the video.
        val last = lastShown
        val shown = raw.copy(
            matchup = same(shownMatchup, last?.matchup),
            teams = same(shownTeams, last?.teams),
            games = same(shownGames, last?.games),
            plays = same(shownPlays, last?.plays),
            changes = same(shownChanges, last?.changes),
            chat = same(shownChat, last?.chat),
            unreadChat = shownUnread,
        )
        if (last != null && shown == last) return last
        lastShown = shown
        return shown
    }

    /** The view [displayed] gave last, handed back while it reads the same. */
    private var lastShown: FantasyState? = null

    /** [previous] when it reads the same as [current], so the caller keeps one object. */
    private fun <T> same(current: T, previous: T?): T = if (previous != null && previous == current) previous else current

    fun clear() {
        lastShown = null
        matchupKey = null
        matchupHistory.clear()
        gameHistory.clear()
        teamHistory.clear()
    }
}
