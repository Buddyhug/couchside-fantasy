package com.buddyhug.couchside.playback

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Window
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.buddyhug.couchside.core.FrameRate
import com.buddyhug.couchside.core.ScreenMode

/**
 * While [enabled] and on screen, switches the TV's refresh rate to suit what [player] shows,
 * so 24 and 25 frames a second don't judder, and puts it back on the way out. The rate is
 * measured from the frames themselves: most IPTV streams don't say it.
 */
@OptIn(UnstableApi::class)
@Composable
fun FrameRateMatch(player: ExoPlayer, enabled: Boolean) {
    val activity = LocalContext.current as? Activity
    DisposableEffect(player, enabled) {
        val window = activity?.window
        val display = window?.decorView?.display
        if (!enabled || window == null || display == null) return@DisposableEffect onDispose {}
        val main = Handler(Looper.getMainLooper())
        val meter = Meter { fps -> main.post { switch(window, display, fps) } }
        val changes = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = meter.restart()
        }
        player.addListener(changes)
        player.setVideoFrameMetadataListener(meter)
        onDispose {
            player.clearVideoFrameMetadataListener(meter)
            player.removeListener(changes)
            main.removeCallbacksAndMessages(null)
            show(window, 0)
        }
    }
}

private fun switch(window: Window, display: Display, fps: Float) {
    val current = display.mode
    val modes = display.supportedModes.map { ScreenMode(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
    val now = ScreenMode(current.modeId, current.physicalWidth, current.physicalHeight, current.refreshRate)
    FrameRate.modeFor(fps, now, modes)?.let { show(window, it.id) }
}

/** Asks for screen mode [id], or 0 for the TV's usual one. */
private fun show(window: Window, id: Int) {
    val attributes = window.attributes
    if (attributes.preferredDisplayModeId == id) return
    attributes.preferredDisplayModeId = id
    window.attributes = attributes
}

/** Gathers the first couple of seconds of frame times after each new stream. Runs on the player's thread. */
@OptIn(UnstableApi::class)
private class Meter(private val onRate: (Float) -> Unit) : VideoFrameMetadataListener {
    private val times = LongArray(FRAMES)

    @Volatile
    private var count = 0

    fun restart() {
        count = 0
    }

    override fun onVideoFrameAboutToBeRendered(
        presentationTimeUs: Long,
        releaseTimeNs: Long,
        format: Format,
        mediaFormat: android.media.MediaFormat?,
    ) {
        val at = count
        if (at >= FRAMES) return
        times[at] = presentationTimeUs
        count = at + 1
        if (at + 1 == FRAMES) FrameRate.measure(times)?.let(onRate)
    }

    private companion object {
        const val FRAMES = 120
    }
}
