package com.buddyhug.couchside.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import kotlin.coroutines.CoroutineContext

/** Something loaded before, and when it came from its source. */
class Kept<V>(val value: V, val at: Instant)

/** Where [TimedLoads] keeps results between runs of the app. None of these throw: a shelf that fails has nothing. */
interface Shelf<K : Any, V : Any> {
    suspend fun read(key: K): Kept<V>?

    /** File-backed shelves can check the modification time before decoding a large catalog. */
    suspend fun readNewer(key: K, after: Instant): Kept<V>? = read(key)?.takeIf { it.at > after }

    /** Keeps [value], which just came. */
    suspend fun write(key: K, value: V)

    /** What's kept came again, unchanged: it counts as new. */
    suspend fun renew(key: K)
}

/**
 * Lets [TimedLoads]' reloads through [atOnce] at a time, and none in the first [quiet] while, when
 * the app has enough to do with opening, nor while it's [held].
 */
class ReloadGate(private val scope: CoroutineScope, quiet: Duration, atOnce: Int) {
    private val opens = scope.launch { delay(quiet.toMillis()) }
    private val turns = Semaphore(atOnce)
    private val holds = MutableStateFlow(0)

    /** Whether reloads wait, as for a song: what's here is shown, and nothing big is read behind it. */
    val held: Boolean get() = holds.value > 0

    /** Has reloads wait from now on, until [release] was called as often. One that's on its way goes on. */
    fun hold() = holds.update { it + 1 }

    fun release() = holds.update { maxOf(0, it - 1) }

    /** Defer stale refreshes during startup. Cancelling this lease never releases a different hold. */
    fun holdForTune(): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        hold()
        try {
            delay(6_000)
        } finally {
            release()
        }
    }

    suspend fun <V> pass(reload: suspend () -> V): V {
        opens.join()
        return turns.withPermit {
            holds.first { it == 0 }
            reload()
        }
    }
}

/**
 * Results kept by key. One that came longer than [fresh] ago is still handed out at once, and
 * loaded again behind it, so a screen opens on what it had last instead of waiting. [onReplaced] is
 * told when that brings something different.
 *
 * Whoever asks while a first load runs waits for it instead of starting another, and a caller that
 * gives up doesn't stop it. A first load that fails isn't kept, so asking again tries again. When a
 * later one fails, what was there stays, and the next to ask after [RETRY] tries again. Past
 * [most] results, the ones asked for longest ago go, though [shelf] still has them.
 *
 * Use it from the one thread [scope] runs on, the app's main thread. The scope is a supervisor's,
 * so a load that fails doesn't end it.
 */
class TimedLoads<K : Any, V : Any>(
    private val scope: CoroutineScope,
    private val fresh: Duration,
    private val most: Int = Int.MAX_VALUE,
    private val shelf: Shelf<K, V>? = null,
    private val gate: ReloadGate? = null,
    /** Whether a result that came again is what it was. It can be long, so it's looked over on [comparing]. */
    private val same: (V, V) -> Boolean = { a, b -> a == b },
    private val comparing: CoroutineContext = Dispatchers.Default,
    private val now: () -> Instant = Instant::now,
    /** Told when a reload starts and ends, under [label]. */
    private val status: UpdateStatus? = null,
    private val label: String = "",
    private val onReplaced: () -> Unit = {},
) {
    private class Entry<V> {
        lateinit var first: Deferred<V>
        var value: V? = null

        /** When [value] came from its source, or came again unchanged. */
        var at: Instant = Instant.EPOCH
        var reload: Job? = null
        var failedAt: Instant? = null

        fun replace(next: V) {
            // A completed Deferred still owns its original result. Drop that reference too.
            first = CompletableDeferred(next)
            value = next
        }
    }

    private val entries = object : LinkedHashMap<K, Entry<V>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>): Boolean = size > most
    }

    suspend fun get(key: K, load: suspend () -> V): V {
        // A load that failed is never handed out again, even if no one was waiting when it failed.
        val entry = entries[key]?.takeIf { !it.first.isCancelled } ?: start(key, load)
        val value = try {
            entry.first.await()
        } catch (e: Exception) {
            if (entry.first.isCompleted && entries[key] === entry) entries.remove(key)
            throw e
        }
        reloadIfOld(key, entry, load)
        return entry.value ?: value
    }

    /** What's here for a key, however old. */
    fun cached(key: K): V? = entries[key]?.value

    /** What's here or on [shelf] for a key, however old. Its source isn't asked for anything. */
    suspend fun kept(key: K): V? = cached(key) ?: shelf?.read(key)?.value

    /** Starts with what was read from [shelf] ahead of time, for the first to ask. What's here already stays. */
    fun put(key: K, kept: Kept<V>) {
        if (key in entries) return
        entries[key] = Entry<V>().apply {
            replace(kept.value)
            at = kept.at
        }
    }

    /** When what's here for a key came from its source. */
    fun cameAt(key: K): Instant? = entries[key]?.takeIf { it.value != null }?.at

    /** Whether what's here for a key is new enough that asking for it wouldn't load it again. */
    fun isFresh(key: K): Boolean = entries[key]?.let { it.value != null && !isOld(it) } == true

    /** Everything here, by key. */
    fun cachedByKey(): Map<K, V> {
        val found = HashMap<K, V>()
        for ((key, entry) in entries) entry.value?.let { found[key] = it }
        return found
    }

    /** The values under the keys [matching] picks. */
    fun allCached(matching: (K) -> Boolean): List<V> = cachedByKey().filterKeys(matching).values.toList()

    /** What a reload that's on its way brings in place of what's here, once it has. Null when there's none, or nothing different. */
    suspend fun replacement(key: K): V? {
        val entry = entries[key] ?: return null
        val before = entry.value
        entry.reload?.join() ?: return null
        return entry.value?.takeIf { it !== before }
    }

    /**
     * Takes up what's on [shelf] in place of what's here, where it's newer: something else than this,
     * as the refresh while the app is closed, put it there.
     */
    suspend fun takeNewer() {
        if (shelf == null) return
        for ((key, entry) in entries.toList()) {
            if (entry.value == null) continue
            val kept = if (gate != null) {
                gate.pass {
                    if (entries[key] === entry) shelf.readNewer(key, entry.at) else null
                }
            } else shelf.readNewer(key, entry.at)
            if (kept == null) continue
            val before = entry.value ?: continue
            if (kept.at <= entry.at) continue
            val unchanged = withContext(comparing) { same(before, kept.value) }
            // Forgotten, or loaded again, meanwhile.
            if (entries[key] !== entry || kept.at <= entry.at) continue
            entry.at = kept.at
            entry.failedAt = null
            if (!unchanged) {
                entry.replace(kept.value)
                onReplaced()
            }
        }
    }

    /** Remove completed entries only. Preserve in-flight first loads and everything on disk. */
    fun trim(keep: Int, matching: (K) -> Boolean = { true }) {
        require(keep >= 0)
        val inactive = entries.filter { (key, entry) -> entry.first.isCompleted && matching(key) }
        for ((key, entry) in inactive.entries.toList().dropLast(keep)) {
            entry.reload?.cancel()
            entries.remove(key)
        }
    }

    fun forget(matching: (K) -> Boolean) {
        for ((key, entry) in entries) if (matching(key)) entry.reload?.cancel()
        entries.keys.removeAll(matching)
    }

    private fun start(key: K, load: suspend () -> V): Entry<V> {
        val entry = Entry<V>()
        entries[key] = entry
        entry.first = scope.async {
            val kept = shelf?.read(key)
            if (kept != null) {
                entry.at = kept.at
                kept.value.also { entry.value = it }
            } else {
                val askedAt = now()
                val value = load()
                entry.at = askedAt
                entry.value = value
                if (shelf != null && entries[key] === entry) scope.launch { shelf.write(key, value) }
                value
            }
        }
        return entry
    }

    private fun isOld(entry: Entry<V>): Boolean {
        val age = Duration.between(entry.at, now())
        // A TV's clock can be wrong until it has found the network: something from the future says so.
        return age >= fresh || age.isNegative
    }

    private fun reloadIfOld(key: K, entry: Entry<V>, load: suspend () -> V) {
        if (!isOld(entry) || entry.reload?.isActive == true || entries[key] !== entry) return
        if (entry.failedAt?.let { Duration.between(it, now()) < RETRY } == true) return
        entry.reload = scope.launch {
            var askedAt = now()
            var told = false
            val value = try {
                if (gate == null) {
                    status?.begin(label)
                    told = true
                    load()
                } else {
                    gate.pass {
                        askedAt = now()
                        status?.begin(label)
                        told = true
                        load()
                    }
                }
            } catch (e: CancellationException) {
                if (told) status?.end(label, ok = false)
                throw e
            } catch (e: Exception) {
                if (told) status?.end(label, ok = false)
                entry.failedAt = now()
                return@launch
            }
            status?.end(label, ok = true)
            val before = entry.value
            val unchanged = before != null && withContext(comparing) { same(before, value) }
            // Forgotten while it loaded, such as with its source.
            if (entries[key] !== entry) return@launch
            entry.at = askedAt
            entry.failedAt = null
            if (unchanged) {
                shelf?.renew(key)
            } else {
                entry.replace(value)
                onReplaced()
                shelf?.write(key, value)
            }
        }
    }

    private companion object {
        /** How long after a reload fails before another try. */
        val RETRY: Duration = Duration.ofMinutes(1)
    }
}
