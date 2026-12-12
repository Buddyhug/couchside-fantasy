package com.buddyhug.couchside.core.guide

import com.buddyhug.couchside.core.plus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Remembers each channel's guide for a while, and lets only a few guide
 * requests run at once, so scrolling a long channel list doesn't flood the
 * server with them.
 *
 * @param maxConcurrentRequests The most guide requests that run at once. The
 *   rest wait their turn, first come first served.
 * @param minAge The shortest time before a guide is fetched again. A failed
 *   fetch is retried after this long.
 * @param maxAge The longest time a guide is kept before it's fetched again.
 * @param now The clock. Tests pass their own.
 */
class GuideCache<K : Any>(
    maxConcurrentRequests: Int = 4,
    private val minAge: Duration = 5.minutes,
    maxAge: Duration = 30.minutes,
    private val now: () -> Instant = Instant::now,
) {
    private val maxAge = maxOf(minAge, maxAge)
    private val slots = Semaphore(maxOf(1, maxConcurrentRequests))
    private val lock = Mutex()
    private val guides = HashMap<K, ChannelGuide>()

    /**
     * A channel's guide: the remembered one while it's fresh, otherwise what
     * [fetch] returns. When [fetch] fails, the guide keeps the programs it
     * had (none, the first time) and is tried again after [minAge]. Throws
     * only when the caller is cancelled; nothing is remembered then.
     */
    suspend fun guide(key: K, fetch: suspend () -> List<GuideProgram>): ChannelGuide {
        freshGuide(key)?.let { return it }
        return slots.withPermit {
            // Another caller may have fetched it while this one waited for a slot.
            freshGuide(key)?.let { return@withPermit it }
            val fetchedAt = now()
            val guide = try {
                ChannelGuide.fetched(fetch(), fetchedAt, minAge, maxAge)
            } catch (e: Exception) {
                // The caller's own cancellation ends here, remembering nothing.
                currentCoroutineContext().ensureActive()
                val kept = lock.withLock { guides[key]?.programs } ?: emptyList()
                ChannelGuide(kept, fetchedAt + minAge)
            }
            lock.withLock { guides[key] = guide }
            guide
        }
    }

    private suspend fun freshGuide(key: K): ChannelGuide? = lock.withLock {
        guides[key]?.takeIf { now() < it.refreshAt }
    }
}
