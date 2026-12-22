package com.buddyhug.couchside.data

import android.content.Context
import android.util.AtomicFile
import com.buddyhug.couchside.core.channels.RecentChannels
import com.buddyhug.couchside.core.profile.ViewerProfiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/**
 * Keeps the channels played lately on the Shield, in one small file in the
 * app's no-backup folder ([RecentChannels.toStorageBytes]). They hold no
 * login: source ids, channel keys and folder ids. The file is written off
 * the main thread, and only the latest list is written.
 */
class RecentChannelStore(
    context: Context,
    private val scope: CoroutineScope,
    profileId: String = ViewerProfiles.FIRST_ID,
) {
    private val file = AtomicFile(File(context.noBackupFilesDir, ViewerProfiles.scoped("recent-channels", profileId) + ".json"))
    private val writer = Dispatchers.IO.limitedParallelism(1)

    /** The list waiting to be written, if one is. */
    private var waiting: RecentChannels? = null

    /** The kept list. One that's missing or can't be read starts the list again, empty. */
    fun load(): RecentChannels = try {
        RecentChannels.fromStorageBytes(file.readFully())
    } catch (e: IOException) {
        RecentChannels()
    } catch (e: IllegalArgumentException) {
        RecentChannels()
    }

    /** Writes [recent] soon, in place of what's kept. When it can't be written, the list starts again next time. */
    fun save(recent: RecentChannels) {
        synchronized(this) { waiting = recent }
        scope.launch(writer) {
            val next = synchronized(this@RecentChannelStore) { waiting.also { waiting = null } } ?: return@launch
            write(next.toStorageBytes())
        }
    }

    private fun write(bytes: ByteArray) {
        val out = try {
            file.startWrite()
        } catch (e: IOException) {
            return
        }
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
        }
    }
}
