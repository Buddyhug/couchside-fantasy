package com.buddyhug.couchside.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.FilteringMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import com.buddyhug.couchside.core.karaoke.VocalMix
import okhttp3.OkHttpClient
import java.nio.ByteBuffer

/** Turns a split song's four channels into stereo, with the singer at [percent]. Other sound passes untouched. */
@OptIn(UnstableApi::class)
class VocalMixProcessor : BaseAudioProcessor() {
    /** Set from the screen, read by the playback thread. */
    @Volatile
    var percent: Int = VocalMix.DEFAULT

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.channelCount == VocalMix.CHANNELS_IN && inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val output = replaceOutputBuffer(inputBuffer.remaining() / 2)
        VocalMix.mix(inputBuffer, output, percent)
        output.flip()
    }
}

/**
 * A player for one karaoke song: [songUrl] as it is, or, with [splitUrl], its music and singer from the
 * PC's split file, mixed by [mix] (with the picture still from the song when it's a video).
 */
@OptIn(UnstableApi::class)
fun karaokePlayer(
    context: Context,
    http: OkHttpClient,
    headers: Map<String, String>,
    songUrl: String,
    splitUrl: String?,
    mix: VocalMixProcessor,
): ExoPlayer {
    val renderers = object : DefaultRenderersFactory(context) {
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setAudioProcessors(arrayOf(mix)).build()
    }
    val sources = DefaultMediaSourceFactory(OkHttpDataSource.Factory(http).setDefaultRequestProperties(headers))
    val song = sources.createMediaSource(MediaItem.fromUri(songUrl))
    return ExoPlayer.Builder(context, renderers).setMediaSourceFactory(sources).build().apply {
        if (splitUrl == null) {
            setMediaSource(song)
        } else {
            setMediaSource(MergingMediaSource(sources.createMediaSource(MediaItem.fromUri(splitUrl)), FilteringMediaSource(song, C.TRACK_TYPE_VIDEO)))
        }
        playWhenReady = true
        prepare()
    }
}
