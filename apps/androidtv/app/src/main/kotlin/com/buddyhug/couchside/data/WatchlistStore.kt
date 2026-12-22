package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.profile.ViewerProfiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A Movie or TV Show bookmarked to the user's My Watchlist shelf. */
@Serializable
data class WatchlistItem(
    val key: String,
    val sourceId: String,
    /** "movie" or "series". */
    val kind: String,
    val itemId: Int,
    val title: String,
    val imageUrl: String? = null,
    val rating: String? = null,
    val extension: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
)

/** One profile's watchlist. The first profile keeps the file the app used before profiles. */
class WatchlistStore(context: Context, profileId: String = ViewerProfiles.FIRST_ID) {
    private val prefs = context.getSharedPreferences(ViewerProfiles.scoped("couchside_watchlist", profileId), Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): List<WatchlistItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<WatchlistItem>>(raw).sortedByDescending { it.addedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun applyToggle(existing: List<WatchlistItem>, item: WatchlistItem): List<WatchlistItem> =
        if (existing.any { it.key == item.key }) {
            existing.filterNot { it.key == item.key }
        } else {
            (listOf(item.copy(addedAt = System.currentTimeMillis())) + existing).take(MAX_ITEMS)
        }

    fun write(items: List<WatchlistItem>) {
        prefs.edit().putString(KEY_ITEMS, json.encodeToString(items)).apply()
    }

    fun toggle(item: WatchlistItem): List<WatchlistItem> {
        val updated = applyToggle(load(), item)
        write(updated)
        return updated
    }

    companion object {
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 60
    }
}
