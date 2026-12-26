package com.buddyhug.couchside.karaoke

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.karaoke.VoiceDot
import kotlin.math.abs

/** The singer's voice. */
internal val VOICE = Color(0xFF7FE7FF)

/** Where their voice has been, and their dot at rest: fainter, so the dot and its tail stand out. */
internal val VOICE_PAST = Color(0xFF4A8A9C)

/** Drawn, but not to be seen: with no color at all it wouldn't be drawn. */
internal val UNSEEN = VOICE.copy(alpha = 0.008f)

/**
 * [dot] at [nowX], with its tail behind it, on anything with times across ([x]) and pitches up ([y]). It waits
 * at [restY] until something is heard; at rest it's smaller and dimmer. No tail is drawn from before [fromMs].
 */
internal fun DrawScope.drawVoiceDot(dot: VoiceDot, nowX: Float, restY: Float, fromMs: Long, x: (Long) -> Float, y: (Float) -> Float) {
    val now = dot.now
    if (now == null) {
        // The first tail a Shield draws would hold it up for a few pictures, so one that can't be seen goes first.
        drawTail(listOf(Offset(nowX, restY), Offset(nowX + 4f, restY + 5f), Offset(nowX + 9f, restY)), listOf(0.5f, 0.8f, 1f), UNSEEN, nowX, nowX + 9f)
    } else {
        // From the dot back to where the tail ends: a leap, the start of the line, or its length.
        val points = ArrayList<Offset>()
        val near = ArrayList<Float>()
        var after: VoiceDot.Spot = now
        for (i in dot.tail.indices.reversed()) {
            val spot = dot.tail[i]
            if (spot.ms < fromMs || abs(spot.pitch - after.pitch) >= VoiceDot.LEAP) break
            points += Offset(x(spot.ms), y(spot.pitch))
            near += 1 - (now.ms - spot.ms).toFloat() / VoiceDot.TAIL_MS
            after = spot
        }
        if (points.size > 1) drawTail(points, near, VOICE.copy(alpha = now.glow), x(now.ms - VoiceDot.TAIL_MS), nowX)
    }
    val glow = now?.glow ?: 0f
    val here = Offset(nowX, now?.let { y(it.pitch) } ?: restY)
    drawCircle(VOICE.copy(alpha = 0.28f * glow), 12.dp.toPx(), here)
    drawCircle(lerp(VOICE_PAST, VOICE, glow), (5 + 2 * glow).dp.toPx(), here)
    drawCircle(Color.White.copy(alpha = 0.9f * glow), 2.5.dp.toPx(), here)
}

/** One shape through [points], as wide at each as it's [near] the dot, that fades from [toX] back to nothing at [fromX]. */
private fun DrawScope.drawTail(points: List<Offset>, near: List<Float>, color: Color, fromX: Float, toX: Float) {
    val path = Path()
    // Along one side and back along the other.
    fun side(i: Int, sign: Float) {
        val along = points[(i + 1).coerceAtMost(points.lastIndex)] - points[(i - 1).coerceAtLeast(0)]
        val length = along.getDistance().coerceAtLeast(0.01f)
        val half = (0.5f + 4 * near[i].coerceIn(0f, 1f)).dp.toPx() * sign
        val at = Offset(points[i].x - along.y / length * half, points[i].y + along.x / length * half)
        if (path.isEmpty) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
    }
    for (i in points.indices) side(i, 1f)
    for (i in points.indices.reversed()) side(i, -1f)
    path.close()
    drawPath(path, Brush.horizontalGradient(0f to color.copy(alpha = 0f), 0.5f to color.copy(alpha = color.alpha * 0.3f), 1f to color.copy(alpha = color.alpha * 0.9f), startX = fromX, endX = toX))
}
