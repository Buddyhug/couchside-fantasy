package com.buddyhug.couchside.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.sports.DriveBar
import com.buddyhug.couchside.core.sports.DriveChart
import com.buddyhug.couchside.core.sports.SportsDrives
import com.buddyhug.couchside.core.sports.SportsGame
import kotlinx.coroutines.delay

private val GRASS = Color(0xFF1B3F2E)
private val GRASS_LINE = Color(0x33FFFFFF)
private val GLASS = Color(0xCC2B2D37)
private val SOFT = Color(0xFFC6C8D2)

/** How often a live game's drives are read again. The bridge keeps ESPN's answer 15 seconds. */
private const val REFRESH_MS = 20_000L

/** Football games with a start to chart: ESPN has drives once the ball is kicked. */
internal fun SportsGame.hasDriveChart(): Boolean =
    (league == "nfl" || league == "ncaaf") && !scoreHidden &&
        status != com.buddyhug.couchside.core.sports.SportsStatus.Pre &&
        status != com.buddyhug.couchside.core.sports.SportsStatus.Unknown &&
        status != com.buddyhug.couchside.core.sports.SportsStatus.Postponed

/**
 * The drive chart of a football game's page: a field with the ball on it while a drive is on,
 * then each drive as an arrow from where it started to where it ended, newest first. Read from
 * the bridge when the page opens and every 20 seconds while the game is on.
 */
@Composable
internal fun DriveChartShelf(game: SportsGame, load: suspend (league: String, game: String) -> SportsDrives?) {
    var drives by remember(game.id) { mutableStateOf<SportsDrives?>(null) }
    var failed by remember(game.id) { mutableStateOf(false) }
    val on = game.isOn
    LaunchedEffect(game.id, on) {
        while (true) {
            val got = load(game.league, game.id)
            if (got != null) drives = got
            failed = got == null && drives == null
            if (!on && got != null) break
            delay(if (got == null) 60_000L else REFRESH_MS)
        }
    }
    val chart = drives?.let { DriveChart.build(it, game.away.abbr, game.home.abbr) }
    if (chart == null || chart.bars.isEmpty()) {
        // Nothing to draw: say so only when the bridge can't give it, never a blank shelf.
        if (failed) Text("Drive chart isn't available for this game yet.", color = SOFT, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 48.dp))
        return
    }
    val away = teamInk(game.away.color, Color(0xFF8FB8FF))
    val home = teamInk(game.home.color, Color(0xFFFFB86B))
    Column(Modifier.padding(horizontal = 48.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Drive chart", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(if (on) "updates as the game goes" else "", color = SOFT, fontSize = 13.sp)
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(GLASS).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("▶ ${game.away.abbr} drives this way", color = away, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("${game.home.abbr} drives this way ◀", color = home, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            // The whole field, with the ball while a drive is on and the latest drive's path otherwise.
            val focus = chart.ball ?: chart.bars.first()
            DriveField(focus, awayInk = away, homeInk = home, awayAbbr = game.away.abbr, homeAbbr = game.home.abbr, height = 76.dp, ball = chart.ball != null)
            Text(
                listOfNotNull(
                    focus.abbr + (if (chart.ball != null) " have the ball" else " last drive"),
                    focus.headline.takeIf { it.isNotBlank() && chart.ball == null },
                    game.downDistance?.takeIf { chart.ball != null && it.isNotBlank() },
                ).joinToString(" · "),
                color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            for (bar in chart.bars.drop(if (chart.ball != null) 0 else 1)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(bar.abbr, color = if (bar.isAway) away else home, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.width(48.dp))
                    DriveField(bar, awayInk = away, homeInk = home, awayAbbr = game.away.abbr, homeAbbr = game.home.abbr, height = 26.dp, ball = false, modifier = Modifier.weight(1f))
                    Column(Modifier.width(300.dp)) {
                        Text(bar.headline, color = resultInk(bar), fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(bar.detail, color = SOFT, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveField(
    bar: DriveBar,
    awayInk: Color,
    homeInk: Color,
    awayAbbr: String,
    homeAbbr: String,
    height: androidx.compose.ui.unit.Dp,
    ball: Boolean,
    modifier: Modifier = Modifier.fillMaxWidth(),
) {
    val ink = if (bar.isAway) awayInk else homeInk
    val mark = resultInk(bar)
    Canvas(modifier.height(height).clip(RoundedCornerShape(6.dp))) {
        // 120 yards across: a 10-yard end zone, 100 of field, a 10-yard end zone.
        fun x(yd: Int): Float = size.width * (10 + yd) / 120f
        drawRect(GRASS)
        drawRect(awayInk.copy(alpha = 0.35f), Offset.Zero, Size(x(0), size.height))
        drawRect(homeInk.copy(alpha = 0.35f), Offset(x(100), 0f), Size(size.width - x(100), size.height))
        for (yd in 10..90 step 10) {
            drawLine(GRASS_LINE, Offset(x(yd), 0f), Offset(x(yd), size.height), strokeWidth = if (yd == 50) 3f else 1.5f)
        }
        val mid = size.height / 2
        val width = (size.height * 0.16f).coerceAtLeast(3f)
        if (ball) {
            // Only where the ball is, with the drive's path behind it.
            drawLine(ink.copy(alpha = 0.55f), Offset(x(bar.from), mid), Offset(x(bar.to), mid), strokeWidth = width)
            drawCircle(Color.White, size.height * 0.2f, Offset(x(bar.to), mid))
            drawCircle(ink, size.height * 0.12f, Offset(x(bar.to), mid))
        } else {
            drawLine(ink, Offset(x(bar.from), mid), Offset(x(bar.to), mid), strokeWidth = width)
            drawCircle(ink, width * 1.1f, Offset(x(bar.from), mid))
            arrowHead(Offset(x(bar.to), mid), forward = bar.to >= bar.from, color = ink, size = size.height * 0.28f)
            drawCircle(mark, size.height * 0.14f, Offset(x(bar.to) + if (bar.to >= bar.from) size.height * 0.3f else -size.height * 0.3f, mid))
        }
    }
}

private fun DrawScope.arrowHead(tip: Offset, forward: Boolean, color: Color, size: Float) {
    val dir = if (forward) -1f else 1f
    val path = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(tip.x + dir * size, tip.y - size * 0.6f)
        lineTo(tip.x + dir * size, tip.y + size * 0.6f)
        close()
    }
    drawPath(path, color)
}

/** A team's color, lightened so it reads on dark grass. */
private fun teamInk(hex: String?, fallback: Color): Color {
    val c = hex?.takeIf { it.length == 6 }?.toLongOrNull(16)?.let { Color(0xFF000000 or it) } ?: return fallback
    return lerp(c, Color.White, 0.45f)
}

private fun resultInk(bar: DriveBar): Color = when (bar.result) {
    "td" -> Color(0xFFFFD25A)
    "fg", "safety" -> Color(0xFF3CF0A0)
    "turnover", "downs", "missed_fg" -> Color(0xFFFF6B6B)
    "active" -> Color(0xFFF4EAD9)
    else -> Color(0xFFC6C8D2)
}
