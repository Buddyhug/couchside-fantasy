package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.Kept
import com.buddyhug.couchside.core.Shelf
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.xtream.XtreamFileKind
import com.buddyhug.couchside.core.xtream.XtreamFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** The file an answer is kept in ([XtreamFiles]): the category or title it's about, or null for all of a source. */
internal class XtreamPlace<T : Any>(val kind: XtreamFileKind<T>, val sourceId: String, val part: String?)

/**
 * Keeps what the model loads from Xtream sources in [files], off the main thread. An M3U source's
 * playlist isn't kept: every channel in it has its address, and that can carry the login.
 */
internal class XtreamShelves(private val files: XtreamFiles, private val scope: CoroutineScope, private val source: (String) -> SourceConfig?) {
    /** Writing and deleting go in the order they're asked for, so nothing is written back after it's deleted. */
    private val writing = Dispatchers.IO.limitedParallelism(1)

    /**
     * A shelf for results kept as the rows of a file: [place] says which one, [rows] takes them out
     * of a result, and [result] makes it from them again, or null when they're of no use. [standIn]
     * gives something to show for a result that isn't kept, while it's asked for all the same.
     */
    fun <K : Any, T : Any, V : Any> shelf(
        place: (K) -> XtreamPlace<T>,
        rows: (V) -> List<T>,
        result: suspend (K, List<T>) -> V?,
        standIn: suspend (K) -> V? = { null },
    ): Shelf<K, V> =
        object : Shelf<K, V> {
            override suspend fun read(key: K): Kept<V>? {
                val kept = read(place(key)) ?: return standIn(key)?.let { Kept(it, Instant.EPOCH) }
                return result(key, kept.value)?.let { Kept(it, kept.at) }
            }

            override suspend fun readNewer(key: K, after: Instant): Kept<V>? {
                val at = place(key)
                val stamp = withContext(Dispatchers.IO) { files.cameAt(at.kind, at.sourceId, at.part) }
                if (stamp == null || stamp <= after) return null
                return read(key)?.takeIf { it.at > after }
            }

            override suspend fun write(key: K, value: V) {
                val at = place(key)
                // Its source can have been removed while it loaded.
                val login = source(at.sourceId)?.xtream ?: return
                withContext(writing) { files.write(at.kind, at.sourceId, at.part, rows(value), login.password) }
            }

            override suspend fun renew(key: K) {
                val at = place(key)
                withContext(writing) { files.renew(at.kind, at.sourceId, at.part) }
            }
        }

    /** What's kept in one place. */
    suspend fun <T : Any> read(at: XtreamPlace<T>): Kept<List<T>>? = withContext(Dispatchers.IO) { files.read(at.kind, at.sourceId, at.part) }

    fun forget(sourceId: String) {
        scope.launch(writing) { files.forget(sourceId) }
    }

    /**
     * Deletes what's kept for sources that aren't [saved] any more, as after a backup was restored,
     * and what's too old. It waits until the app has opened.
     */
    fun tidy(saved: () -> List<SourceConfig>) {
        scope.launch(writing) {
            delay(TIDY_AFTER_MS)
            files.keepOnly(saved().map { it.id })
        }
    }

    fun clear() {
        scope.launch(writing) { files.clear() }
    }

    private companion object {
        const val TIDY_AFTER_MS = 20_000L
    }
}
