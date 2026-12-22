package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.channels.ChannelFilter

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

    private companion object {
        const val KEY_HIDE_ADULT = "hide_adult_channels"
        const val KEY_ENGLISH_ONLY = "english_folders_only"
        const val KEY_BUFFER = "buffer_profile"
        const val KEY_NAME = "viewer_name"
        const val KEY_POSTER_TITLES = "poster_titles"
    }
}
