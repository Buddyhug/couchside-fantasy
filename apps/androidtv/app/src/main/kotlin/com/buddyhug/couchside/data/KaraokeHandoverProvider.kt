package com.buddyhug.couchside.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.buddyhug.couchside.core.karaoke.KaraokeHandover
import com.buddyhug.couchside.core.profile.ViewerProfiles

/**
 * Gives Couchside Karaoke the bridge and this TV's sign-in, and the profiles ([KaraokeHandover]). Only an app
 * signed with Couchside's own key gets an answer. It runs in a process of its own (the manifest), so a song
 * doesn't bring all of Couchside into memory, and that process reads the files as they are now.
 */
class KaraokeHandoverProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context ?: return null
        val caller = Binder.getCallingUid()
        if (context.packageManager.checkSignatures(caller, android.os.Process.myUid()) != PackageManager.SIGNATURE_MATCH) {
            throw SecurityException("Only Couchside's own apps can ask this")
        }
        if (method != KaraokeHandover.METHOD) return null
        val bridge = BridgeStore(context).load()
        // Couchside writes these in its own process: this reads them again when they've changed.
        @Suppress("DEPRECATION")
        val fresh = Context.MODE_MULTI_PROCESS
        val profiles = ViewerProfiles.fromJson(context.getSharedPreferences("couchside_profiles", fresh).getString("book", null))
        val prefs = context.getSharedPreferences("couchside_app_prefs", fresh)
        val handover = KaraokeHandover(
            address = bridge.address,
            fallbackAddress = bridge.fallbackAddress,
            deviceToken = bridge.deviceToken,
            profiles = profiles?.forKaraoke(),
            delayMs = prefs.getInt("karaoke_delay_ms", 0),
            micDelayMs = prefs.getInt("karaoke_mic_delay_ms", 0),
            wordShifts = prefs.all.filterKeys { it.startsWith(WORDS) }.mapNotNull { (key, ms) -> (ms as? Int)?.let { key.removePrefix(WORDS) to it } }.toMap(),
        )
        return Bundle().apply { putString(KaraokeHandover.RESULT, handover.toJson()) }
    }

    // It only answers call().
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, selectionArgs: Array<String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<String>?): Int = 0

    private companion object {
        const val WORDS = "karaoke_words_"
    }
}
