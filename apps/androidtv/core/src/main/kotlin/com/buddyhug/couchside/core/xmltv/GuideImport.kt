package com.buddyhug.couchside.core.xmltv

import com.buddyhug.couchside.core.ResponseTooLargeException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration
import java.time.Instant

/** Independent limits for bytes stored and bytes consumed by the streaming XML reader. */
object GuideImport {
    const val DOWNLOAD_BYTES = 128L * 1024 * 1024
    const val XML_BYTES = 256L * 1024 * 1024
    const val RESERVE_BYTES = 32L * 1024 * 1024

    suspend fun copy(
        input: InputStream,
        output: OutputStream,
        declaredBytes: Long,
        available: () -> Long,
        limit: Long = DOWNLOAD_BYTES,
    ) {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (declaredBytes > limit) throw ResponseTooLargeException(limit)
        var spare = available() - RESERVE_BYTES
        if (spare < 0 || declaredBytes > spare) throw IOException("Insufficient free space for a TV guide")
        val source = BudgetInput(input, limit) { context.ensureActive() }
        val buffer = ByteArray(64 * 1024)
        var sinceCheck = 0
        while (true) {
            val size = source.read(buffer)
            if (size == -1) return
            context.ensureActive()
            if (sinceCheck >= 4 * 1024 * 1024) {
                spare = minOf(spare, available() - RESERVE_BYTES)
                sinceCheck = 0
            }
            if (size > spare) throw IOException("Insufficient free space for a TV guide")
            output.write(buffer, 0, size)
            spare -= size
            sinceCheck += size
        }
    }

    /** Read one extra byte at the boundary to distinguish exact fit from truncation. */
    internal class BudgetInput(
        private val input: InputStream,
        private val limit: Long,
        private val checkActive: () -> Unit,
    ) : InputStream() {
        private var remaining = limit
        var reachedEnd = false
            private set

        fun checkLimit() {
            if (remaining < 0) throw ResponseTooLargeException(limit)
        }

        override fun read(): Int {
            checkActive()
            val byte = input.read()
            if (byte == -1) reachedEnd = true else remaining--
            checkLimit()
            return byte
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            checkActive()
            val count = input.read(buffer, offset, minOf(length.toLong(), remaining + 1).toInt())
            if (count == -1) reachedEnd = true else remaining -= count
            checkLimit()
            return count
        }

        override fun close() = input.close()
    }
}

/**
 * Per-source search cache. Use from a single dispatcher. The old file stays in place
 * until a complete replacement has been parsed. A forgotten slot cannot be revived
 * by a slow request. No account information or URLs are written to file names.
 */
class GuideFiles(private val now: () -> Instant = Instant::now) {
    private class Slot {
        val lock = Mutex()
        var file: File? = null
        var nextAttempt = Instant.MIN
    }
    private val slots = HashMap<String, Slot>()

    suspend fun <T : Any> read(
        id: String,
        fetch: suspend () -> File?,
        parse: suspend (File) -> T,
    ): T? {
        val slot = slots.getOrPut(id) { Slot() }
        return slot.lock.withLock {
            if (slots[id] !== slot) return@withLock null
            val previous = slot.file?.takeIf { it.isFile }
            if (previous != null && now() < slot.nextAttempt) {
                return@withLock parse(previous).takeIf { slots[id] === slot }
            }
            var candidate: File? = null
            try {
                val file = fetch() ?: return@withLock null
                candidate = file
                currentCoroutineContext().ensureActive()
                if (slots[id] !== slot) return@withLock null
                val result = parse(file)
                currentCoroutineContext().ensureActive()
                if (slots[id] !== slot) return@withLock null
                slot.file = file
                candidate = null
                slot.nextAttempt = now().plus(Duration.ofHours(2))
                previous?.delete()
                result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                if (slots[id] !== slot) return@withLock null
                if (previous == null) throw failure
                slot.nextAttempt = now().plus(Duration.ofMinutes(5))
                parse(previous).takeIf { slots[id] === slot }
            } finally {
                candidate?.delete()
            }
        }
    }

    fun forget(id: String) {
        slots.remove(id)?.file?.delete()
    }

    fun clear() {
        slots.values.forEach { it.file?.delete() }
        slots.clear()
    }
}
