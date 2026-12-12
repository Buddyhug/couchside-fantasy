package com.buddyhug.couchside.model

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import java.time.Duration
import java.time.Instant

/**
 * Results kept by key for [maxAge] after their load starts. Whoever asks
 * while one loads waits for that load instead of starting another, and a
 * caller that gives up doesn't stop it. A failed load isn't kept, so asking
 * again tries again. Use it from the main thread only.
 */
internal class TimedLoads<K : Any, V>(private val scope: CoroutineScope, private val maxAge: Duration) {
    private class Entry<V>(val load: Deferred<V>, val startedAt: Instant)

    private val entries = HashMap<K, Entry<V>>()

    suspend fun get(key: K, load: suspend () -> V): V {
        val now = Instant.now()
        // A load that failed is never handed out again, even if no one was waiting when it failed.
        val entry = entries[key]?.takeIf { now < it.startedAt.plus(maxAge) && !it.load.isCancelled }
            ?: Entry(scope.async { load() }, now).also { entries[key] = it }
        try {
            return entry.load.await()
        } catch (e: Exception) {
            if (entry.load.isCompleted && entries[key] === entry) entries.remove(key)
            throw e
        }
    }

    /** The value for a key, when it has loaded and is still fresh. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun cached(key: K): V? {
        val entry = entries[key] ?: return null
        if (!entry.load.isCompleted || !Instant.now().isBefore(entry.startedAt.plus(maxAge))) return null
        return try {
            entry.load.getCompleted()
        } catch (e: Exception) {
            null
        }
    }

    fun forget(matching: (K) -> Boolean) {
        entries.keys.removeAll(matching)
    }
}
