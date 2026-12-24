package com.buddyhug.couchside.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Plays the USB mic through the TV's speakers beside the song, for singing along without a score. The TV
 * and a receiver add their own delay, so this keeps as little waiting as Android allows and drops sound
 * rather than fall behind.
 */
object MicVoice {
    private const val RATE = 48_000

    /** 5 ms of sound. */
    private const val STEP = RATE / 200

    /** Runs until cancelled. [percent] is how loud the voice is, asked for as it goes. Throws only [MicUnavailable]. */
    suspend fun play(context: Context, percent: () -> Int): Unit = withContext(Dispatchers.IO) {
        val mic = MicPitch.usbMic(context) ?: throw MicUnavailable("No USB mic found.")
        // Made for singing live: the shortest way from the mic. Android 9 and older don't have it.
        val source = if (Build.VERSION.SDK_INT >= 29) MediaRecorder.AudioSource.VOICE_PERFORMANCE else MediaRecorder.AudioSource.MIC
        val record = MicPitch.open(mic, source, RATE, AudioFormat.CHANNEL_IN_MONO, 0)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(STEP * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
        } catch (e: RuntimeException) {
            // The builder's own errors, when the TV has no such output.
            record.release()
            throw MicUnavailable("Your voice can't be played on this TV.")
        }
        val block = ShortArray(STEP)
        try {
            MicPitch.start(record)
            track.play()
            while (currentCoroutineContext().isActive) {
                val n = record.read(block, 0, block.size)
                if (n < 0) throw MicUnavailable("The mic stopped. Check that it's still plugged in.")
                if (n == 0) {
                    delay(5)
                    continue
                }
                track.setVolume(percent() / 100f)
                if (track.write(block, 0, n, AudioTrack.WRITE_NON_BLOCKING) < 0) throw MicUnavailable("Your voice can't be played on this TV.")
            }
        } catch (e: IllegalStateException) {
            throw MicUnavailable("Your voice can't be played on this TV.")
        } finally {
            runCatching { record.stop() }
            record.release()
            runCatching { track.pause() }
            track.release()
        }
    }
}
