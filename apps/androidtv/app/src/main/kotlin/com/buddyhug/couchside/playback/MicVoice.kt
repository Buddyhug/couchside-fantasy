package com.buddyhug.couchside.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.buddyhug.couchside.core.karaoke.VoiceEffects
import com.buddyhug.couchside.core.karaoke.VoiceMix

/**
 * Plays what the mics hear through the TV's speakers beside the song. The TV and a receiver add their own
 * delay, so this keeps as little waiting as Android allows and drops sound rather than fall behind.
 * Throws only [MicUnavailable].
 */
class MicVoice(channels: Int) {
    private val effects = List(channels) { VoiceEffects(RATE) }
    private val voice = FloatArray(STEP)
    private val sound = ShortArray(STEP)
    private val track: AudioTrack = try {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(STEP * 2))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    } catch (e: RuntimeException) {
        // The builder's own errors, when the TV has no such output.
        throw MicUnavailable(NO_VOICE)
    }

    init {
        try {
            track.play()
        } catch (e: IllegalStateException) {
            track.release()
            throw MicUnavailable(NO_VOICE)
        }
    }

    /** Plays [count] samples of [heard] ([STEP] at most from each mic, in turns when there are two). */
    fun play(heard: ShortArray, count: Int, mix: VoiceMix) {
        val each = count / effects.size
        voice.fill(0f)
        effects.forEachIndexed { mic, it -> it.add(heard, mic, effects.size, each, mix, voice) }
        for (i in 0 until each) sound[i] = VoiceEffects.sample(voice[i])
        if (track.write(sound, 0, each, AudioTrack.WRITE_NON_BLOCKING) < 0) throw MicUnavailable(NO_VOICE)
    }

    fun close() {
        runCatching { track.pause() }
        track.release()
    }

    companion object {
        /** What TVs play at, so Android has nothing to convert, which would take time. */
        const val RATE = 48_000

        /** 5 ms of sound. */
        const val STEP = RATE / 200

        private const val NO_VOICE = "Your voice can't be played on this TV."

        /** The mic to the speakers and nothing else, until cancelled. [mix] is asked for as it goes. */
        suspend fun play(context: Context, mix: () -> VoiceMix) {
            val mic = MicPitch.usbMic(context) ?: throw MicUnavailable("No USB mic found.")
            MicPitch.voice(mic, mix)
        }
    }
}
