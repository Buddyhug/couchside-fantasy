package com.buddyhug.couchside.core.guide

import com.buddyhug.couchside.core.plus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * One value that many callers share, such as a source's whole guide. It's
 * loaded once and kept for [maxAge], then loaded again by the first caller
 * to ask after that. Callers who ask while it loads wait for that load
 * instead of starting their own. When a load fails, the last good value
 * stays, and loading is tried again after [retryAfter].
 *
 * @param scope Where loads run. A caller's cancellation doesn't stop a load
 *   others may be waiting on.
 * @param now The clock. Tests pass their own.
 */
class SharedValue<V : Any>(
    private val maxAge: Duration,
    private val retryAfter: Duration = 60.seconds,
    private val scope: CoroutineScope,
    private val now: () -> Instant = Instant::now,
    private val load: suspend () -> V,
) {
    private val lock = Mutex()
    private var kept: V? = null
    private var loadAgainAt: Instant? = null
    private var loading: Deferred<V?>? = null

    /** The value, loaded first if it's missing or old. Null only while it has never loaded. */
    suspend fun value(): V? {
        val pending = lock.withLock {
            val again = loadAgainAt
            if (again != null && now() < again) return kept
            loading ?: scope.async {
                try {
                    load()
                } catch (e: Exception) {
                    // Only the scope's own end stops a load; anything else,
                    // a timeout included, is a failed load.
                    ensureActive()
                    null
                }
            }.also { loading = it }
        }
        val loaded = pending.await()
        return lock.withLock {
            // The first caller back from this load records it.
            if (loading === pending) {
                loading = null
                if (loaded != null) {
                    kept = loaded
                    loadAgainAt = now() + maxAge
                } else {
                    loadAgainAt = now() + retryAfter
                }
            }
            kept
        }
    }
}
