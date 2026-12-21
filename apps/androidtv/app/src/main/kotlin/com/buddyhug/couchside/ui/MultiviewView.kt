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
import com.buddyhug.couchside.core.fantasy.MultiviewLayout
import com.buddyhug.couchside.core.fantasy.MultiviewLayouts
import com.buddyhug.couchside.core.fantasy.MultiviewTile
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
            val tileW = (maxWidth - gap) / 2f
            val tileH = (maxHeight - gap) / 2f
            for (idx in 0 until 4) {
                val tile = padded[idx]
                val row = idx / 2
                val col = idx % 2
                val xOff = if (col == 0) 0.dp else tileW + gap
                val yOff = if (row == 0) 0.dp else tileH + gap
                val slotModifier = Modifier.offset(x = xOff, y = yOff).size(width = tileW, height = tileH)
                if (tile != null) {
                    key(tile.game.id) {
                        MultiviewTileBox(
                            tile = tile,
                            hasAudio = tile.game.id == activeAudioGameId && tile.usesStream,
                            focused = idx == focusedIndex,
                            model = model,
                            http = http,
                            now = now,
                            modifier = slotModifier,
                        )
                    }
                } else {
                    key("empty-$idx") {
                        Box(
                            slotModifier
                                .clip(RoundedCornerShape(u.dp(8f)))
                                .background(c.panel.copy(alpha = 0.4f))
                                .border(1.dp, c.line, RoundedCornerShape(u.dp(8f))),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("No additional game", color = c.dim, fontSize = u.sp(13f))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun MultiviewTileBox(
    tile: MultiviewTile,
    hasAudio: Boolean,
    focused: Boolean,
    model: AppModel,
    http: OkHttpClient,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(8f))
    val borderColor = when {
        tile.myRedZone || tile.gameRedZone -> c.hot
        hasAudio -> c.accent
        focused -> Color.White.copy(alpha = 0.85f)
        else -> c.line
    }
    val borderWidth = when {
        tile.myRedZone || tile.gameRedZone -> 4.dp
        hasAudio -> 3.dp
        focused -> 2.dp
        else -> 1.dp
    }

    var resolved by remember(tile.match) { mutableStateOf<Pair<SourceConfig, LiveChannel>?>(null) }
    LaunchedEffect(tile.usesStream, tile.match) {
        val match = tile.match
        resolved = if (tile.usesStream && match != null) model.resolveMatch(match) else null
    }

    Box(
        modifier
            .clip(shape)
            .background(Color(0xFF0B0E14))
            .border(borderWidth, borderColor, shape),
    ) {
        val target = resolved
        if (tile.usesStream && target != null) {
            TileVideo(target.first, target.second, hasAudio, model, http)
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        FantasyGuide.matchupLine(tile.game),
                        color = c.text,
                        fontSize = u.sp(22f),
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Spacer(Modifier.height(u.dp(6f)))
                    Text(
                        if (!tile.game.isOn) FantasyText.clock(tile.game, now, ZoneId.systemDefault())
                        else "No playable stream slot",
                        color = c.mute,
                        fontSize = u.sp(13f),
                    )
                }
            }
        }

        // Bottom-left tile label overlay (mockup's `.tl-lab`).
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC06080C))))
                .padding(horizontal = u.dp(14f), vertical = u.dp(10f)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(u.dp(4f))) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u.dp(8f))) {
                    if (hasAudio) {
                        Text(
                            "🔊 AUDIO",
                            color = Color(0xFF04120B),
                            fontSize = u.sp(10.5f),
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(u.dp(6f)))
                                .background(c.accent)
                                .padding(horizontal = u.dp(7f), vertical = u.dp(2f)),
                        )
                    }
                    if (tile.myRedZone || tile.gameRedZone) {
                        Text(
                            "🔴 RED ZONE",
                            color = Color.White,
                            fontSize = u.sp(10.5f),
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(u.dp(6f)))
                                .background(c.hot)
                                .padding(horizontal = u.dp(7f), vertical = u.dp(2f)),
                        )
                    }
                    Text(
                        FantasyGuide.matchupLine(tile.game),
                        color = c.text,
                        fontSize = u.sp(15f),
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                    Text(
                        FantasyText.clock(tile.game, now, ZoneId.systemDefault()),
                        color = c.mute,
                        fontSize = u.sp(12f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tile.mine.isNotEmpty() || tile.opp.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(u.dp(5f))) {
                        for (p in tile.mine.take(3)) {
                            Text(
                                FantasyGuide.shortName(p.name),
                                color = c.accent,
                                fontSize = u.sp(10.5f),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(u.dp(6f)))
                                    .background(c.accent.copy(alpha = 0.18f))
                                    .padding(horizontal = u.dp(6f), vertical = u.dp(2f)),
                            )
                        }
                        for (p in tile.opp.take(2)) {
                            Text(
                                FantasyGuide.shortName(p.name),
                                color = c.opp,
                                fontSize = u.sp(10.5f),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(u.dp(6f)))
                                    .background(c.opp.copy(alpha = 0.18f))
                                    .padding(horizontal = u.dp(6f), vertical = u.dp(2f)),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun TileVideo(
    source: SourceConfig,
    channel: LiveChannel,
    hasAudio: Boolean,
    model: AppModel,
    http: OkHttpClient,
) {
    val context = LocalContext.current
    val preferHls = model.trackPreferences.preferHls
    val preferSoftwareDecoders = model.trackPreferences.preferSoftwareDecoders
    val playback = remember(source.id, channel.id, preferSoftwareDecoders) {
        LivePlayback(
            context,
            http,
            model.trackPreferences,
            handleAudioFocus = false,
            maxVideoHeight = 1080,
            preferSoftwareDecoders = preferSoftwareDecoders,
            disableTextTracks = true,
        )
    }
    DisposableEffect(playback) {
        onDispose { playback.release() }
    }
    LifecycleStartEffect(playback) {
        playback.start()
        onStopOrDispose { playback.stop() }
    }
    LaunchedEffect(playback, source.id, channel.id, preferHls) {
        val primaryUrl: String?
        val fallbackUrl: String?
        if (source.kind == SourceKind.XTREAM && channel.origin is LiveChannel.Origin.Xtream) {
            val primaryFmt = if (preferHls) XtreamStreamFormat.HLS else XtreamStreamFormat.MPEG_TS
            val fallbackFmt = if (preferHls) XtreamStreamFormat.MPEG_TS else XtreamStreamFormat.HLS
            primaryUrl = source.xtream?.liveStreamUrl(channel.origin.stream.id, primaryFmt)
            fallbackUrl = source.xtream?.liveStreamUrl(channel.origin.stream.id, fallbackFmt)
        } else {
            primaryUrl = model.streamUrl(channel, source)
            fallbackUrl = null
        }
        if (primaryUrl != null) {
            playback.play(primaryUrl, userAgent = source.player?.userAgent, fallbackUrl = fallbackUrl)
        }
    }
    LaunchedEffect(hasAudio, playback) {
        playback.setMuted(!hasAudio)
    }
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                isFocusable = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                player = playback.player
            }
        },
        update = { if (it.player !== playback.player) it.player = playback.player },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Standalone 2×2 Live TV Multiview (works any day of the week without needing a live NFL matchup).
 * Arrows move between tiles, OK switches audio, CH± swaps the focused tile's channel,
 * Menu opens the focused tile full-screen, and Back exits Multiview.
 */
@Composable
fun LiveMultiviewView(
    tileChannels: List<LiveChannel>,
    source: SourceConfig,
    activeAudioIndex: Int,
    focusedIndex: Int,
    model: AppModel,
    http: OkHttpClient,
    modifier: Modifier = Modifier,
    layout: MultiviewLayout = MultiviewLayout.Grid,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "📺 LIVE MULTIVIEW (${layout.label})  ·  ${tileChannels.size} streams",
                color = Color.White,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                "Arrows move  ·  OK audio  ·  CH± swap channel  ·  Menu full screen  ·  Back exit",
                color = Palette.mute,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val gap = 8.dp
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
