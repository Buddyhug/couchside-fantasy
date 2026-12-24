package com.buddyhug.couchside.playback

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import com.buddyhug.couchside.core.karaoke.PitchDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive

/** The mic can't be opened: none plugged in, or another app holds it. */
class MicUnavailable(message: String) : Exception(message)

/**
 * Karaoke Sing mode's ears: the pitch heard on a USB mic, about 43 times a second, as a MIDI number
 * (null for silence). The Shield remote's mic is for voice search only, so a USB mic is preferred.
 * Needs RECORD_AUDIO, asked for before this starts. Throws [MicUnavailable], and nothing else, when the mic
 * can't be opened or started: an exception of any other kind would close the whole app.
 */
object MicPitch {
    private const val RATE = 44_100
    private const val WINDOW = 2048
    private const val HOP = 1024

    /** A USB mic (or USB headset) plugged into the TV, if there is one. */
    fun usbMic(context: Context): AudioDeviceInfo? {
        val audio = context.getSystemService(AudioManager::class.java) ?: return null
        return audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
    }

    @SuppressLint("MissingPermission")
    fun pitches(context: Context): Flow<Double?> = flow {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw MicUnavailable("This TV can't record sound.")
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, WINDOW * 4))
        } catch (e: IllegalArgumentException) {
            throw MicUnavailable("The mic won't open: ${e.message}")
        } catch (e: SecurityException) {
            // The permission was taken back in the TV's settings while the app was open.
            throw MicUnavailable("Couchside isn't allowed to use the mic. Allow it in the TV's settings, under Apps.")
        } catch (e: UnsupportedOperationException) {
            throw MicUnavailable("This TV can't record sound.")
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw MicUnavailable("The mic won't open. Plug in a USB mic and try again.")
        }
        usbMic(context)?.let { record.setPreferredDevice(it) }
        val detector = PitchDetector(RATE)
        val block = ShortArray(HOP)
        val frame = FloatArray(WINDOW)
        try {
            try {
                record.startRecording()
            } catch (e: IllegalStateException) {
                // Another app holds the mic, or it was unplugged between the two lines above.
                throw MicUnavailable("The mic won't start. Check that it's plugged in and no other app is using it.")
            }
            // Android can refuse without throwing: a mic that never started would read nothing for ever.
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw MicUnavailable("The mic won't start. Check that it's plugged in and no other app is using it.")
            }
            while (currentCoroutineContext().isActive) {
                val n = record.read(block, 0, HOP)
                if (n < 0) throw MicUnavailable("The mic stopped. Check that it's still plugged in.")
                if (n == 0) {
                    // Nothing to read yet: don't spin, and let a cancel through.
                    delay(10)
                    continue
                }
                // Slide the window along: the newest n samples go on the end.
                System.arraycopy(frame, n, frame, 0, WINDOW - n)
                for (i in 0 until n) frame[WINDOW - n + i] = block[i] / 32768f
                emit(detector.pitchHz(frame)?.let(PitchDetector::midiOf))
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }.flowOn(Dispatchers.IO)
}
