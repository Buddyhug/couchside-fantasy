package com.buddyhug.couchside.core

import kotlin.math.abs
import kotlin.math.roundToInt

/** When the TV's refresh rate is switched to match the video. A switch blanks the screen for a second or two. */
enum class FrameRateMatching(val key: String, val label: String) {
    OFF("off", "Off"),
    MOVIES("movies", "Movies & Shows"),
    ALL("all", "Everything"),
    ;

    fun next(): FrameRateMatching = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromKey(key: String?): FrameRateMatching = entries.firstOrNull { it.key == key } ?: MOVIES
    }
}

/** A screen mode: [id] as Android numbers it. */
data class ScreenMode(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

object FrameRate {
    private val standard = floatArrayOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)

    /**
     * The frame rate of a video from its frames' presentation times, in microseconds, in the
     * order they were shown: the average gap, snapped to a broadcast rate. Null with too few
     * frames, or when the average is far from every rate. A jump (a seek) is left out.
     */
    fun measure(timesUs: LongArray): Float? {
        if (timesUs.size < MIN_FRAMES) return null
        var total = 0L
        var count = 0
        for (i in 1 until timesUs.size) {
            val gap = timesUs[i] - timesUs[i - 1]
            if (gap in 1..MAX_GAP_US) {
                total += gap
                count++
            }
        }
        if (count < MIN_FRAMES - 1) return null
        return snap(count * 1_000_000f / total)
    }

    /** [fps] as the broadcast rate it is, or null when it's none of them. */
    fun snap(fps: Float): Float? {
        val nearest = standard.minBy { abs(it - fps) }
        // 23.976 and 24 are a thousandth apart, so the nearest one wins inside a wider net.
        return nearest.takeIf { abs(it - fps) <= it * 0.01f }
    }

    /**
     * The mode to switch to for video at [fps], or null to leave the screen as it is: the
     * same size as [current], refreshing a whole number of times per frame. The exact rate is
     * preferred (59.94 for 29.97, not 60), then the fastest.
     */
    fun modeFor(fps: Float, current: ScreenMode, modes: List<ScreenMode>): ScreenMode? {
        if (fps <= 0f) return null
        fun error(mode: ScreenMode): Float? {
            val times = (mode.refreshRate / fps).roundToInt()
            if (times < 1) return null
            val off = abs(mode.refreshRate - times * fps) / mode.refreshRate
            // 0.15% lets 60 Hz stand in for 59.94, and 24 for 23.976.
            return off.takeIf { it <= 0.0015f }
        }
        val fits = modes
            .filter { it.width == current.width && it.height == current.height }
            .mapNotNull { mode -> error(mode)?.let { mode to it } }
        val best = fits.minWithOrNull(
            compareBy<Pair<ScreenMode, Float>> { (it.second * 2000).roundToInt() }.thenByDescending { it.first.refreshRate },
        )?.first ?: return null
        val now = error(current)
        // Already smooth, and no closer to the exact rate by switching.
        if (now != null && (now * 2000).roundToInt() <= (error(best)!! * 2000).roundToInt()) return null
        return best
    }

    private const val MIN_FRAMES = 48
    private const val MAX_GAP_US = 100_000L
}
