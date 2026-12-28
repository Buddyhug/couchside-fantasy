package com.buddyhug.couchside.core

/** How much video a player keeps ahead, and how much it needs before it plays. */
data class BufferLimits(
    /** Below this it always loads more. */
    val minMs: Int,
    /** At this it stops loading, until it's back under [minMs]. */
    val maxMs: Int,
    /** What it waits for before it starts. */
    val startMs: Int,
    /** What it waits for after running dry. */
    val afterStallMs: Int,
    /** The most bytes kept ahead, whatever the times say. */
    val targetBytes: Int,
    /** Whether it may start sooner than [startMs] when the video comes in well faster than it plays (see [LoadRules]). */
    val quickStart: Boolean = true,
) {
    companion object {
        /** A preview, the small window or a tile in a multiview: a short stretch, light on memory and on the connection. */
        val SMALL = BufferLimits(8_000, 15_000, 2_000, 4_000, 10 * 1024 * 1024)

        /** The whole screen, as picked in Settings. Steady is for shaky providers, so it always waits its full time. */
        fun of(profile: BufferProfile) = BufferLimits(
            profile.minBufferMs,
            profile.maxBufferMs,
            profile.bufferForPlaybackMs,
            profile.bufferForPlaybackAfterRebufferMs,
            profile.targetBufferBytes,
            quickStart = profile != BufferProfile.STEADY,
        )
    }
}

/**
 * When a player loads more and when it may start: the rules of ExoPlayer's own load control, with two
 * things that one can't do. [limits] can change while a stream plays, so a preview goes full screen, and
 * back, on the stream it already has. And a stream that comes in at least twice as fast as it plays
 * starts with a second of it, not three: by the time that second has played, the rest is there.
 *
 * Pure logic, so it's tested here. Times are the media's own, in microseconds, except [nowMs].
 */
class LoadRules(limits: BufferLimits) {
    /** Read on the player's thread, changed from the main one. */
    @Volatile
    var limits: BufferLimits = limits

    /**
     * Whether what's playing keeps coming in faster than it plays, up to live: HLS and files do. A raw live
     * stream comes in as it's sent, so whatever it starts with is all it ever has against a stall.
     */
    @Volatile
    var fillsUp: Boolean = false

    /** Only a fresh, explicit live TS tune can opt in. Never shorten recovery. */
    @Volatile
    var fastLiveTs = false

    fun startupMs(): Int {
        val profile = limits
        return if (fastLiveTs && !fillsUp && profile == BALANCED) TS_START_MS else profile.startMs
    }

    /** When the first of the video came in, or null before it has. */
    @Volatile
    private var arrivingSinceMs: Long? = null

    private var loading = false

    /** A stream opened, or it jumped to another place: nothing of it has come in yet. */
    fun restart() {
        arrivingSinceMs = null
    }

    /** Some of the video came in. */
    fun arrived(nowMs: Long) {
        if (arrivingSinceMs == null) arrivingSinceMs = nowMs
    }

    /** Forgets it was loading, as when the player stops. */
    fun reset() {
        loading = false
        restart()
    }

    /** Whether to load on, with [bufferedUs] ahead in [bytes] of memory, playing at [speed]. */
    fun keepLoading(bufferedUs: Long, bytes: Int, speed: Float): Boolean {
        val limits = limits
        val full = bytes >= limits.targetBytes
        val maxUs = limits.maxMs * 1_000L
        var minUs = limits.minMs * 1_000L
        // Played faster, the same stretch runs out sooner.
        if (speed > 1f) minUs = minOf((minUs * speed.toDouble()).toLong(), maxUs)
        minUs = maxOf(minUs, 500_000L)
        if (bufferedUs < minUs) {
            loading = !full
        } else if (bufferedUs >= maxUs || full) {
            loading = false
        }
        return loading
    }

    /**
     * Whether there's enough to play. [afterStall] is true when it ran dry, and [liveOffsetUs] is how far
     * behind live it means to be, when the stream says.
     */
    fun mayStart(bufferedUs: Long, bytes: Int, speed: Float, afterStall: Boolean, liveOffsetUs: Long?, nowMs: Long): Boolean {
        val limits = limits
        val ahead = if (speed == 1f) bufferedUs else (bufferedUs / speed.toDouble()).toLong()
        var needUs = (if (afterStall) limits.afterStallMs else startupMs()) * 1_000L
        if (liveOffsetUs != null) needUs = minOf(needUs, liveOffsetUs / 2)
        return needUs <= 0 || ahead >= needUs || bytes >= limits.targetBytes || (!afterStall && mayStartQuickly(ahead, nowMs))
    }

    private fun mayStartQuickly(aheadUs: Long, nowMs: Long): Boolean {
        if (!limits.quickStart || !fillsUp || aheadUs < QUICK_START_US) return false
        val since = arrivingSinceMs ?: return false
        return aheadUs >= (nowMs - since) * 1_000L * QUICK_START_SPEED
    }

    companion object {
        private val BALANCED = BufferLimits.of(BufferProfile.BALANCED)
        const val TS_START_MS = 600

        /** What a quick start waits for. */
        const val QUICK_START_US = 1_000_000L

        /** How many times faster than it plays the video has to come in for a quick start. */
        const val QUICK_START_SPEED = 2
    }
}
