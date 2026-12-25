package com.buddyhug.couchside.karaoke

import android.content.Context
import android.net.Uri
import com.buddyhug.couchside.core.karaoke.KaraokeHandover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What Couchside, on the same TV, hands over: its bridge, and the people and settings it had. */
class CouchsideLink(private val context: Context) {
    sealed interface Answer {
        class Has(val handover: KaraokeHandover) : Answer

        /** No Couchside on this TV, or one from before karaoke had its own app. */
        data object NoCouchside : Answer

        /** Couchside is there but didn't answer, such as one signed on another PC, which won't talk to this one. */
        data object Refused : Answer
    }

    suspend fun ask(): Answer = withContext(Dispatchers.IO) {
        val authority = KaraokeHandover.AUTHORITY
        // Null too when Couchside is older than this.
        @Suppress("DEPRECATION")
        context.packageManager.resolveContentProvider(authority, 0) ?: return@withContext Answer.NoCouchside
        val json = try {
            context.contentResolver.call(Uri.parse("content://$authority"), KaraokeHandover.METHOD, null, null)?.getString(KaraokeHandover.RESULT)
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        json?.let(KaraokeHandover::fromJson)?.let(Answer::Has) ?: Answer.Refused
    }
}
