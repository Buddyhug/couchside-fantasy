package com.buddyhug.couchside.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.buddyhug.couchside.R

@OptIn(ExperimentalTextApi::class)
private fun quicksand(weight: FontWeight, drawn: Int) =
    Font(R.font.quicksand, weight, variationSettings = FontVariation.Settings(FontVariation.weight(drawn)))

/** The app's typeface, one variable font. Drawn a step heavier than asked, since thin strokes get lost across a room. */
val Quicksand = FontFamily(
    quicksand(FontWeight.Normal, 500),
    quicksand(FontWeight.Medium, 600),
    quicksand(FontWeight.SemiBold, 650),
    quicksand(FontWeight.Bold, 700),
)

/** True inside a [FocusSurface] that's cream because the remote is on it. */
internal val LocalOnCream = compositionLocalOf { false }

/**
 * [Palette]'s text colors for what's inside a [FocusSurface]: the same as the palette's until the
 * remote is on it, then dark ones that read on cream.
 */
object RowInk {
    val text: Color @Composable @ReadOnlyComposable get() = pick(Palette.text, Palette.ink)
    val mute: Color @Composable @ReadOnlyComposable get() = pick(Palette.mute, Palette.ink.copy(alpha = 0.74f))
    val dim: Color @Composable @ReadOnlyComposable get() = pick(Palette.dim, Palette.ink.copy(alpha = 0.64f))
    val accent: Color @Composable @ReadOnlyComposable get() = pick(Palette.accent, onCream(Palette.accent))
    val accent2: Color @Composable @ReadOnlyComposable get() = pick(Palette.accent2, onCream(Palette.accent2))
    val hot: Color @Composable @ReadOnlyComposable get() = pick(Palette.hot, Color(0xFFB4173A))
    val gold: Color @Composable @ReadOnlyComposable get() = pick(Palette.gold, Color(0xFF7D5400))
    val line: Color @Composable @ReadOnlyComposable get() = pick(Palette.line, Palette.ink.copy(alpha = 0.18f))

    @Composable
    @ReadOnlyComposable
    private fun pick(onDark: Color, onCream: Color) = if (LocalOnCream.current) onCream else onDark

    /** A team's color, dark enough to read on cream. */
    private fun onCream(color: Color) = lerp(color, Palette.ink, 0.62f)
}

/** Soft patches of color on a dark ground, behind every screen but the players. */
fun Modifier.colorWash(): Modifier = drawWithCache {
    class Patch(val brush: Brush, val topLeft: Offset, val size: Size)

    fun patch(color: Color, x: Float, y: Float, radius: Float): Patch {
        val center = Offset(size.width * x, size.height * y)
        val reach = size.width * radius
        // Only as large as the patch, so the Shield doesn't fill the whole screen once for each.
        return Patch(
            Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center, reach),
            Offset(center.x - reach, center.y - reach),
            Size(reach * 2, reach * 2),
        )
    }
    val patches = listOf(
        patch(Color(0xFF1F4A5C), 0.08f, 0.18f, 0.34f),
        patch(Color(0xFF5A2E3C), 0.62f, 0.06f, 0.36f),
        patch(Color(0xFF4A2850), 0.90f, 0.92f, 0.38f),
        patch(Color(0xFF3D4A2A), 0.35f, 0.96f, 0.30f),
    )
    onDrawBehind {
        drawRect(Palette.background)
        patches.forEach { drawRect(it.brush, it.topLeft, it.size) }
    }
}

/** Each icon's path, read from its data once for the whole app. Nothing changes a path after that. */
private val iconPaths = HashMap<String, Path>()

/** An icon drawn from path data on a 24×24 grid, as lines or [filled]. */
@Composable
fun LineIcon(pathData: String, size: Dp, color: Color, modifier: Modifier = Modifier, filled: Boolean = false) {
    val path = remember(pathData) { iconPaths.getOrPut(pathData) { PathParser().parsePathString(pathData).toPath() } }
    Canvas(modifier.size(size)) {
        scale(this.size.width / 24f, pivot = Offset.Zero) {
            drawPath(path, color, style = if (filled) Fill else Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
