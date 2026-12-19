package com.buddyhug.couchside.core.guide

import com.buddyhug.couchside.core.plus
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration as KotlinDuration

/** One program in a channel's guide. */
data class GuideProgram(
    val title: String,
    /** What the program is about, when the guide says. */
    val summary: String? = null,
    val start: Instant,
    val end: Instant,
) {
    /** Whether the program is on at [date]. */
    fun isOn(date: Instant): Boolean = start <= date && date < end

    /** How much of the program has gone by at [date], from 0 to 1. */
    fun progress(date: Instant): Double {
        val length = Duration.between(start, end).toMillis()
        if (length <= 0) return 0.0
        return (Duration.between(start, date).toMillis().toDouble() / length).coerceIn(0.0, 1.0)
    }
}

/** What's on a channel now, and what comes on after it. */
data class NowNext(
    /** The program on at the moment, if the guide knows one. */
    val now: GuideProgram?,
    /** The first program that starts after the moment. */
    val next: GuideProgram?,
) {
    /** True when the guide knows neither. */
    val isEmpty: Boolean get() = now == null && next == null

    companion object {
        /** Picks now and next out of a channel's programs, which can be in any order. */
        fun of(programs: List<GuideProgram>, date: Instant): NowNext {
            val sorted = programs.sortedBy { it.start }
            // When programs overlap, the one that started last is on.
            return NowNext(
                now = sorted.lastOrNull { it.isOn(date) },
                next = sorted.firstOrNull { it.start > date },
            )
        }
    }
}

/** A channel's programs, and when they're worth fetching again. */
data class ChannelGuide(val programs: List<GuideProgram>, val refreshAt: Instant) {
    /** What's on now and next at [date]. */
    fun nowNext(date: Instant): NowNext = NowNext.of(programs, date)

    companion object {
        /**
         * A guide fetched at [fetchedAt]. It's due again once its last program
         * starts, since nothing is known to come after that, but no sooner
         * than [minAge] after the fetch and no later than [maxAge]. An empty
         * guide waits the full [maxAge]: most channels without one never get
         * one.
         */
        fun fetched(
            programs: List<GuideProgram>,
            fetchedAt: Instant,
            minAge: KotlinDuration,
            maxAge: KotlinDuration,
        ): ChannelGuide {
            val latest = fetchedAt + maxAge
            val lastStart = programs.maxOfOrNull { it.start }
            val refreshAt = if (lastStart == null) latest else minOf(latest, maxOf(lastStart, fetchedAt + minAge))
            return ChannelGuide(programs, refreshAt)
        }
    }
}
