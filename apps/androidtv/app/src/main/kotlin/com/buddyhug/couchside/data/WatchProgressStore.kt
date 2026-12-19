package com.buddyhug.couchside.data

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Saved playback position for a Movie or TV Show episode, backing "Continue Watching". */
@Serializable
data class WatchProgress(
    val key: String,
    val sourceId: String,
    /** "movie" or "episode". */
    val kind: String,
    val itemId: String,
    val title: String,
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val extension: String? = null,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = System.currentTimeMillis(),
) {
    val fraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val minutesLeft: Int
        get() = ((durationMs - positionMs).coerceAtLeast(0L) / 60_000L).toInt()
}

class WatchProgressStore(context: Context) {
    private val prefs = context.getSharedPreferences("couchside_watch_progress", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): List<WatchProgress> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<WatchProgress>>(raw).sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(item: WatchProgress): List<WatchProgress> {
        val current = load().filterNot { it.key == item.key }
        // Remove once watched past 93% (finished), or ignore < 15 seconds in.
        val finished = item.durationMs > 0L && item.positionMs >= (item.durationMs * 0.93).toLong()
        val updated = if (finished || item.positionMs < 15_000L) {
            current
        } else {
            (listOf(item.copy(updatedAt = System.currentTimeMillis())) + current).take(MAX_ITEMS)
        }
        prefs.edit().putString(KEY_ITEMS, json.encodeToString(updated)).apply()
        return updated
    }

    companion object {
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 25
    }
}
