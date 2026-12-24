package com.buddyhug.couchside.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.karaoke.KaraokeBackdrop
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.playback.smallBuffer
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient

/**
 * The silent video behind an audio song: its own, kept in step with [position], or the Backgrounds
 * folder's, one after another. Nothing at all when there's none, or when it won't play: the song doesn't
 * need it. Darkened, so the words read over any picture.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun KaraokeBackdropView(songId: String, fantasy: FantasyModel, http: OkHttpClient, position: LongState, playing: Boolean) {
    val context = LocalContext.current
    val backdrop by produceState<KaraokeBackdrop?>(null, songId) {
        value = try {
            fantasy.karaokeBackdrop(songId)
        } catch (_: BridgeHttpException) {
            null
        }
    }
    val show = backdrop?.takeIf { !it.isEmpty } ?: return
    var gone by remember(show) { mutableStateOf(false) }
    var seen by remember(show) { mutableStateOf(false) }
    if (gone) return

    val player = remember(show) {
        val videos = if (show.own) listOf(fantasy.karaokeBackdropMedia(songId)) else show.loops.map { fantasy.karaokeBackgroundMedia(it) }
        val headers = videos.firstOrNull()?.second ?: return@remember null
        val sources = DefaultMediaSourceFactory(OkHttpDataSource.Factory(http).setDefaultRequestProperties(headers))
        ExoPlayer.Builder(context).setMediaSourceFactory(sources).setLoadControl(smallBuffer(12)).build().apply {
            // Only the picture: the song is the sound.
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            repeatMode = if (show.own) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ALL
            setMediaItems(videos.mapNotNull { it?.first }.map(MediaItem::fromUri))
            prepare()
        }
    } ?: return
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                seen = true
            }

            override fun onPlaybackStateChanged(state: Int) {
                // Its own video can be shorter than the song.
                if (state == Player.STATE_ENDED) gone = true
            }

            override fun onPlayerError(error: PlaybackException) {
                // One bad file among many is skipped.
                if (player.mediaItemCount > 1) {
                    player.removeMediaItem(player.currentMediaItemIndex)
                    player.prepare()
                } else {
                    gone = true
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(player, playing) {
        if (!show.own || !playing) {
            player.playWhenReady = playing
            return@LaunchedEffect
        }
        while (true) {
            val wanted = show.videoAt(position.longValue)
            player.playWhenReady = wanted != null
            val jump = wanted != null && player.playbackState == Player.STATE_READY && KaraokeBackdrop.isApart(player.currentPosition, wanted)
            if (jump) player.seekTo(wanted)
            // A jump takes a moment to settle: looking again too soon would only jump again.
            delay(if (jump) 3_000 else 500)
        }
    }

    AndroidView(
        factory = { ctx -> videoView(ctx, player, captions = false) },
        onRelease = { it.player = null },
        modifier = Modifier.fillMaxSize(),
    )
    // Until there's a picture, the stage's own colors.
    Box(Modifier.fillMaxSize().background(if (seen) Brush.verticalGradient(0f to Color(0xBF000000), 0.5f to Color(0xA6000000), 1f to Color(0xD9000000)) else STAGE))
}

/** The karaoke stage's colors. */
internal val STAGE = Brush.verticalGradient(listOf(Color(0xFF261B3A), Color(0xFF12141C)))
