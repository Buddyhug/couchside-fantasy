package com.buddyhug.couchside.core

import kotlin.math.roundToInt

/**
 * Signal check: tells a starving stream from a Shield that can't keep up drawing it.
 * Pure logic, so the verdict is tested here; the player feeds it ExoPlayer's analytics.
 */
enum class SignalVerdict(val title: String, val detail: String) {
    Waiting("Waiting for the stream", "Nothing is playing yet."),
    Healthy("Healthy", "The stream is arriving in time and the Shield is drawing every frame."),
    StreamStarving("Stream starving", "The picture ran short of data. The feed or your connection is the problem, not the Shield."),
    ShieldStruggling("Shield struggling to render", "The data is there but frames are being dropped. Try a lower resolution, or software decoding off."),
}

/** One look at the player: what it is decoding, what has gone wrong lately, and how full its buffer is. */
data class SignalReading(
    val playing: Boolean,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val frameRate: Float = 0f,
    /** The screen's refresh rate, which follows the stream when Match Frame Rate is on. */
    val displayHz: Float = 0f,
    /** Frames dropped, and times the picture stopped to fill its buffer, in the last [SignalWindow.WINDOW_MS]. */
    val recentDropped: Int = 0,
    val recentRebuffers: Int = 0,
    val totalDropped: Int = 0,
    val totalRebuffers: Int = 0,
    /** Seconds of video ready to play. */
    val bufferMs: Long = 0,
    val buffering: Boolean = false,
    /** The stream's own declared bitrate, when it says, and what the network is measured to deliver. */
    val streamBitrateBps: Long = 0,
    val bandwidthBps: Long = 0,
)

object SignalCheck {
    const val LOW_BUFFER_MS = 1_500L

    /** Share of frames lost in the window that counts as the Shield falling behind. */
    const val DROP_SHARE = 0.03f

    fun verdict(r: SignalReading): SignalVerdict {
        if (!r.playing && r.totalRebuffers == 0 && !r.buffering) return SignalVerdict.Waiting
        val starving = r.buffering ||
            r.recentRebuffers > 0 ||
            (r.playing && r.bufferMs < LOW_BUFFER_MS) ||
            (r.streamBitrateBps > 0 && r.bandwidthBps in 1 until r.streamBitrateBps)
        // A starved picture also drops frames, so starving comes first.
        if (starving) return SignalVerdict.StreamStarving
        val fps = if (r.frameRate > 1f) r.frameRate else 30f
        val windowFrames = fps * SignalWindow.WINDOW_MS / 1000f
        if (r.recentDropped >= 3 && r.recentDropped >= windowFrames * DROP_SHARE) return SignalVerdict.ShieldStruggling
        return SignalVerdict.Healthy
    }

    /** `1080p60`, or null before the first frame's size is known. */
    fun resolutionLabel(r: SignalReading): String? {
        if (r.videoHeight <= 0) return null
        val fps = if (r.frameRate > 1f) rateText(r.frameRate) else ""
        return "${r.videoHeight}p$fps"
    }

    /** `59.94` or `60`, no trailing zeros. */
    fun rateText(hz: Float): String {
        val tenths = (hz * 100).roundToInt()
        return when {
            tenths % 100 == 0 -> (tenths / 100).toString()
            tenths % 10 == 0 -> "${tenths / 100}.${(tenths % 100) / 10}"
            else -> "${tenths / 100}.${(tenths % 100).toString().padStart(2, '0')}"
        }
    }

    /** `4.2 Mbps`, or null when unknown. */
    fun mbps(bps: Long): String? =
        if (bps <= 0) null else "%.1f Mbps".format(java.util.Locale.US, bps / 1_000_000.0)
}

/** Remembers drops and rebuffers with their times, so the verdict is about the last half minute and not the whole session. */
class SignalWindow {
    private val drops = ArrayDeque<Pair<Long, Int>>()
    private val rebuffers = ArrayDeque<Long>()

    fun recordDropped(nowMs: Long, frames: Int) {
        if (frames > 0) drops.addLast(nowMs to frames)
    }

    fun recordRebuffer(nowMs: Long) {
        rebuffers.addLast(nowMs)
    }

    fun recentDropped(nowMs: Long): Int {
        trim(nowMs)
        return drops.sumOf { it.second }
    }

    fun recentRebuffers(nowMs: Long): Int {
        trim(nowMs)
        return rebuffers.size
    }

    fun reset() {
        drops.clear()
        rebuffers.clear()
    }

    private fun trim(nowMs: Long) {
        val cutoff = nowMs - WINDOW_MS
        while (drops.isNotEmpty() && drops.first().first < cutoff) drops.removeFirst()
        while (rebuffers.isNotEmpty() && rebuffers.first() < cutoff) rebuffers.removeFirst()
    }

    companion object {
        const val WINDOW_MS = 30_000L
    }
}
