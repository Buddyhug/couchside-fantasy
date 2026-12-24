package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.FrameRateMatching
import com.buddyhug.couchside.core.PictureSize
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.guide.ProgramReminder
import com.buddyhug.couchside.core.xtream.RefreshEvery
import kotlinx.serialization.json.Json

/**
 * Settings for what Live TV lists, how live video buffers, who to greet and how posters look, kept on this
 * Shield in the same preferences file as the startup screen.
 */
class ViewingPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("couchside_app_prefs", Context.MODE_PRIVATE)

    /** The channel filter, with adult channels hidden until the person turns it off. */
    var channelFilter: ChannelFilter
        get() = ChannelFilter(
            hideAdult = prefs.getBoolean(KEY_HIDE_ADULT, true),
            keepCountries = if (prefs.getBoolean(KEY_ENGLISH_ONLY, false)) ChannelFilter.ENGLISH else null,
        )
        set(value) {
            prefs.edit()
                .putBoolean(KEY_HIDE_ADULT, value.hideAdult)
                .putBoolean(KEY_ENGLISH_ONLY, value.keepCountries != null)
                .apply()
        }

    var bufferProfile: BufferProfile
        get() = BufferProfile.fromKey(prefs.getString(KEY_BUFFER, null))
        set(value) {
            prefs.edit().putString(KEY_BUFFER, value.key).apply()
        }

    var pictureSize: PictureSize
        get() = PictureSize.fromKey(prefs.getString(KEY_PICTURE, null))
        set(value) {
            prefs.edit().putString(KEY_PICTURE, value.key).apply()
        }

    var frameRateMatching: FrameRateMatching
        get() = FrameRateMatching.fromKey(prefs.getString(KEY_FRAME_RATE, null))
        set(value) {
            prefs.edit().putString(KEY_FRAME_RATE, value.key).apply()
        }

    /** How far behind the TV's speakers are, in ms, for karaoke's words, notes and score. */
    var karaokeDelayMs: Int
        get() = prefs.getInt(KEY_KARAOKE_DELAY, 0)
        set(value) {
            prefs.edit().putInt(KEY_KARAOKE_DELAY, value).apply()
        }

    /** How long the mic's sound takes to arrive, in ms, such as through a wireless receiver or a mixer: for the score. */
    var karaokeMicDelayMs: Int
        get() = prefs.getInt(KEY_KARAOKE_MIC_DELAY, 0)
        set(value) {
            prefs.edit().putInt(KEY_KARAOKE_MIC_DELAY, value).apply()
        }

    /** How much later than timed the words of the YouTube video [videoId] show, in ms: music videos often start before their song. */
    fun karaokeWordShift(videoId: String): Int = prefs.getInt(KEY_KARAOKE_WORDS + videoId, 0)

    fun setKaraokeWordShift(videoId: String, ms: Int) {
        prefs.edit().apply { if (ms == 0) remove(KEY_KARAOKE_WORDS + videoId) else putInt(KEY_KARAOKE_WORDS + videoId, ms) }.apply()
    }

    /** The parental PIN as [com.buddyhug.couchside.core.PinLock] sealed it, or null for no lock. */
    var pin: String?
        get() = prefs.getString(KEY_PIN, null)
        set(value) {
            prefs.edit().putString(KEY_PIN, value).apply()
        }

    /** The shows to be told about when they start. */
    var reminders: List<ProgramReminder>
        get() = prefs.getString(KEY_REMINDERS, null)?.let {
            try {
                Json.decodeFromString<List<ProgramReminder>>(it)
            } catch (e: IllegalArgumentException) {
                null
            }
        }.orEmpty()
        set(value) {
            prefs.edit().putString(KEY_REMINDERS, Json.encodeToString(value)).apply()
        }

    /** Who the top bar greets. */
    var viewerName: String
        get() = prefs.getString(KEY_NAME, null).orEmpty()
        set(value) {
            prefs.edit().putString(KEY_NAME, value).apply()
        }

    /** Whether a movie's or show's title is written under its poster. */
    var posterTitles: Boolean
        get() = prefs.getBoolean(KEY_POSTER_TITLES, true)
        set(value) {
            prefs.edit().putBoolean(KEY_POSTER_TITLES, value).apply()
        }

    /** Whether the live channel goes on in a small window while browsing other screens. */
    var pictureInPicture: Boolean
        get() = prefs.getBoolean(KEY_PIP, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PIP, value).apply()
        }

    /** Whether an instant replay keeps the live channel in a small window (needs a source that allows two streams). */
    var replayPip: Boolean
        get() = prefs.getBoolean(KEY_REPLAY_PIP, false)
        set(value) {
            prefs.edit().putBoolean(KEY_REPLAY_PIP, value).apply()
        }

    /** Whether a small "Updating…" text shows while the app loads channels and titles again. */
    var updateStatus: Boolean
        get() = prefs.getBoolean(KEY_UPDATE_STATUS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_UPDATE_STATUS, value).apply()
        }

    /** How often the sources' lists are asked for again while the app is closed. */
    var refreshEvery: RefreshEvery
        get() = RefreshEvery.fromKey(prefs.getString(KEY_REFRESH, null))
        set(value) {
            prefs.edit().putString(KEY_REFRESH, value.key).apply()
        }

    private companion object {
        const val KEY_REFRESH = "refresh_while_closed"
        const val KEY_UPDATE_STATUS = "update_status"
        const val KEY_REPLAY_PIP = "replay_pip"
        const val KEY_HIDE_ADULT = "hide_adult_channels"
        const val KEY_ENGLISH_ONLY = "english_folders_only"
        const val KEY_BUFFER = "buffer_profile"
        const val KEY_NAME = "viewer_name"
        const val KEY_PICTURE = "picture_size"
        const val KEY_FRAME_RATE = "frame_rate_matching"
        const val KEY_KARAOKE_DELAY = "karaoke_delay_ms"
        const val KEY_KARAOKE_MIC_DELAY = "karaoke_mic_delay_ms"
        const val KEY_KARAOKE_WORDS = "karaoke_words_"
        const val KEY_PIN = "parental_pin"
        const val KEY_REMINDERS = "program_reminders"
        const val KEY_POSTER_TITLES = "poster_titles"
        const val KEY_PIP = "picture_in_picture"
    }
}
