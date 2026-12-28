package com.buddyhug.couchside.playback

import com.buddyhug.couchside.BuildConfig
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import com.buddyhug.couchside.core.ReloadGate
import com.buddyhug.couchside.core.playback.OutputConfirmation
import kotlinx.coroutines.Job
import com.buddyhug.couchside.core.SignalReading
import com.buddyhug.couchside.core.SignalWindow
import com.buddyhug.couchside.core.TimeShift
import com.buddyhug.couchside.core.BufferLimits
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.playback.MediaKind
import com.buddyhug.couchside.core.playback.StartKind
import com.buddyhug.couchside.core.playback.StreamKind
import com.buddyhug.couchside.core.playback.VodProgress
import com.buddyhug.couchside.core.playback.Recovery
import com.buddyhug.couchside.core.playback.RecoveryBudget
import io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory
import java.io.FileNotFoundException
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt
import okhttp3.OkHttpClient

/**
 * Credential-safe snapshot of what the player is currently decoding, for the
 * player's options menu and diagnostics. Never holds URLs or logins.
 */
data class StreamDiagnostics(
    val container: String? = null,
    val videoWidth: Int = Format.NO_VALUE,
    val videoHeight: Int = Format.NO_VALUE,
    val frameRate: Float = Format.NO_VALUE.toFloat(),
    val videoCodec: String? = null,
    val videoDecoder: String? = null,
    val audioCodec: String? = null,
    val audioChannels: Int = Format.NO_VALUE,
    val audioDecoder: String? = null,
    val droppedFrames: Int = 0,
    val rebuffers: Int = 0,
    /** The video's declared bitrate in bits per second, when the stream says. */
    val videoBitrate: Int = Format.NO_VALUE,
) {
    /** Compact one-line summary, such as `HLS · 1080p60 H.264 (HW) · 5.1 AC-3 (FFmpeg)`. */
    fun summary(): String? {
        val parts = buildList {
            container?.let { add(it) }
            val video = buildList {
                if (videoHeight > 0) {
                    val fps = if (frameRate > 1f) "${frameRate.roundToInt()}" else ""
                    add("${videoHeight}p$fps")
                }
                videoCodec?.let { add(it) }
                videoDecoder?.let { add("(${decoderTag(it)})") }
            }.joinToString(" ")
            if (video.isNotEmpty()) add(video)
            val audio = buildList {
                channelLabel(audioChannels)?.let { add(it) }
                audioCodec?.let { add(it) }
                audioDecoder?.let { add("(${decoderTag(it)})") }
            }.joinToString(" ")
            if (audio.isNotEmpty()) add(audio)
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

/**
 * Plays one live channel at a time through ExoPlayer.
 *
 * Supports both HLS (`.m3u8`) and raw MPEG-TS (`.ts`), with explicit TS payload
 * extraction flags on both paths, Shield hardware decoding with FFmpeg software
 * fallback (`NextRenderersFactory`), asynchronous MediaCodec queueing on
 * Android 11, unit-speed live playback (no live-edge chasing or passthrough
 * resampling stalls), isolated HTTP/1.1 streaming, and automatic recovery from
 * transient IPTV drops. Stream addresses carry logins, so nothing here logs or
 * shows them: problems are put in plain words instead. Use it from the main
 * thread.
 */
@OptIn(UnstableApi::class)
class LivePlayback(
    context: Context,
    http: OkHttpClient,
    private val preferences: TrackPreferences,
    private val reloads: ReloadGate,
    handleAudioFocus: Boolean = true,
    maxVideoHeight: Int? = null,
    /** FFmpeg's decoders before the Shield's own. Settled for good when the player is made. */
    val preferSoftwareDecoders: Boolean = false,
    private val disableTextTracks: Boolean = false,
    private val isVod: Boolean = false,
    /** How much video to keep ahead. Tiles in a multiview always keep little. */
    bufferLimits: BufferLimits = if (maxVideoHeight != null) BufferLimits.SMALL else BufferLimits.of(BufferProfile.BALANCED),
) {
    sealed interface State {
        data object Loading : State

        data object Playing : State

        data class Failed(val message: String) : State
    }

    var state: State by mutableStateOf(State.Loading)
        private set

    var diagnostics: StreamDiagnostics by mutableStateOf(StreamDiagnostics())
        private set

    /**
     * Measured live broadcast delay in seconds derived from HLS `#EXT-X-PROGRAM-DATE-TIME`
     * (`Timeline.Window.windowStartTimeMs`), or null when the stream carries no wall-clock timestamp.
     */
    var measuredDelaySec: Int? by mutableStateOf(null)
        private set

    private val timelineWindow = Timeline.Window()

    /**
     * Who the channel's server is asked as: null for Couchside, whose
     * User-Agent the client sends. ExoPlayer's loading threads read it.
     */
    @Volatile
    private var userAgent: String? = null

    private val dataSourceFactory = ResolvingDataSource.Factory(OkHttpDataSource.Factory(http)) { spec ->
        userAgent?.let { spec.withAdditionalHeaders(mapOf("User-Agent" to it)) } ?: spec
    }

    private val loadErrorHandlingPolicy = LiveLoadErrorHandlingPolicy()

    private val hlsSourceFactory = HlsMediaSource.Factory(dataSourceFactory)
        .setExtractorFactory(
            DefaultHlsExtractorFactory(
                TS_PAYLOAD_FLAGS,
                /* exposeCea608WhenMissingDeclarations = */ true,
            ),
        )
        .setAllowChunklessPreparation(false)
        .setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)

    private val progressiveSourceFactory = DefaultMediaSourceFactory(
        dataSourceFactory,
        DefaultExtractorsFactory()
            .setTsExtractorFlags(TS_PAYLOAD_FLAGS)
            .setConstantBitrateSeekingEnabled(false),
    ).setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)

    private val renderersFactory = NextRenderersFactory(context)
        .setExtensionRendererMode(
            if (preferSoftwareDecoders) {
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            } else {
                DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
            },
        )
        .setEnableDecoderFallback(true)
        // Media3 defaults to synchronous MediaCodec queueing on API 30 (Shield Android 11);
        // async queueing offloads buffer handling off the playback thread to prevent frame drops.
        .forceEnableMediaCodecAsynchronousQueueing()

    private val loadControl = StreamLoadControl(bufferLimits)

    val player: ExoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setMediaSourceFactory(progressiveSourceFactory)
        .setLoadControl(loadControl)
        // Lock live playback to 1.0x so ExoPlayer never chases the live edge into an HLS
        // segment stall and never time-stretches Dolby/DTS passthrough audio.
        .setLivePlaybackSpeedControl(
            DefaultLivePlaybackSpeedControl.Builder()
                .setFallbackMinPlaybackSpeed(1.0f)
                .setFallbackMaxPlaybackSpeed(1.0f)
                .setTargetLiveOffsetIncrementOnRebufferMs(2_000L)
                .build(),
        )
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setStuckBufferingDetectionTimeoutMs(RecoveryBudget.LIMIT_MS)
        .setAudioAttributes(MOVIE_SOUND, handleAudioFocus)
        .build()
        .apply {
            if (maxVideoHeight != null) {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(1920, maxVideoHeight)
                    .build()
            }
        }

    private val probe = PlaybackProbe(
        when {
            isVod -> MediaKind.VOD
            maxVideoHeight != null -> MediaKind.TILE
            else -> MediaKind.LIVE
        },
    ) { loadControl.limits }

    fun attached() = probe.attached()

    internal fun spinner(shown: Boolean) = probe.spinner(shown)

    private val output = OutputConfirmation()
    private var tuneHold: Job? = null

    private fun endTuneHold() {
        tuneHold?.cancel()
        tuneHold = null
    }

    private fun stopOutput() {
        endTuneHold()
        output.stop()
    }

    private fun prepare() {
        output.start(SystemClock.elapsedRealtime())
        if (!output.confirmed && tuneHold == null) tuneHold = reloads.holdForTune()
        probe.prepare()
        player.prepare()
        updateProgressClock()
    }

    fun setMuted(muted: Boolean) {
        player.volume = if (muted) 0f else 1f
    }

    private var takesAudioFocus = handleAudioFocus

    /**
     * What a live stream is for from now on, without opening it again: the whole screen, which has the
     * sound to itself and keeps as much ahead as [limits] says, or a preview or the small window
     * ([full] false), which goes on from live when it was paused or behind.
     */
    fun suit(full: Boolean, muted: Boolean, limits: BufferLimits) {
        if (released) return
        loadControl.limits = limits
        setMuted(muted)
        if (takesAudioFocus != full) {
            takesAudioFocus = full
            player.setAudioAttributes(MOVIE_SOUND, full)
            if (full) {
                // What went wrong in the preview isn't held against it here.
                signal.reset()
                diagnostics = diagnostics.copy(droppedFrames = 0, rebuffers = 0)
            }
        }
        if (!full && started && (!player.playWhenReady || timeShift.isBehind(SystemClock.elapsedRealtime()))) goLive()
    }

    /** How far behind live the picture is after a pause or a skip (see [TimeShift]). Back at live whenever a stream opens. */
    var timeShift by mutableStateOf(TimeShift())
        private set

    /**
     * Jumps back [backMs] (default 15 seconds) inside a seekable live HLS DVR window
     * for instant replay of a big play (HANDOFF §7 Phase 5). Returns false if the live
     * stream has no seekable buffer (e.g. raw MPEG-TS).
     */
    fun instantReplay(backMs: Long = 15_000L): Boolean {
        if (released || !player.isCurrentMediaItemSeekable) return false
        val target = (player.currentPosition - backMs).coerceAtLeast(0L)
        player.seekTo(target)
        timeShift = timeShift.back(SystemClock.elapsedRealtime(), backMs)
        return true
    }

    /** Skips ahead [ms] toward live, when the picture is behind it. False at live, or when the stream can't seek. */
    fun skipForward(ms: Long = TimeShift.SKIP_MS): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (released || !player.isCurrentMediaItemSeekable || timeShift.behindMs(now) <= 0L) return false
        player.seekTo(player.currentPosition + ms)
        timeShift = timeShift.forward(now, ms)
        return true
    }

    /**
     * Pauses or resumes the live picture. A paused HLS stream can be resumed as long as the
     * provider's live window and the player's buffer still hold the spot; past that the player
     * jumps to what it has. Raw MPEG-TS holds only what the buffer holds.
     */
    fun togglePause(): Boolean {
        if (released) return false
        val now = SystemClock.elapsedRealtime()
        return if (timeShift.isPaused) {
            player.playWhenReady = true
            timeShift = timeShift.resume(now)
            false
        } else {
            player.playWhenReady = false
            timeShift = timeShift.pause(now)
            true
        }
    }

    /** Back to the live edge: resumes if paused and drops what was held. */
    fun goLive() {
        if (released) return
        player.seekToDefaultPosition()
        player.playWhenReady = true
        timeShift = timeShift.live()
    }

    /** The stream's audio tracks the Shield can play. Picking between them means two or more. */
    var audioTracks: List<TrackChoice> by mutableStateOf(emptyList())
        private set

    /** The stream's captions and subtitles the Shield can show. */
    var captionTracks: List<TrackChoice> by mutableStateOf(emptyList())
        private set

    /** Drops and rebuffers with their times, for the Signal check overlay. */
    private val signal = SignalWindow()

    /** What the network last measured it could deliver, in bits per second; 0 until known. */
    private var bandwidthBps = 0L

    /** Told once for each channel that starts to play: whether that took the address in the other format. */
    var onFirstPlayed: ((sourceId: String, inFallback: Boolean) -> Unit)? = null

    /** The address [play] or [playVod] was given. [url] is the other format's once that one has taken over. */
    private var asked: String? = null
    private var url: String? = null
    private var fallbackUrl: String? = null
    private var usedFallbackUrl = false
    private var triedForceHls = false
    private var hasPlayedCurrentStream = false
    private var started = false
    private var released = false
    private var vod = VodProgress()
    var resumeUnavailable by mutableStateOf(false)
        private set

    val canPersistVod: Boolean get() = vod.canPersist
    val vodIntent: Boolean get() = vod.playWhenReady

    /** Read while playing and before stop. A source being replaced cannot supply a new bookmark. */
    fun vodPosition(): Long {
        if (isVod && started && hasPlayedCurrentStream && !released && state !is State.Failed) {
            vod.sample(player.currentPosition)
        }
        return vod.positionMs
    }

    fun vodBookmark(): Long {
        vodPosition()
        return vod.resumeMs
    }

    fun seekVod(positionMs: Long) {
        if (isVod && !released && vod.seek(positionMs)) player.seekTo(vod.positionMs)
    }

    fun setVodPlaying(playing: Boolean) {
        if (!isVod || released) return
        vod.playWhenReady = playing
        if (started) player.playWhenReady = playing
    }

    private var budget = RecoveryBudget()
    private val main = Handler(Looper.getMainLooper())

    // The loader can restart its error count for each segment. The owner gets just one
    // clock for the whole command, including alternate formats and forced HLS detection.
    private fun watchingProgress() = started && !released && url != null && state !is State.Failed &&
        player.playWhenReady && player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE &&
        player.playbackState != Player.STATE_ENDED

    private val progressTick = object : Runnable {
        override fun run() {
            if (!watchingProgress()) {
                budget.suspendClock()
                return
            }
            val now = SystemClock.elapsedRealtime()
            budget.sample(now, if (player.isPlaying) player.currentPosition else null)
            if (budget.expired(now)) {
                finishFailure("Playback made no progress for 20 seconds. Check your connection and try again.")
            } else {
                main.postDelayed(this, PROGRESS_POLL_MS)
            }
        }
    }

    private fun suspendProgress() {
        main.removeCallbacks(progressTick)
        budget.suspendClock()
    }

    private fun updateProgressClock() {
        if (!watchingProgress()) {
            suspendProgress()
            return
        }
        budget.arm(SystemClock.elapsedRealtime())
        main.removeCallbacks(progressTick)
        main.postDelayed(progressTick, PROGRESS_POLL_MS)
    }

    /** Stop work, preserving the logical selection and VOD checkpoint for explicit Retry. */
    private fun finishFailure(message: String) {
        if (state is State.Failed || released) return
        if (isVod) vodPosition()
        suspendProgress()
        stopOutput()
        probe.fail()
        state = State.Failed(message)
        player.stop()
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (!started || released || url == null || state is State.Failed) return
            when (playbackState) {
                Player.STATE_READY -> {
                    if (isVod) {
                        vod.ready(player.isCurrentMediaItemSeekable)
                        resumeUnavailable = !vod.canPersist
                    }
                    loadControl.endStartup()
                    // READY is a recovery milestone. Only actual output can teach a format.
                    hasPlayedCurrentStream = true
                    refreshMeasuredDelay()
                    Log.i(TAG, "READY buffered=${player.totalBufferedDuration}ms container=${diagnostics.container} delay=${measuredDelaySec}s")
                    state = State.Playing
                }
                Player.STATE_BUFFERING -> {
                    if (hasPlayedCurrentStream) {
                        diagnostics = diagnostics.copy(rebuffers = diagnostics.rebuffers + 1)
                        signal.recordRebuffer(SystemClock.elapsedRealtime())
                    }
                    Log.i(TAG, "BUFFERING buffered=${player.totalBufferedDuration}ms rebuffers=${diagnostics.rebuffers}")
                    if (state !is State.Failed) state = State.Loading
                }
                Player.STATE_ENDED -> {
                    Log.w(TAG, "ENDED hasPlayed=$hasPlayedCurrentStream isVod=$isVod")
                    if (isVod) {
                        stopOutput()
                        suspendProgress()
                    } else if (!reconnect()) {
                        finishFailure("The channel stopped sending. Press OK to try again.")
                    }
                }
                else -> Unit
            }
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            refreshMeasuredDelay()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                probe.seek(player.playbackState == Player.STATE_BUFFERING)
                loadControl.opening()
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            audioTracks = trackChoices(tracks, C.TRACK_TYPE_AUDIO)
            captionTracks = trackChoices(tracks, C.TRACK_TYPE_TEXT)
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (isVod && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) {
                vod.playWhenReady = false
            }
            if (!playWhenReady) {
                endTuneHold()
                probe.pause()
            }
            updateProgressClock()
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            updateProgressClock()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!started || released || url == null || state is State.Failed) return
            if (isVod) vodPosition()
            probe.error(error.errorCode)
            val status = error.findCause<HttpDataSource.InvalidResponseCodeException>()?.responseCode
            val causeName = error.cause?.javaClass?.simpleName ?: "none"
            Log.w(
                TAG,
                "ERROR code=${error.errorCodeName}(${error.errorCode}) status=$status cause=$causeName " +
                    "hasPlayed=$hasPlayedCurrentStream usedFallback=$usedFallbackUrl",
            )
            // An internal Media3 timeout and our timer can arrive together. They run
            // on the same looper and neither can restart an already failed selection.
            if (budget.expired(SystemClock.elapsedRealtime())) {
                finishFailure(problemText(error))
                return
            }
            val action = Recovery.afterError(
                status = status,
                hasPlayed = hasPlayedCurrentStream,
                canForceHls = !triedForceHls && diagnostics.container != "HLS" &&
                    error.findCause<UnrecognizedInputFormatException>() != null,
                hasAlternate = !isVod && !usedFallbackUrl && fallbackUrl != null && fallbackUrl != url,
                recoverable = isRecoverableError(error, status),
                behindLiveWindow = !isVod && error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,
            )
            when (action) {
                Recovery.Action.FORCE_HLS -> {
                    triedForceHls = true
                    url?.let { if (isVod) loadVod(it, forceHls = true) else load(it, forceHls = true) }
                }
                Recovery.Action.OTHER_FORMAT -> {
                    usedFallbackUrl = true
                    triedForceHls = false
                    url = fallbackUrl
                    Log.i(TAG, "Falling back to alternate stream format")
                    fallbackUrl?.let { load(it, forceHls = false) }
                }
                Recovery.Action.RECONNECT -> if (!reconnect()) finishFailure(problemText(error))
                Recovery.Action.STOP -> finishFailure(problemText(error))
            }
        }
    }

    private val outputWindow = Timeline.Window()

    private fun acknowledge(event: AnalyticsListener.EventTime, at: Long, audioOnly: Boolean) {
        if (released || !started || output.confirmed || state is State.Failed) return
        if (event.windowIndex !in 0 until event.timeline.windowCount) return
        val id = event.timeline.getWindow(event.windowIndex, outputWindow).mediaItem.mediaId
        if (id != player.currentMediaItem?.mediaId) return
        val confirmed = output.acknowledge(
            id, at, audioOnly,
            hasAudio = audioOnly && player.currentTracks.isTypeSelected(C.TRACK_TYPE_AUDIO),
            hasVideo = audioOnly && player.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO),
        ) { sourceId, fallback -> onFirstPlayed?.invoke(sourceId, fallback) }
        if (confirmed) endTuneHold()
    }

    private val analytics = object : AnalyticsListener {
        override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
            probe.state(eventTime, state, player.playWhenReady)
            if (BuildConfig.BUILD_TYPE == "suite" && state == Player.STATE_READY) probe.observeMotion(player, main)
        }

        override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
            acknowledge(eventTime, renderTimeMs, audioOnly = false)
            probe.frame(eventTime, renderTimeMs)
            if (BuildConfig.BUILD_TYPE == "suite") probe.observeMotion(player, main)
        }

        override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
            acknowledge(eventTime, eventTime.realtimeMs, audioOnly = true)
            probe.audio(eventTime, player)
        }

        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            diagnostics = diagnostics.copy(videoDecoder = decoderName)
            Log.i(TAG, "Video decoder=$decoderName init=${initializationDurationMs}ms")
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            diagnostics = diagnostics.copy(
                videoWidth = format.width,
                videoHeight = format.height,
                frameRate = format.frameRate,
                videoCodec = videoCodecLabel(format.sampleMimeType),
                videoBitrate = format.bitrate,
            )
            Log.i(TAG, "Video format=${format.width}x${format.height}@${format.frameRate} mime=${format.sampleMimeType}")
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            diagnostics = diagnostics.copy(audioDecoder = decoderName)
            Log.i(TAG, "Audio decoder=$decoderName init=${initializationDurationMs}ms")
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            diagnostics = diagnostics.copy(
                audioCodec = audioCodecLabel(format.sampleMimeType),
                audioChannels = format.channelCount,
            )
            Log.i(TAG, "Audio format=${format.channelCount}ch@${format.sampleRate}Hz mime=${format.sampleMimeType}")
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            diagnostics = diagnostics.copy(droppedFrames = diagnostics.droppedFrames + droppedFrames)
            probe.drops(eventTime, droppedFrames)
            signal.recordDropped(SystemClock.elapsedRealtime(), droppedFrames)
            Log.w(TAG, "Dropped $droppedFrames video frames in ${elapsedMs}ms (total=${diagnostics.droppedFrames})")
        }

        override fun onBandwidthEstimate(
            eventTime: AnalyticsListener.EventTime,
            totalLoadTimeMs: Int,
            totalBytesLoaded: Long,
            bitrateEstimate: Long,
        ) {
            bandwidthBps = bitrateEstimate
        }

        override fun onAudioUnderrun(
            eventTime: AnalyticsListener.EventTime,
            bufferSize: Int,
            bufferSizeMs: Long,
            elapsedSinceLastFeedMs: Long,
        ) {
            probe.underrun(eventTime)
            Log.w(TAG, "Audio underrun buffer=${bufferSizeMs}ms elapsed=${elapsedSinceLastFeedMs}ms")
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: IOException,
            wasCanceled: Boolean,
        ) {
            val status = error.findCause<HttpDataSource.InvalidResponseCodeException>()?.responseCode
            Log.w(
                TAG,
                "LoadError dataType=${mediaLoadData.dataType} status=$status " +
                    "error=${error.javaClass.simpleName} canceled=$wasCanceled",
            )
        }
    }

    private val captioning = context.getSystemService(CaptioningManager::class.java)

    init {
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        followPreferences()
    }

    /** Sound and captions as last picked in the player. Until then, captions follow the Shield's own captions setting. */
    private fun followPreferences() {
        val captionsOn = if (disableTextTracks) {
            false
        } else {
            preferences.captionsOn ?: (captioning?.isEnabled == true)
        }
        val captionsLanguage = if (preferences.captionsOn == null) captioning?.locale?.toLanguageTag() else preferences.captionsLanguage
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(preferences.audioLanguage)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !captionsOn)
            .setPreferredTextLanguage(captionsLanguage ?: shieldLanguage())
            .setSelectUndeterminedTextLanguage(true)
            .build()
    }

    /** Plays [choice] for sound, and its language on the channels after when they have it. */
    fun pickAudio(choice: TrackChoice) {
        preferences.audioLanguage = choice.language
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(choice.language)
            .setOverrideForType(TrackSelectionOverride(choice.group, choice.index))
            .build()
    }

    /** Shows [choice], or no captions when it's null. The channels after follow it. */
    fun pickCaptions(choice: TrackChoice?) {
        preferences.captionsOn = choice != null
        preferences.captionsLanguage = choice?.language
        val parameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, choice == null)
            .setPreferredTextLanguage(choice?.language ?: shieldLanguage())
        if (choice != null) parameters.setOverrideForType(TrackSelectionOverride(choice.group, choice.index))
        player.trackSelectionParameters = parameters.build()
    }

    /**
     * Plays [url] from its live edge, asking as [userAgent] (or Couchside when
     * null). If [fallbackUrl] is given and initial loading of [url] fails, the
     * player automatically retries with [fallbackUrl] (e.g. HLS -> MPEG-TS).
     */
    fun play(
        sourceId: String,
        url: String,
        userAgent: String?,
        fallbackUrl: String? = null,
        action: StartKind = StartKind.TILE,
        selectedAt: Long = SystemClock.elapsedRealtime(),
    ) {
        if (released) return
        endTuneHold()
        output.select(sourceId)
        probe.select(action, selectedAt)
        followPreferences()
        asked = url
        this.url = url
        this.fallbackUrl = fallbackUrl?.takeIf { it != url }
        this.userAgent = userAgent
        usedFallbackUrl = false
        triedForceHls = false
        hasPlayedCurrentStream = false
        suspendProgress()
        budget = RecoveryBudget()
        val fresh = action == StartKind.FULL || action == StartKind.STEP
        load(url, forceHls = false, freshTune = fresh)
    }

    /**
     * Plays a VOD movie or episode at [url], preserving [userAgent] and seeking
     * to [startPositionMs] when non-zero. Unlike [play], does not lock live speed
     * or treat [Player.STATE_ENDED] as a dropped live channel.
     */
    fun playVod(
        url: String,
        userAgent: String?,
        startPositionMs: Long = 0L,
        action: StartKind = StartKind.VOD,
        selectedAt: Long = SystemClock.elapsedRealtime(),
    ) {
        if (released) return
        endTuneHold()
        output.select(null)
        probe.select(action, selectedAt)
        asked = url
        this.url = url
        this.fallbackUrl = null
        this.userAgent = userAgent
        usedFallbackUrl = false
        triedForceHls = false
        hasPlayedCurrentStream = false
        vod = VodProgress(startPositionMs)
        resumeUnavailable = false
        suspendProgress()
        budget = RecoveryBudget()
        loadVod(url, forceHls = false)
    }

    /** Keep movie speed, track selection and play intent on the same ExoPlayer. */
    private fun loadVod(url: String, forceHls: Boolean) {
        state = State.Loading
        measuredDelaySec = null
        val uri = url.toUri()
        val isHls = forceHls || inferIsHls(uri)
        signal.reset()
        loadControl.opening(fillsUp = true)
        diagnostics = StreamDiagnostics(container = if (isHls) "HLS" else "VOD")
        val item = MediaItem.Builder()
            .setUri(uri)
            .apply { if (isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .apply { probe.opening(this, if (isHls) StreamKind.HLS else StreamKind.FILE, output.open(false)) }
            .build()
        val source = if (isHls) {
            hlsSourceFactory.createMediaSource(item)
        } else {
            progressiveSourceFactory.createMediaSource(item)
        }
        val resumeMs = vod.resumeMs
        if (resumeMs > 0L) player.setMediaSource(source, resumeMs) else player.setMediaSource(source)
        if (started) {
            player.playWhenReady = vod.playWhenReady
            prepare()
        }
    }

    /** Live Retry goes through BackgroundPlayer, which can also retry a refused request. */
    fun retryVod() {
        if (!isVod || released || state !is State.Failed) return
        val current = asked ?: return
        endTuneHold()
        output.select(null)
        probe.select(StartKind.RETRY, SystemClock.elapsedRealtime())
        suspendProgress()
        budget = RecoveryBudget()
        hasPlayedCurrentStream = false
        loadVod(current, forceHls = triedForceHls)
    }

    /** Whether it's playing what [url] would, or about to: it was asked for it, or it's on it after the other format failed. */
    fun carries(url: String): Boolean = !released && (url == asked || url == this.url) && state !is State.Failed

    /** Shows [message] in place of a channel that can't play at all. */
    fun fail(message: String, action: StartKind? = null, selectedAt: Long = SystemClock.elapsedRealtime()) {
        if (released) return
        if (action != null) probe.select(action, selectedAt)
        stopOutput()
        probe.fail()
        clear()
        state = State.Failed(message)
    }

    /** Lets go of the channel, with nothing to go on with when the app is back on screen. */
    fun clear() {
        if (released) return
        suspendProgress()
        stopOutput()
        probe.stop()
        asked = null
        url = null
        fallbackUrl = null
        hasPlayedCurrentStream = false
        player.stop()
        player.clearMediaItems()
        state = State.Loading
    }

    /** The app is on screen: play, opening the stream again if it was let go. */
    fun start() {
        if (released) return
        started = true
        if (state is State.Failed) return
        if (url != null && player.playbackState == Player.STATE_IDLE) {
            loadControl.endStartup()
            probe.resuming()
            state = State.Loading
            if (isVod) {
                if (vod.seekable != false) player.seekTo(vod.resumeMs)
            } else {
                player.seekToDefaultPosition()
                timeShift = timeShift.live()
            }
            prepare()
        }
        player.playWhenReady = !isVod || vod.playWhenReady
    }

    /** The app left the screen: let go of the stream, so it doesn't hold a connection in the background. */
    fun stop() {
        if (released) return
        if (isVod) vodPosition()
        started = false
        suspendProgress()
        stopOutput()
        probe.stop()
        player.stop()
    }

    fun release() {
        if (released) return
        released = true
        suspendProgress()
        stopOutput()
        probe.release()
        player.removeAnalyticsListener(analytics)
        player.removeListener(listener)
        // Stopping lets go of the stream and the decoders on the player's own thread. Releasing waits
        // for that, up to half a second with the screen frozen, so it's left until there's nothing to wait for.
        player.clearVideoSurface()
        player.stop()
        main.postDelayed({ player.release() }, RELEASE_AFTER_MS)
    }

    /**
     * For captions with no language of their own to go by: the Shield's. A
     * stream's captions are often not marked as its default, and with no
     * language to match they wouldn't come on at all.
     */
    private fun shieldLanguage(): String = Locale.getDefault().toLanguageTag()

    /** Computes live delay from HLS PROGRAM-DATE-TIME (`windowStartTimeMs`), clamped to 1..180s. */
    fun refreshMeasuredDelay() {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return
        val index = player.currentMediaItemIndex
        if (index !in 0 until timeline.windowCount) return
        val window = timeline.getWindow(index, timelineWindow)
        if (!window.isLive || window.windowStartTimeMs == C.TIME_UNSET) return
        val posMs = player.currentPosition.coerceAtLeast(0L)
        val playheadWallMs = window.windowStartTimeMs + posMs
        val delaySec = ((System.currentTimeMillis() - playheadWallMs) / 1000L).toInt()
        if (delaySec in 1..180) {
            measuredDelaySec = delaySec
        }
    }

    /**
     * One look for the Signal check overlay. [displayHz] is the screen's refresh rate, which the caller
     * reads from its display, since it follows the stream when Match Frame Rate is on.
     */
    fun signalReading(displayHz: Float): SignalReading {
        val now = SystemClock.elapsedRealtime()
        val d = diagnostics
        return SignalReading(
            playing = state is State.Playing && player.playbackState == Player.STATE_READY,
            videoWidth = d.videoWidth.coerceAtLeast(0),
            videoHeight = d.videoHeight.coerceAtLeast(0),
            frameRate = if (d.frameRate > 0f) d.frameRate else 0f,
            displayHz = displayHz,
            recentDropped = signal.recentDropped(now),
            recentRebuffers = signal.recentRebuffers(now),
            totalDropped = d.droppedFrames,
            totalRebuffers = d.rebuffers,
            bufferMs = player.totalBufferedDuration,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            streamBitrateBps = d.videoBitrate.coerceAtLeast(0).toLong(),
            bandwidthBps = bandwidthBps,
        )
    }

    private fun load(targetUrl: String, forceHls: Boolean, freshTune: Boolean = false) {
        signal.reset()
        state = State.Loading
        timeShift = TimeShift()
        measuredDelaySec = null
        val uri = targetUrl.toUri()
        val isHls = forceHls || inferIsHls(uri)
        // Progressive URLs can also be files or opaque endpoints. Only accelerate known TS.
        val fastTs = BuildConfig.IPTV_ONLY && !isVod && freshTune && !isHls &&
            probe.kind == MediaKind.LIVE && uri.lastPathSegment?.endsWith(".ts", ignoreCase = true) == true &&
            (BuildConfig.BUILD_TYPE != "suite" || !PlaybackCapture.referenceTs)
        loadControl.opening(fillsUp = isHls, fastTs = fastTs)
        diagnostics = StreamDiagnostics(container = if (isHls) "HLS" else "MPEG-TS")
        val item = MediaItem.Builder()
            .setUri(uri)
            .apply { if (isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .apply { probe.opening(this, if (isHls) StreamKind.HLS else StreamKind.TS, output.open(usedFallbackUrl), loadControl.startupMs()) }
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setMinPlaybackSpeed(1.0f)
                    .setMaxPlaybackSpeed(1.0f)
                    .build(),
            )
            .build()
        val source = if (isHls) {
            hlsSourceFactory.createMediaSource(item)
        } else {
            progressiveSourceFactory.createMediaSource(item)
        }
        player.setMediaSource(source)
        if (started) {
            prepare()
            player.playWhenReady = true
        }
    }

    /** Opens the stream again after it dropped, unless it has dropped five times in two minutes. */
    private fun reconnect(): Boolean {
        if (!started || released || url == null || !budget.reconnect(SystemClock.elapsedRealtime())) return false
        loadControl.endStartup()
        probe.reconnect()
        Log.i(TAG, "Reconnecting")
        state = State.Loading
        if (isVod) {
            if (vod.seekable != false) player.seekTo(vod.resumeMs)
            player.playWhenReady = vod.playWhenReady
        } else {
            player.seekToDefaultPosition()
            player.playWhenReady = true
        }
        prepare()
        return true
    }

    private companion object {
        const val TAG = "CouchsidePlayback"
        const val PROGRESS_POLL_MS = 1_000L
        const val RELEASE_AFTER_MS = 500L

        val MOVIE_SOUND: AudioAttributes =
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()

        val TS_PAYLOAD_FLAGS =
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
                DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS
    }
}

/**
 * Custom load retry policy tuned for live IPTV: retries transient network and
 * server glitches quickly (up to 6 times) without wasting time retrying auth,
 * not-found, or malformed-format errors.
 */
@OptIn(UnstableApi::class)
private class LiveLoadErrorHandlingPolicy : DefaultLoadErrorHandlingPolicy(Recovery.loadLimit) {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val error = loadErrorInfo.exception
        val invalid = error is ParserException || error is UnrecognizedInputFormatException || error is FileNotFoundException
        val status = error.findCause<HttpDataSource.InvalidResponseCodeException>()?.responseCode
        return Recovery.delayMs(loadErrorInfo.errorCount, status, invalid) ?: C.TIME_UNSET
    }
}

@OptIn(UnstableApi::class)
private fun inferIsHls(uri: Uri): Boolean =
    Util.inferContentType(uri) == C.CONTENT_TYPE_HLS

private fun isRecoverableError(error: PlaybackException, status: Int?): Boolean {
    if (status == 401 || status == 403 || status == 404) return false
    return error.errorCode in 2000..2999 ||
        error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED
}

private fun decoderTag(decoderName: String): String {
    val lower = decoderName.lowercase(Locale.US)
    return when {
        "ffmpeg" in lower -> "FFmpeg"
        lower.startsWith("c2.android.") || lower.startsWith("omx.google.") -> "SW"
        else -> "HW"
    }
}

private fun videoCodecLabel(mime: String?): String? = when (mime) {
    MimeTypes.VIDEO_H264 -> "H.264"
    MimeTypes.VIDEO_H265 -> "HEVC"
    MimeTypes.VIDEO_MPEG2 -> "MPEG-2"
    MimeTypes.VIDEO_AV1 -> "AV1"
    MimeTypes.VIDEO_VP9 -> "VP9"
    MimeTypes.VIDEO_VP8 -> "VP8"
    MimeTypes.VIDEO_MP4V -> "MPEG-4"
    else -> null
}

private fun audioCodecLabel(mime: String?): String? = when (mime) {
    MimeTypes.AUDIO_AAC -> "AAC"
    MimeTypes.AUDIO_AC3 -> "AC-3"
    MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
    MimeTypes.AUDIO_E_AC3_JOC -> "Atmos"
    MimeTypes.AUDIO_AC4 -> "AC-4"
    MimeTypes.AUDIO_DTS -> "DTS"
    MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
    MimeTypes.AUDIO_TRUEHD -> "TrueHD"
    MimeTypes.AUDIO_MPEG -> "MP3"
    MimeTypes.AUDIO_MPEG_L2 -> "MP2"
    MimeTypes.AUDIO_OPUS -> "Opus"
    MimeTypes.AUDIO_FLAC -> "FLAC"
    MimeTypes.AUDIO_VORBIS -> "Vorbis"
    else -> null
}

private fun channelLabel(count: Int): String? = when (count) {
    Format.NO_VALUE -> null
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    else -> "${count}ch"
}

/** What went wrong with a channel, movie or episode, for the person at the TV. Never the exception's own message: it can hold the address. */
private fun problemText(error: PlaybackException): String {
    val status = error.findCause<HttpDataSource.InvalidResponseCodeException>()?.responseCode
    return when {
        status == 401 || status == 403 ->
            "The server turned this down. The login may have run out, or all its streams may be in use."
        status == 404 -> "The server doesn't have this right now. Try something else."
        status != null -> "The server answered with an error (HTTP $status). Try again in a minute."
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
            "Couldn't connect to the server. Check that the Shield is online and the server is up."
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            error.errorCode == PlaybackException.ERROR_CODE_TIMEOUT ->
            "The server took too long to answer. Try again in a minute."
        error.errorCode in 3000..3999 -> "This stream comes in a form the Shield can't play."
        error.errorCode in 4000..5999 -> "The Shield couldn't decode this stream's picture or sound."
        else -> "This didn't play. Try again, or pick something else."
    }
}

private inline fun <reified T : Throwable> Throwable.findCause(): T? =
    generateSequence(this) { it.cause }.take(10).filterIsInstance<T>().firstOrNull()
