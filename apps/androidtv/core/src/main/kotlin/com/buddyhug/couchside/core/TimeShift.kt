package com.buddyhug.couchside.core

/**
 * How far behind live the picture is after a pause or a skip back (TiviMate's pause and rewind
 * live TV). It's the player's own count, so the spoiler shield can hold scores for as long: a
 * paused game shouldn't tell you what happens next.
 *
 * [behindMs] is the gap when the clock last stopped counting; while paused it keeps growing from
 * [pausedAtMs]. Immutable: every move gives a new value.
 */
data class TimeShift(val behindMs: Long = 0L, val pausedAtMs: Long? = null) {
    val isPaused: Boolean get() = pausedAtMs != null

    /** Behind live at [nowMs], growing while paused. */
    fun behindMs(nowMs: Long): Long = behindMs + (pausedAtMs?.let { (nowMs - it).coerceAtLeast(0L) } ?: 0L)

    /** Whole seconds behind live at [nowMs]. */
    fun behindSec(nowMs: Long): Int = (behindMs(nowMs) / 1000L).toInt()

    /** True once the picture is a few seconds or more behind live. */
    fun isBehind(nowMs: Long): Boolean = behindMs(nowMs) >= MIN_SHIFT_MS

    fun pause(nowMs: Long): TimeShift = if (isPaused) this else copy(pausedAtMs = nowMs)

    fun resume(nowMs: Long): TimeShift = copy(behindMs = behindMs(nowMs), pausedAtMs = null)

    /** Skipped [ms] back (the player was at the live edge or behind it). */
    fun back(nowMs: Long, ms: Long): TimeShift = copy(behindMs = behindMs(nowMs) + ms, pausedAtMs = pausedAtMs?.let { nowMs })

    /** Skipped [ms] forward, never past live. */
    fun forward(nowMs: Long, ms: Long): TimeShift =
        copy(behindMs = (behindMs(nowMs) - ms).coerceAtLeast(0L), pausedAtMs = pausedAtMs?.let { nowMs })

    /** Back at the live edge. */
    fun live(): TimeShift = TimeShift()

    companion object {
        const val MIN_SHIFT_MS = 3_000L
        const val SKIP_MS = 15_000L
    }
}
