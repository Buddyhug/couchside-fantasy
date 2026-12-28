package com.buddyhug.couchside.playback

import android.os.Handler
import android.os.SystemClock
import com.buddyhug.couchside.BuildConfig
import androidx.media3.exoplayer.ExoPlayer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.AnalyticsListener
import com.buddyhug.couchside.core.BufferLimits
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.playback.BufferKind
import com.buddyhug.couchside.core.playback.MediaKind
import com.buddyhug.couchside.core.playback.PlaybackTrace
import com.buddyhug.couchside.core.playback.StartKind
import com.buddyhug.couchside.core.playback.StreamKind

/** Opt-in, process-local. The player and Compose call this only on the main thread. */
internal object PlaybackCapture {
    // Only the isolated suite can select the original TS threshold for a control pass.
    var referenceTs = false
    private var run: PlaybackTrace? = null
    private val players = mutableMapOf<PlaybackProbe, PlaybackTrace.Player>()
    val enabled get() = run != null

    fun enable(enabled: Boolean) {
        players.clear()
        run = if (enabled) PlaybackTrace(SystemClock::elapsedRealtime) else null
    }

    fun snapshot() = run?.snapshot()
    fun skipped(kind: StartKind, atMs: Long) = run?.skipped(kind, atMs)

    fun recorder(probe: PlaybackProbe, created: Boolean = false): PlaybackTrace.Player? {
        val trace = run ?: return null
        return players.getOrPut(probe) {
            probe.reset()
            trace.player(probe.kind, created)
        }
    }

    fun release(probe: PlaybackProbe) {
        players.remove(probe)?.release()
    }
}

/** No player or view references. Session changes invalidate all prior media tokens. */
@OptIn(UnstableApi::class)
internal class PlaybackProbe(val kind: MediaKind, private val limits: () -> BufferLimits) {
    private var token = 0L
    private var itemId: String? = null
    private var openedAt = 0L
    private var container = StreamKind.UNKNOWN
    private var seeking = false
    private val window = Timeline.Window()
    private val recording get() = PlaybackCapture.recorder(this)

    init {
        PlaybackCapture.recorder(this, created = true)
    }

    fun reset() {
        observing = 0
        token = 0
        itemId = null
        seeking = false
    }

    private fun profile() = when (limits()) {
        BufferLimits.SMALL -> BufferKind.SMALL
        BufferLimits.of(BufferProfile.STEADY) -> BufferKind.STEADY
        BufferLimits.of(BufferProfile.LOW_LATENCY) -> BufferKind.LOW_LATENCY
        else -> BufferKind.BALANCED
    }

    fun select(action: StartKind, selectedAt: Long) {
        val trace = recording ?: return
        reset()
        trace.profile = profile()
        trace.select(action, selectedAt)
    }

    fun opening(item: MediaItem.Builder, format: StreamKind, id: String, startMs: Int? = null) {
        item.setMediaId(id)
        container = format
        val trace = recording ?: return
        openedAt = SystemClock.elapsedRealtime()
        token = trace.open(format, if (BuildConfig.BUILD_TYPE == "suite") startMs else null)
        itemId = id
    }

    // stop/start reuses the same media item. It is neither a replacement nor a layout change.
    fun resuming() {
        val trace = recording ?: return
        if (itemId == null || token != 0L) return
        openedAt = SystemClock.elapsedRealtime()
        trace.profile = profile()
        token = trace.resume(container)
    }

    private fun matches(event: AnalyticsListener.EventTime): Boolean {
        if (token == 0L || event.realtimeMs < openedAt || event.windowIndex !in 0 until event.timeline.windowCount) return false
        return event.timeline.getWindow(event.windowIndex, window).mediaItem.mediaId == itemId
    }

    fun frame(event: AnalyticsListener.EventTime, renderedAt: Long) {
        val trace = recording ?: return
        if (matches(event) && renderedAt >= openedAt) {
            trace.output(token, audioOnly = false, event.totalBufferedDurationMs, renderedAt)
        }
    }

    fun audio(event: AnalyticsListener.EventTime, player: Player) {
        val trace = recording ?: return
        if (matches(event) && player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO) &&
            !player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
        ) trace.output(token, audioOnly = true, event.totalBufferedDurationMs)
    }

    fun state(event: AnalyticsListener.EventTime, state: Int, playWhenReady: Boolean) {
        val trace = recording ?: return
        if (!matches(event)) return
        when (state) {
            Player.STATE_READY -> {
                seeking = false
                trace.ready(token, event.totalBufferedDurationMs)
            }
            Player.STATE_BUFFERING -> if (playWhenReady && !seeking) trace.buffering(token)
            Player.STATE_ENDED -> trace.endStall(false)
        }
    }

    fun spinner(shown: Boolean) {
        recording?.spinner(token, shown)
    }

    private var observing = 0L

    /** Suite only. Confirm motion after first frame AND ready, even when their order reverses.
     * A rendered still or an advancing audio clock alone cannot satisfy the measurement.
     */
    fun observeMotion(player: ExoPlayer, handler: Handler) {
        val trace = recording ?: return
        val attempt = token
        if (observing == attempt || !trace.needsMotion(attempt)) return
        observing = attempt
        val deadline = SystemClock.elapsedRealtime() + 4_000
        handler.post(object : Runnable {
            private var base = -1
            private var position = 0L

            override fun run() {
                if (attempt != token || !trace.needsMotion(attempt) || SystemClock.elapsedRealtime() > deadline) return
                if (player.currentMediaItem?.mediaId != itemId) return
                val decoder = player.videoDecoderCounters
                if (player.isPlaying && decoder != null) {
                    decoder.ensureUpdated()
                    val frames = decoder.renderedOutputBufferCount
                    val now = player.currentPosition
                    if (base < 0 || frames < base || now < position) {
                        base = frames
                        position = now
                    } else if (frames - base >= 2 && now - position >= 40) {
                        trace.moving(attempt)
                        return
                    }
                } else {
                    base = -1
                }
                handler.postDelayed(this, 30L)
            }
        })
    }

    fun seek(buffering: Boolean) {
        seeking = buffering
        recording?.endStall(false)
    }

    fun pause() = recording?.endStall(false)
    fun prepare() = recording?.prepare()
    fun reconnect() = recording?.reconnect()
    fun attached() = recording?.attached()
    fun error(code: Int) = recording?.error(token, code)
    fun fail() = recording?.fail()
    fun drops(event: AnalyticsListener.EventTime, frames: Int) {
        val trace = recording ?: return
        if (matches(event)) trace.drops(token, frames)
    }
    fun underrun(event: AnalyticsListener.EventTime) {
        val trace = recording ?: return
        if (matches(event)) trace.underrun(token)
    }

    fun stop() {
        recording?.stop()
        token = 0
    }

    fun release() = PlaybackCapture.release(this)
}
