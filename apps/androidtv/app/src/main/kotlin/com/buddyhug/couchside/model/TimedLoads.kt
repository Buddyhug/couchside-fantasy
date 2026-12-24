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
 * again tries again. Past [most] results, the ones asked for longest ago go.
 * Use it from the main thread only.
 */
internal class TimedLoads<K : Any, V>(
    private val scope: CoroutineScope,
    private val maxAge: Duration,
    private val most: Int = Int.MAX_VALUE,
) {
    private class Entry<V>(val load: Deferred<V>, val startedAt: Instant)

    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>): Boolean = size > most
    }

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
    fun cached(key: K): V? = entries[key]?.value(Instant.now())

    /** Every value that has loaded and is still fresh, by key. */
    fun cachedByKey(): Map<K, V> {
        val now = Instant.now()
        val found = HashMap<K, V>()
        for ((key, entry) in entries) entry.value(now)?.let { found[key] = it }
        return found
    }

    /** The values under the keys [matching] picks. */
    fun allCached(matching: (K) -> Boolean): List<V> = cachedByKey().filterKeys(matching).values.toList()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Entry<V>.value(now: Instant): V? {
        if (!load.isCompleted || !now.isBefore(startedAt.plus(maxAge))) return null
        return try {
            load.getCompleted()
        } catch (e: Exception) {
            null
        }
    }

    fun forget(matching: (K) -> Boolean) {
        entries.keys.removeAll(matching)
    }
}
