package com.buddyhug.couchside.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocation
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultAllocator
import com.buddyhug.couchside.core.BufferLimits
import com.buddyhug.couchside.core.LoadRules

/**
 * Tells ExoPlayer when to load and when to start, by [LoadRules]. For one player. Unlike ExoPlayer's
 * own, how much it keeps can change while a stream plays, so a preview can go full screen on its stream.
 */
@OptIn(UnstableApi::class)
internal class StreamLoadControl(limits: BufferLimits) : LoadControl {
    private val rules = LoadRules(limits)
    private val memory = DefaultAllocator(/* trimOnReset = */ true, C.DEFAULT_BUFFER_SEGMENT_SIZE)

    /** [memory], noting when a stream's first video comes in. Asked for memory on the loading thread, 64 KB at a time. */
    private val allocator = object : Allocator by memory {
        override fun allocate(): Allocation {
            rules.arrived(SystemClock.elapsedRealtime())
            return memory.allocate()
        }
    }

    var limits: BufferLimits
        get() = rules.limits
        set(value) {
            if (value == rules.limits) return
            rules.limits = value
            memory.setTargetBufferSize(value.targetBytes)
        }

    /** A stream is about to open, or jumped to another place. [fillsUp] is false for a raw live one (see [LoadRules.fillsUp]). */
    fun opening(fillsUp: Boolean = rules.fillsUp, fastTs: Boolean = false) {
        rules.fastLiveTs = fastTs
        rules.fillsUp = fillsUp
        rules.restart()
    }

    fun startupMs() = rules.startupMs()

    fun endStartup() {
        rules.fastLiveTs = false
    }

    override fun onPrepared(playerId: PlayerId) = rules.reset()

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<ExoTrackSelection?>,
    ) = memory.setTargetBufferSize(rules.limits.targetBytes)

    override fun onStopped(playerId: PlayerId) {
        rules.reset()
        memory.reset()
    }

    override fun onReleased(playerId: PlayerId) = onStopped(playerId)

    override fun getAllocator(playerId: PlayerId): Allocator = allocator

    // Nothing behind the picture is kept: going back asks the server again.
    override fun getBackBufferDurationUs(playerId: PlayerId): Long = 0

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean = false

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean =
        rules.keepLoading(parameters.bufferedDurationUs, memory.totalBytesAllocated, parameters.playbackSpeed)

    // One stream at a time: there's no next one to load ahead.
    override fun shouldContinuePreloading(playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaPeriodId, bufferedDurationUs: Long) = false

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean = rules.mayStart(
        parameters.bufferedDurationUs,
        memory.totalBytesAllocated,
        parameters.playbackSpeed,
        afterStall = parameters.rebuffering,
        liveOffsetUs = parameters.targetLiveOffsetUs.takeIf { it != C.TIME_UNSET },
        nowMs = SystemClock.elapsedRealtime(),
    )
}
