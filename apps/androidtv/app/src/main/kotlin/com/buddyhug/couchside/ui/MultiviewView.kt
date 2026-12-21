package com.buddyhug.couchside.ui

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.xtream.XtreamStreamFormat
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.MultiviewTile
import com.buddyhug.couchside.core.fantasy.MultiviewLayout
import com.buddyhug.couchside.core.fantasy.MultiviewLayouts
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.LiveChannel
import com.buddyhug.couchside.playback.LivePlayback
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneId

/**
 * Red Zone 2×2 multiview (HANDOFF §4.7; mockup's `#mv`).
 * Each live tile decodes at most 1080p; only [activeAudioGameId] is unmuted.
 * Pregame or unmatched tiles render as placeholders without opening a stream.
 */
@Composable
fun MultiviewView(
    tiles: List<MultiviewTile>,
    activeAudioGameId: String?,
    focusedIndex: Int,
    streamCap: Int,
    model: AppModel,
    http: OkHttpClient,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    Column(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(u.dp(10f)),
        verticalArrangement = Arrangement.spacedBy(u.dp(8f)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = u.dp(8f), vertical = u.dp(2f)),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "RED ZONE MULTIVIEW · ${tiles.count { it.usesStream }}/$streamCap streams",
                color = c.text,
                fontSize = u.sp(14f),
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                "Arrows move · OK audio (30s hold) · Menu full screen · Back exit",
                color = c.mute,
                fontSize = u.sp(12f),
            )
        }
        val padded = List(4) { tiles.getOrNull(it) }
        val gap = u.dp(8f)
        // Flat Box keyed by game.id so re-ranking tiles across rows/columns never tears down
        // or re-buffers an already-playing ExoPlayer instance.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val rects = MultiviewLayouts.rects(layout)
            for (idx in 0 until 4) {
                val ch = tileChannels.getOrNull(idx)
                val r = rects[idx]
                // Each tile takes its share of the area, less half a gap on every side it shares with another tile.
                val xOff = maxWidth * r.x + (if (r.x > 0f) gap / 2 else 0.dp)
                val yOff = maxHeight * r.y + (if (r.y > 0f) gap / 2 else 0.dp)
                val tileW = maxWidth * r.w - (if (r.x > 0f) gap / 2 else 0.dp) - (if (r.x + r.w < 0.999f) gap / 2 else 0.dp)
                val tileH = maxHeight * r.h - (if (r.y > 0f) gap / 2 else 0.dp) - (if (r.y + r.h < 0.999f) gap / 2 else 0.dp)
                val slotModifier = Modifier.offset(x = xOff, y = yOff).size(width = tileW, height = tileH)
                val focused = idx == focusedIndex
                val hasAudio = idx == activeAudioIndex
                val shape = RoundedCornerShape(10.dp)
                val borderColor = when {
                    focused -> Color.White
                    hasAudio -> Palette.accent
                    else -> Color(0x28FFFFFF)
                }
                if (ch != null) {
                    key("${source.id}:${ch.id}:$idx") {
                        Box(
                            slotModifier
                                .clip(shape)
                                .background(Color(0xFF0A0D14))
                                .border(if (focused || hasAudio) 2.5.dp else 1.dp, borderColor, shape),
                        ) {
                            TileVideo(
                                source = source,
                                channel = ch,
                                hasAudio = hasAudio,
                                model = model,
                                http = http,
                            )
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .align(Alignment.BottomCenter)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, Color(0xCC04060A)),
                                        ),
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        listOfNotNull(ch.number, ch.name).joinToString(" · "),
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (hasAudio) {
                                        Text(
                                            "🔊 AUDIO",
                                            color = Color.Black,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Palette.accent)
                                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(
                        slotModifier
                            .clip(shape)
                            .background(Color(0x55121826))
                            .border(1.dp, Color(0x22FFFFFF), shape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("No additional channel", color = Palette.mute, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
