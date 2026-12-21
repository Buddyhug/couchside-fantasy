package com.buddyhug.couchside.core

/**
 * How much live video the player keeps ahead, picked in Settings. Ported
 * from SundayRoom's buffer profiles, with sizes kept inside the Shield's
 * 192 MB app memory. Balanced is what Couchside always used.
 */
enum class BufferProfile(
    /** How it's saved. */
    val key: String,
    val label: String,
    /** What it does, for Settings. */
    val summary: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    /** The most bytes kept ahead, whatever the times say. */
    val targetBufferBytes: Int,
) {
    BALANCED("balanced", "Balanced", "15–30 s ahead; starts in about 3 s", 15_000, 30_000, 3_000, 6_000, 32 * 1024 * 1024),
    STEADY("steady", "Steady", "30–50 s ahead for shaky providers; slower to start", 30_000, 50_000, 5_000, 10_000, 48 * 1024 * 1024),
    LOW_LATENCY("low_latency", "Low latency", "8–15 s ahead; closest to live, more likely to stall", 8_000, 15_000, 1_500, 3_000, 16 * 1024 * 1024),
    ;

    /** The next one, for a Settings row that steps through them. */
    fun next(): BufferProfile = entries[(ordinal + 1) % entries.size]

    companion object {
        /** The profile saved as [key], or Balanced. */
        fun fromKey(key: String?): BufferProfile = entries.firstOrNull { it.key == key } ?: BALANCED
    }
}
