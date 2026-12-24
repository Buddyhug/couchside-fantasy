package com.buddyhug.couchside.playback

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import com.buddyhug.couchside.core.karaoke.HitFinder
import com.buddyhug.couchside.core.karaoke.PitchDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive

/** What one of two mics heard: which mic (0 or 1), and the pitch as a MIDI number, null for silence. */
data class MicHeard(val mic: Int, val midi: Double?)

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

    /** Blocks (about 1.4 s of singing) that must sound exactly alike before two mics are taken for one. */
    private const val SAME_BLOCKS = 60

    /** Anything that brings sound in by USB: a mic, a headset, a wireless mics' receiver, a mixer or an adapter. */
    private val USB_INPUTS = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY)

    /** The first USB sound input plugged into the TV, if there is one. */
    fun usbMic(context: Context): AudioDeviceInfo? = usbMics(context).firstOrNull()

    private fun usbMics(context: Context): List<AudioDeviceInfo> {
        val audio = context.getSystemService(AudioManager::class.java) ?: return emptyList()
        return audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in USB_INPUTS }
    }

    fun pitches(context: Context): Flow<Double?> = listen(usbMic(context), channels = 1).map { it.pitches[0] }

    /**
     * Two singers' pitches, each with its mic's number (0 or 1). Two mics on one USB adapter, as SingStar's
     * are, come as the left and right of one sound; two USB mics are opened one each, which not every TV
     * allows. [onProblem] says when only one can be heard, and the other goes on.
     */
    fun pair(context: Context, onProblem: (String) -> Unit): Flow<MicHeard> {
        val mics = usbMics(context)
        if (mics.size >= 2) {
            return mics.take(2).mapIndexed { i, mic ->
                listen(mic, channels = 1).map { MicHeard(i, it.pitches[0]) }.catch { e ->
                    if (e !is MicUnavailable) throw e
                    onProblem("Only one mic can be heard. This TV may need both mics on one USB adapter, as SingStar's are.")
                }
            }.merge()
        }
        return flow {
            var same = 0
            listen(mics.firstOrNull(), channels = 2).collect { heard ->
                if (heard.pitches.any { it != null }) same = if (heard.alike) same + 1 else 0
                if (same == SAME_BLOCKS) onProblem("Only one mic heard, so both singers get its score.")
                heard.pitches.forEachIndexed { i, midi -> emit(MicHeard(i, midi)) }
            }
        }
    }

    /** Each clap or "ta" on the mic, as how many ms ago it started when it's handed over. */
    fun claps(context: Context): Flow<Long> = flow {
        val record = open(usbMic(context) ?: throw MicUnavailable("No USB mic found. Plug one in first."), MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, WINDOW * 4)
        val finder = HitFinder(RATE)
        val block = ShortArray(HOP)
        try {
            start(record)
            while (currentCoroutineContext().isActive) {
                val n = record.read(block, 0, block.size)
                if (n < 0) throw MicUnavailable("The mic stopped. Check that it's still plugged in.")
                if (n == 0) delay(10)
                finder.find(block, n)?.let { emit((n - it) * 1000L / RATE) }
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    /** One moment of listening: the pitch on each channel, and whether the channels were exactly the same sound. */
    private class Heard(val pitches: List<Double?>, val alike: Boolean)

    private fun listen(mic: AudioDeviceInfo?, channels: Int): Flow<Heard> = flow {
        val shape = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val record = open(mic, MediaRecorder.AudioSource.MIC, RATE, shape, WINDOW * 4 * channels)
        val detector = PitchDetector(RATE)
        val block = ShortArray(HOP * channels)
        val frames = List(channels) { FloatArray(WINDOW) }
        var routed = false
        try {
            start(record)
            while (currentCoroutineContext().isActive) {
                val n = record.read(block, 0, block.size)
                if (n < 0) throw MicUnavailable("The mic stopped. Check that it's still plugged in.")
                if (n == 0) {
                    // Nothing to read yet: don't spin, and let a cancel through.
                    delay(10)
                    continue
                }
                if (!routed) {
                    routed = true
                    // Asked for one mic and given another: two singers would be scored by the same voice.
                    if (channels == 1 && mic != null && record.routedDevice.let { it != null && it.id != mic.id }) {
                        throw MicUnavailable("The TV is listening to another mic.")
                    }
                }
                // Slide each window along: the newest samples go on the end, in turns when there are two channels.
                val step = n / channels
                frames.forEachIndexed { c, frame ->
                    System.arraycopy(frame, step, frame, 0, WINDOW - step)
                    for (i in 0 until step) frame[WINDOW - step + i] = block[i * channels + c] / 32768f
                }
                val alike = channels == 2 && (0 until step).all { block[it * 2] == block[it * 2 + 1] }
                emit(Heard(frames.map { f -> detector.pitchHz(f)?.let(PitchDetector::midiOf) }, alike))
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }.flowOn(Dispatchers.IO)

    /** Opens [mic], or the TV's own choice, without starting it. Throws only [MicUnavailable]. */
    @SuppressLint("MissingPermission")
    internal fun open(mic: AudioDeviceInfo?, source: Int, rate: Int, shape: Int, bytes: Int): AudioRecord {
        val min = AudioRecord.getMinBufferSize(rate, shape, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) throw MicUnavailable("This TV can't record sound.")
        // Whole moments of 4 bytes, the most a moment takes here: Android refuses a buffer that ends partway through one.
        val size = (maxOf(min, bytes) + 3) / 4 * 4
        val record = try {
            AudioRecord(source, rate, shape, AudioFormat.ENCODING_PCM_16BIT, size)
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
        mic?.let { record.setPreferredDevice(it) }
        return record
    }

    /** Starts [record]. Throws only [MicUnavailable]. */
    internal fun start(record: AudioRecord) {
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
    }
}
