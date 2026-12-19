package com.buddyhug.couchside.playback

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.CaptioningManager
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.UnrecognizedInputFormatException
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import java.util.Locale
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol

/**
 * Plays one live channel at a time through ExoPlayer. A stream can be
 * MPEG-TS or HLS; one whose address doesn't say which is read as MPEG-TS
 * first, then as HLS. Stream addresses carry logins, so nothing here logs or
 * shows them: problems are put in plain words instead. Use it from the main
 * thread.
 */
@OptIn(UnstableApi::class)
class LivePlayback(
    context: Context,
    http: OkHttpClient,
    private val preferences: TrackPreferences,
    handleAudioFocus: Boolean = true,
    maxVideoHeight: Int? = null,
) {
    sealed interface State {
        data object Loading : State

        data object Playing : State

        data class Failed(val message: String) : State
    }

    var state: State by mutableStateOf(State.Loading)
        private set

    /**
     * Who the channel's server is asked as: null for Couchside, whose
     * User-Agent the client sends. ExoPlayer's loading threads read it.
     */
    @Volatile
    private var userAgent: String? = null

    private val streamHttp: OkHttpClient = http.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .retryOnConnectionFailure(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val loadControl = DefaultLoadControl.Builder()
        .setAllocator(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE))
        .setBufferDurationsMs(
            /* minBufferMs = */ 20_000,
            /* maxBufferMs = */ 45_000,
            /* bufferForPlaybackMs = */ 1_500,
            /* bufferForPlaybackAfterRebufferMs = */ 2_500,
        )
        .setPrioritizeTimeOverSizeThresholds(true)
        .setBackBuffer(/* backBufferDurationMs = */ 0, /* retainBackBufferFromKeyframe = */ false)
        .build()

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setLoadControl(loadControl)
        .setLivePlaybackSpeedControl(
            DefaultLivePlaybackSpeedControl.Builder()
                .setFallbackMinPlaybackSpeed(0.98f)
                .setFallbackMaxPlaybackSpeed(1.02f)
                .build(),
        )
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                ResolvingDataSource.Factory(OkHttpDataSource.Factory(streamHttp)) { spec ->
                    userAgent?.let { spec.withAdditionalHeaders(mapOf("User-Agent" to it)) } ?: spec
                },
                // Many IPTV streams start between keyframes; without this they stay black until one comes.
                DefaultExtractorsFactory().setTsExtractorFlags(
                    DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                        DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
                ),
            ),
        )
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            /* handleAudioFocus = */ handleAudioFocus,
        )
        .build()
        .apply {
            if (maxVideoHeight != null) {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(1920, maxVideoHeight)
                    .build()
            }
        }

    fun setMuted(muted: Boolean) {
        player.volume = if (muted) 0f else 1f
    }

    /** The stream's audio tracks the Shield can play. Picking between them means two or more. */
    var audioTracks: List<TrackChoice> by mutableStateOf(emptyList())
        private set

    /** The stream's captions and subtitles the Shield can show. */
    var captionTracks: List<TrackChoice> by mutableStateOf(emptyList())
        private set

    private var url: String? = null
    private var triedHls = false
    private var started = false
    private var released = false

    /** When the stream was opened again after it dropped, to give up when it keeps dropping. */
    private val reconnects = ArrayDeque<Long>()

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> {
                    Log.i("CouchsidePlayback", "READY buffered=${player.totalBufferedDuration}ms")
                    state = State.Playing
                }
                Player.STATE_BUFFERING -> {
                    Log.i("CouchsidePlayback", "BUFFERING buffered=${player.totalBufferedDuration}ms")
                    if (state !is State.Failed) state = State.Loading
                }
                Player.STATE_ENDED ->
                    if (!reconnect()) state = State.Failed("The channel stopped sending. Press OK to try again.")
                else -> Unit
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            audioTracks = trackChoices(tracks, C.TRACK_TYPE_AUDIO)
            captionTracks = trackChoices(tracks, C.TRACK_TYPE_TEXT)
        }

        override fun onPlayerError(error: PlaybackException) {
            val wasPlaying = state == State.Playing
            when {
                // Fell too far behind live: jump back to now.
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> {
                    player.seekToDefaultPosition()
                    player.prepare()
                }
                !triedHls && error.findCause<UnrecognizedInputFormatException>() != null -> {
                    triedHls = true
                    load(asHls = true)
                }
                wasPlaying && error.errorCode in IO_ERRORS && reconnect() -> Unit
                else -> state = State.Failed(problemText(error))
            }
        }
    }

    init {
        player.addListener(listener)
        // Until the person picks in the player, captions follow the Shield's own captions setting.
        val captioning = context.getSystemService(CaptioningManager::class.java)
        val captionsOn = preferences.captionsOn ?: (captioning?.isEnabled == true)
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

    /** Plays [url] from its live edge, asking as [userAgent], or as Couchside when it's null. */
    fun play(url: String, userAgent: String?) {
        if (released) return
        this.url = url
        this.userAgent = userAgent
        triedHls = false
        reconnects.clear()
        load(asHls = false)
    }

    /** Opens the channel again, such as after a problem. */
    fun retry() {
        url?.let { play(it, userAgent) }
    }

    /** Shows [message] in place of a channel that can't play at all. */
    fun fail(message: String) {
        if (released) return
        url = null
        player.stop()
        player.clearMediaItems()
        state = State.Failed(message)
    }

    /** The app is on screen: play, opening the stream again if it was let go. */
    fun start() {
        if (released) return
        started = true
        if (url != null && player.playbackState == Player.STATE_IDLE) {
            state = State.Loading
            player.seekToDefaultPosition()
            player.prepare()
        }
        player.playWhenReady = true
    }

    /** The app left the screen: let go of the stream, so it doesn't hold a connection in the background. */
    fun stop() {
        if (released) return
        started = false
        player.stop()
    }

    fun release() {
        if (released) return
        released = true
        player.removeListener(listener)
        player.release()
    }

    /**
     * For captions with no language of their own to go by: the Shield's. A
     * stream's captions are often not marked as its default, and with no
     * language to match they wouldn't come on at all.
     */
    private fun shieldLanguage(): String = Locale.getDefault().toLanguageTag()

    private fun load(asHls: Boolean) {
        val url = url ?: return
        state = State.Loading
        val item = MediaItem.Builder()
            .setUri(url)
            .apply { if (asHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
            .build()
        player.setMediaItem(item)
        if (started) {
            player.prepare()
            player.playWhenReady = true
        }
    }

    /** Opens the stream again after it dropped, unless it has dropped three times in a minute. */
    private fun reconnect(): Boolean {
        val now = SystemClock.elapsedRealtime()
        while (reconnects.isNotEmpty() && now - reconnects.first() > 60_000) reconnects.removeFirst()
        if (url == null || reconnects.size >= 3) return false
        reconnects.addLast(now)
        state = State.Loading
        player.seekToDefaultPosition()
        player.prepare()
        return true
    }

    private companion object {
        val IO_ERRORS = 2000..2999
    }
}

/** What went wrong, for the person at the TV. Never the exception's own message: it can hold the address. */
private fun problemText(error: PlaybackException): String {
    val status = error.findCause<HttpDataSource.InvalidResponseCodeException>()?.responseCode
    return when {
        status == 401 || status == 403 ->
            "The server turned this channel down. The login may have run out, or all its streams may be in use."
        status == 404 -> "The server doesn't have this channel right now. Try another one."
        status != null -> "The channel's server answered with an error (HTTP $status). Try again in a minute."
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ->
            "Couldn't connect to the channel's server. Check that the Shield is online and the server is up."
        error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "The channel's server took too long to answer. Try again in a minute."
        error.errorCode in 3000..3999 -> "This channel sends its stream in a form the Shield can't play."
        error.errorCode in 4000..5999 -> "The Shield couldn't decode this channel's picture or sound."
        else -> "This channel didn't play. Try again, or pick another channel."
    }
}

private inline fun <reified T : Throwable> Throwable.findCause(): T? =
    generateSequence(this) { it.cause }.take(10).filterIsInstance<T>().firstOrNull()
