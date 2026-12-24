package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.channels.RecentChannels
import com.buddyhug.couchside.core.profile.ViewerProfiles
import kotlinx.coroutines.CoroutineScope
import java.io.File

/** What one profile keeps: its watchlist, Continue watching, channel edits (favorites included) and Recent. */
class ProfileStores(
    val watchProgress: WatchProgressStore,
    val watchlist: WatchlistStore,
    val edits: ChannelEditStore,
    val recent: RecentChannelStore,
) {
    /** Reads all of it from the Shield. */
    fun load() = ProfileContents(watchProgress.load(), watchlist.load(), edits.load(), recent.load())
}

/** What was in a profile's [ProfileStores]. */
class ProfileContents(
    val watchProgress: List<WatchProgress>,
    val watchlist: List<WatchlistItem>,
    val edits: ChannelEditStore.Loaded,
    val recent: RecentChannels,
)

/**
 * The profiles on this Shield and each one's stores. Sources, settings, the parental PIN and the
 * fantasy pairing are shared by everyone; the rest is the profile's own. The first profile's data stays
 * in the files the app used before profiles, so an update loses nothing.
 */
class ProfileLibrary(private val context: Context, private val scope: CoroutineScope) {
    private val prefs = context.getSharedPreferences("couchside_profiles", Context.MODE_PRIVATE)
    private val opened = HashMap<String, ProfileStores>()

    /** The saved profiles; the first time, one made from the name typed in Settings, which keeps the existing data. */
    fun load(): ViewerProfiles {
        ViewerProfiles.fromJson(prefs.getString(KEY_BOOK, null))?.let { return it }
        val name = context.getSharedPreferences("couchside_app_prefs", Context.MODE_PRIVATE).getString("viewer_name", null).orEmpty()
        return ViewerProfiles.starting(name).also(::save)
    }

    fun save(book: ViewerProfiles) {
        prefs.edit().putString(KEY_BOOK, book.toJson()).apply()
    }

    /** The stores of [profileId]; the same ones every time, so writes still waiting land in order. */
    fun open(profileId: String): ProfileStores = opened.getOrPut(profileId) {
        ProfileStores(
            WatchProgressStore(context, profileId),
            WatchlistStore(context, profileId),
            ChannelEditStore(context, scope, profileId),
            RecentChannelStore(context, scope, profileId),
        )
    }

    /** Deletes everything [profileId] kept. */
    fun erase(profileId: String) {
        opened.remove(profileId)
        for (base in listOf("couchside_watchlist", "couchside_watch_progress")) {
            context.getSharedPreferences(ViewerProfiles.scoped(base, profileId), Context.MODE_PRIVATE).edit().clear().commit()
        }
        File(context.noBackupFilesDir, ViewerProfiles.scoped("channel-edits", profileId)).deleteRecursively()
        File(context.noBackupFilesDir, ViewerProfiles.scoped("recent-channels", profileId) + ".json").delete()
    }

    private companion object {
        const val KEY_BOOK = "book"
    }
}
