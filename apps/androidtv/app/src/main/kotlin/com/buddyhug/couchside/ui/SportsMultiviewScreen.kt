package com.buddyhug.couchside.ui

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.sports.SportsCardModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import okhttp3.OkHttpClient

/** One user-picked or auto-picked tile in multi-sport Multiview. */
data class SportsMultiviewTile(
    val card: SportsCardModel,
    val source: SourceConfig,
    val channel: LiveChannel,
)

/**
 * Multi-sport 2-up / 3-up / 4-up Multiview screen launched from the Sports tab.
 * Reuses [TileVideo] (1080p-capped ExoPlayer) with D-pad tile focus, OK audio switching,
 * and Menu to expand the focused game full-screen.
 */
@Composable
fun SportsMultiviewScreen(
    tiles: List<SportsMultiviewTile>,
    streamCap: Int,
    model: AppModel,
    http: OkHttpClient,
    onFullScreen: (SportsMultiviewTile) -> Unit,
    onClose: () -> Unit,
) {
    val activeTiles = remember(tiles, streamCap) {
        tiles.take(streamCap.coerceIn(1, 4))
    }
    if (activeTiles.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }

    var focusedIndex by remember { mutableIntStateOf(0) }
    var audioIndex by remember { mutableIntStateOf(0) }
    val rootFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { rootFocus.requestFocus() }
    }
    BackHandler { onClose() }

    val isTwoUp = activeTiles.size == 2

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        focusedIndex = (focusedIndex + 1).coerceAtMost(activeTiles.lastIndex)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        focusedIndex = (focusedIndex - 1).coerceAtLeast(0)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!isTwoUp && focusedIndex + 2 <= activeTiles.lastIndex) focusedIndex += 2
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (!isTwoUp && focusedIndex - 2 >= 0) focusedIndex -= 2
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        audioIndex = focusedIndex.coerceIn(activeTiles.indices)
                        true
                    }
                    KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                        activeTiles.getOrNull(focusedIndex)?.let(onFullScreen)
                        true
                    }
                    else -> false
                }
            }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "SPORTS MULTIVIEW · ${activeTiles.size}/${streamCap.coerceAtLeast(activeTiles.size)} streams",
                color = Palette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                "Arrows move · OK audio · Menu full screen · Back exit",
                color = Palette.mute,
                fontSize = 12.sp,
            )
        }

        val gap = 8.dp
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val cols = 2
            val rows = if (isTwoUp) 1 else 2
            val tileW = (maxWidth - gap) / cols
            val tileH = if (rows == 1) maxHeight else (maxHeight - gap) / 2f

            for (idx in activeTiles.indices) {
                val tile = activeTiles[idx]
                val row = idx / 2
                val col = idx % 2
                val xOff = if (col == 0) 0.dp else tileW + gap
                val yOff = if (row == 0) 0.dp else tileH + gap
                val hasAudio = idx == audioIndex
                val focused = idx == focusedIndex

                key(tile.card.game.key) {
                    SportsMultiviewTileBox(
                        tile = tile,
                        hasAudio = hasAudio,
                        focused = focused,
                        model = model,
                        http = http,
                        modifier = Modifier
                            .offset(x = xOff, y = yOff)
                            .size(width = tileW, height = tileH),
                    )
                }
            }
        }
    }
}

@Composable
private fun SportsMultiviewTileBox(
    tile: SportsMultiviewTile,
    hasAudio: Boolean,
    focused: Boolean,
    model: AppModel,
    http: OkHttpClient,
    modifier: Modifier = Modifier,
) {
    val g = tile.card.game
    val shape = RoundedCornerShape(10.dp)
    val borderColor = when {
        tile.card.myRedZone || g.redZone -> Palette.hot
        hasAudio -> Palette.accent
        focused -> Color.White.copy(alpha = 0.85f)
        else -> Palette.line
    }
    val borderWidth = when {
        tile.card.myRedZone || g.redZone -> 3.dp
        hasAudio -> 3.dp
        focused -> 2.dp
        else -> 1.dp
    }

    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF0B0E14))
            .border(borderWidth, borderColor, shape),
    ) {
        TileVideo(tile.source, tile.channel, hasAudio, model, http)

        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD905070C))))
                .padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (hasAudio) {
                        Text(
                            "🔊 AUDIO",
                            color = Color(0xFF04120B),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Palette.accent)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    if (tile.card.myRedZone || g.redZone) {
                        Text(
                            "🔴 RED ZONE",
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Palette.hot)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        g.league.badge,
                        color = Color(g.league.accentHex),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        "${g.away.abbr} ${g.away.score} @ ${g.home.abbr} ${g.home.score}",
                        color = Palette.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                    Text(
                        g.statusDetail,
                        color = Palette.mute,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tile.card.myStarters.isNotEmpty() || tile.card.oppStarters.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (p in tile.card.myStarters.take(3)) {
                            Text(
                                FantasyGuide.shortName(p.name),
                                color = Palette.accent,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Palette.accent.copy(alpha = 0.18f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        for (p in tile.card.oppStarters.take(2)) {
                            Text(
                                FantasyGuide.shortName(p.name),
                                color = Palette.hot,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Palette.hot.copy(alpha = 0.18f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
