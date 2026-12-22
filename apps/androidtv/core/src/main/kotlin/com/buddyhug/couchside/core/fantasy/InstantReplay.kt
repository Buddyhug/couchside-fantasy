package com.buddyhug.couchside.core.fantasy

import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.core.guide.GuideProgram
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * Instant replay: a short clip of a play from the game's channel archive (Xtream "timeshift").
 * The archive can only start on a whole minute, so the clip starts at the minute before the play
 * and the player seeks [Clip.offsetMs] into it.
 */
object InstantReplay {
    /** How far before the play the clip starts, to cover ESPN's clock being a few seconds off. */
    const val LEAD_SECONDS = 20L

    /** How long the clip runs. */
    const val CLIP_SECONDS = 45L

    /** How long the countdown to going back to live shows before the end. */
    const val COUNTDOWN_SECONDS = 10L

    /** Providers' archives usually trail live by a minute or two. */
    const val ARCHIVE_LAG_SECONDS = 120L

    sealed interface Plan {
        /** [show] is what to ask the archive for, [offsetMs] how far into it the play starts, [clipMs] how long to watch. */
        data class Clip(val show: CatchupShow, val offsetMs: Long, val clipMs: Long) : Plan

        /** The archive hasn't got the play yet: try again in [seconds], or rewind the live picture. */
        data class TooRecent(val seconds: Long) : Plan

        /** The channel keeps no archive, or the play is older than it. */
        data object NoArchive : Plan
    }

    fun plan(playAt: Instant, now: Instant, archiveDays: Int): Plan {
        if (archiveDays <= 0 || playAt < now.minus(Duration.ofDays(archiveDays.toLong()))) return Plan.NoArchive
        val wait = Duration.between(now, playAt.plusSeconds(CLIP_SECONDS - LEAD_SECONDS + ARCHIVE_LAG_SECONDS)).seconds
        if (wait > 0) return Plan.TooRecent(wait)
        val from = playAt.minusSeconds(LEAD_SECONDS)
        val start = from.truncatedTo(ChronoUnit.MINUTES)
        val offsetMs = Duration.between(start, from).toMillis()
        val end = start.plusMillis(offsetMs + CLIP_SECONDS * 1000).truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES)
        val program = GuideProgram(title = "Instant replay", start = start, end = end)
        return Plan.Clip(CatchupShow(program, serverStart = null, hasArchive = true), offsetMs, CLIP_SECONDS * 1000)
    }

    /**
     * When the latest scoring play of [gameId] happened: ESPN's wall time of the newest one, or
     * [fallback] (when the change reached us) if the feed has none. Plays older than [MAX_AGE_SECONDS]
     * before [fallback] belong to an earlier score.
     */
    fun playTime(state: FantasyState, gameId: String, fallback: Instant): Instant {
        val at = state.plays
            .filter { it.gameId == gameId && it.kind == PlayKind.Score }
            .mapNotNull { runCatching { Instant.parse(it.wallTime) }.getOrNull() }
            .maxOrNull()
        return if (at != null && Duration.between(at, fallback).abs().seconds <= MAX_AGE_SECONDS) at else fallback
    }

    const val MAX_AGE_SECONDS = 180L

    /** Seconds until the clip is over at [positionMs], for the "Back to live in N" pill; null before the countdown. */
    fun backToLiveIn(positionMs: Long, offsetMs: Long, clipMs: Long): Int? {
        val left = (offsetMs + clipMs - positionMs).coerceAtLeast(0)
        return if (left <= COUNTDOWN_SECONDS * 1000) ((left + 999) / 1000).toInt() else null
    }

    fun isOver(positionMs: Long, offsetMs: Long, clipMs: Long) = positionMs >= offsetMs + clipMs
}
