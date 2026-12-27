package com.buddyhug.couchside.core.playback

/** Stateless decisions shared by the Media3 loader threads and player callbacks. */
object Recovery {
    private val delays = longArrayOf(500, 1_000, 1_500, 2_000, 3_000, 4_000)
    val loadLimit: Int get() = delays.size

    private fun permanent(status: Int?) =
        status != null && status in 400..499 && status != 408 && status != 429

    /** Media3 counts failures from one. Null means do not retry this load. */
    fun delayMs(failures: Int, status: Int?, invalid: Boolean): Long? =
        if (invalid || permanent(status) || failures !in 1..loadLimit) null else delays[failures - 1]

    enum class Action { STOP, FORCE_HLS, OTHER_FORMAT, RECONNECT }

    /** The caller can offer at most one distinct alternate URL for this exact live stream. */
    fun afterError(
        status: Int?,
        hasPlayed: Boolean,
        canForceHls: Boolean,
        hasAlternate: Boolean,
        recoverable: Boolean,
        behindLiveWindow: Boolean,
    ): Action = when {
        permanent(status) && status != 404 -> Action.STOP
        status == 404 -> if (!hasPlayed && hasAlternate) Action.OTHER_FORMAT else Action.STOP
        behindLiveWindow -> Action.RECONNECT
        !hasPlayed && canForceHls -> Action.FORCE_HLS
        !hasPlayed && hasAlternate && status != 429 -> Action.OTHER_FORMAT
        hasPlayed && recoverable -> Action.RECONNECT
        else -> Action.STOP
    }
}

/**
 * Per selection, main thread only. Neither a new segment nor a different format
 * restarts the clock. Only advancing playback, an intentional pause or leaving
 * the foreground interrupts a continuous wait.
 */
class RecoveryBudget {
    private val reconnects = ArrayDeque<Long>()
    private var waitingSince: Long? = null
    private var lastPosition: Long? = null

    fun reconnect(now: Long): Boolean {
        while (reconnects.isNotEmpty() && now - reconnects.first() >= WINDOW_MS) reconnects.removeFirst()
        if (expired(now) || reconnects.size >= MAX_RECONNECTS) return false
        reconnects.addLast(now)
        return true
    }

    fun arm(now: Long) {
        if (waitingSince == null) waitingSince = now
        lastPosition = null
    }

    /** Supply a position only while actually playing. READY or a seek alone isn't progress. */
    fun sample(now: Long, playingPosition: Long?) {
        val previous = lastPosition
        if (previous != null && playingPosition != null && playingPosition > previous) waitingSince = now
        lastPosition = playingPosition
    }

    fun expired(now: Long): Boolean = waitingSince?.let { now - it >= LIMIT_MS } == true

    fun suspendClock() {
        waitingSince = null
        lastPosition = null
    }

    companion object {
        const val LIMIT_MS = 20_000
        private const val WINDOW_MS = 120_000L
        private const val MAX_RECONNECTS = 5
    }
}
