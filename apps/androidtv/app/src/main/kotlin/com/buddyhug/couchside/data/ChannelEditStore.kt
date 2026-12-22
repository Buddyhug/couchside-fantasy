package com.buddyhug.couchside.data

import android.content.Context
import android.util.AtomicFile
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.profile.ViewerProfiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Keeps each source's channel edits on the Shield, in a file of its own,
 * as the JSON the Apple TV keeps ([ChannelEdits.toStorageBytes]). They hold
 * no logins: names, numbers, and the source's channel keys. Files are
 * written off the main thread one at a time, and only a source's latest
 * edits are written.
 */
class ChannelEditStore(
    context: Context,
    private val scope: CoroutineScope,
    profileId: String = ViewerProfiles.FIRST_ID,
) {
    private val folder = File(context.noBackupFilesDir, ViewerProfiles.scoped("channel-edits", profileId))
    private val writer = Dispatchers.IO.limitedParallelism(1)

    /** Edits waiting to be written, by source id: their bytes, or null to delete them. */
    private val waiting = HashMap<String, ByteArray?>()

    /** What [load] found. */
    class Loaded(val edits: Map<String, ChannelEdits>, val unreadable: Int)

    /**
     * Every source's kept edits, by source id. A file that can't be read is
     * counted in [Loaded.unreadable] and left alone, until the source's next
     * edit replaces it.
     */
    fun load(): Loaded {
        val files = folder.listFiles { file -> file.name.endsWith(SUFFIX) } ?: return Loaded(emptyMap(), 0)
        val edits = HashMap<String, ChannelEdits>()
        var unreadable = 0
        for (file in files) {
            try {
                edits[file.name.removeSuffix(SUFFIX)] = ChannelEdits.fromStorageBytes(AtomicFile(file).readFully())
            } catch (e: IOException) {
                unreadable += 1
            } catch (e: IllegalArgumentException) {
                unreadable += 1
            }
        }
        return Loaded(edits, unreadable)
    }

    /**
     * Writes a source's edits soon, or deletes them when [bytes] is null.
     * [done] hears on the main thread whether they were written, unless
     * newer ones for the same source were written in their place.
     */
    fun save(sourceId: String, bytes: ByteArray?, done: (Boolean) -> Unit = {}) {
        synchronized(waiting) { waiting[sourceId] = bytes }
        scope.launch {
            val written = withContext(writer) {
                val next = synchronized(waiting) {
                    if (!waiting.containsKey(sourceId)) return@withContext null
                    waiting.remove(sourceId)
                }
                write(sourceId, next)
            }
            written?.let(done)
        }
    }

    /** Writes the file, or deletes it. False when that failed. */
    private fun write(sourceId: String, bytes: ByteArray?): Boolean {
        val file = AtomicFile(File(folder, fileName(sourceId)))
        if (bytes == null) {
            file.delete()
            return true
        }
        if (!folder.isDirectory && !folder.mkdirs()) return false
        val out = try {
            file.startWrite()
        } catch (e: IOException) {
            return false
        }
        return try {
            out.write(bytes)
            file.finishWrite(out)
            true
        } catch (e: IOException) {
            file.failWrite(out)
            false
        }
    }

    private companion object {
        const val SUFFIX = ".json"

        /** Source ids are UUIDs. Anything else is kept to letters, digits and dashes. */
        fun fileName(sourceId: String) = sourceId.replace(Regex("[^A-Za-z0-9-]"), "_") + SUFFIX
    }
}
