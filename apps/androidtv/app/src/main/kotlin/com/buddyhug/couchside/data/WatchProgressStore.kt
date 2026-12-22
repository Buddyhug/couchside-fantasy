package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.profile.ViewerProfiles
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

/** One profile's Continue watching. The first profile keeps the file the app used before profiles. */
class WatchProgressStore(context: Context, profileId: String = ViewerProfiles.FIRST_ID) {
    private val prefs = context.getSharedPreferences(ViewerProfiles.scoped("couchside_watch_progress", profileId), Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun load(): List<WatchProgress> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<WatchProgress>>(raw).sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun applySave(existing: List<WatchProgress>, item: WatchProgress): List<WatchProgress> {
        val current = existing.filterNot { it.key == item.key }
        // Remove once watched past 93% (finished), or ignore < 15 seconds in.
        val finished = item.durationMs > 0L && item.positionMs >= (item.durationMs * 0.93).toLong()
        return if (finished || item.positionMs < 15_000L) {
            current
        } else {
            (listOf(item.copy(updatedAt = System.currentTimeMillis())) + current).take(MAX_ITEMS)
        }
    }

    fun write(items: List<WatchProgress>) {
        prefs.edit().putString(KEY_ITEMS, json.encodeToString(items)).apply()
    }

    fun save(item: WatchProgress): List<WatchProgress> {
        val updated = applySave(load(), item)
        write(updated)
        return updated
    }

    companion object {
        private const val KEY_ITEMS = "items"
        private const val MAX_ITEMS = 25
    }
}
