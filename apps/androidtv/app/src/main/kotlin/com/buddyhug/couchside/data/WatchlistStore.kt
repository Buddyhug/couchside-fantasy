package com.buddyhug.couchside.data

import android.content.Context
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

class WatchlistStore(context: Context) {
    private val prefs = context.getSharedPreferences("couchside_watchlist", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): List<WatchlistItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<WatchlistItem>>(raw).sortedByDescending { it.addedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun toggle(item: WatchlistItem): List<WatchlistItem> {
        val current = load()
        val updated = if (current.any { it.key == item.key }) {
            current.filterNot { it.key == item.key }
        } else {
            (listOf(item.copy(addedAt = System.currentTimeMillis())) + current).take(MAX_ITEMS)
        }
        prefs.edit().putString(KEY_ITEMS, json.encodeToString(updated)).apply()
        return updated
    }

    companion object {
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 60
    }
}
