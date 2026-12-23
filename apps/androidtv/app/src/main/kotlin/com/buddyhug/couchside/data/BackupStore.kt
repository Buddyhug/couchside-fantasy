package com.buddyhug.couchside.data

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import com.buddyhug.couchside.core.backup.BackupData
import com.buddyhug.couchside.core.backup.BackupException
import com.buddyhug.couchside.core.backup.BackupSetting
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.backup.ProfileBackup
import com.buddyhug.couchside.core.channels.RecentChannels
import com.buddyhug.couchside.core.profile.ViewerProfiles
import java.io.File
import java.io.IOException

/**
 * Gathers what a backup holds from the files the stores keep, and puts a
 * backup's contents back in their place. The stores read their files when the
 * app starts, so restart it after [write].
 *
 * The bridge pairing is left out: its token is this TV's sign-in, so pair again.
 */
class BackupStore(private val context: Context) {
    private val editFolder = editFolder(ViewerProfiles.FIRST_ID)
    private val recentFile = recentFile(ViewerProfiles.FIRST_ID)

    private fun editFolder(profileId: String) = File(context.noBackupFilesDir, ViewerProfiles.scoped("channel-edits", profileId))
    private fun recentFile(profileId: String) = File(context.noBackupFilesDir, ViewerProfiles.scoped("recent-channels", profileId) + ".json")

    /** The profiles on this TV now, from the file ProfileLibrary keeps. */
    private fun profilesHere(): ViewerProfiles? = ViewerProfiles.fromJson(prefs(PROFILES_FILE).getString("book", null))

    private fun readEdits(folder: File): Map<String, String> = folder.listFiles { file -> file.name.endsWith(".json") }.orEmpty().associate {
        it.name.removeSuffix(".json") to String(AtomicFile(it).readFully(), Charsets.UTF_8)
    }

    private fun readText(file: File): String? = if (file.exists()) String(AtomicFile(file).readFully(), Charsets.UTF_8) else null

    private fun readPrefs(name: String): Map<String, BackupSetting> =
        prefs(name).all.mapNotNull { (key, value) -> setting(value)?.let { key to it } }.toMap()

    fun read(): BackupData = BackupData(
        sources = SourceStore(context).load(),
        channelEdits = readEdits(editFolder),
        recent = readText(recentFile),
        settings = SETTINGS_FILES.associateWith(::readPrefs),
        profiles = profilesHere()?.profiles.orEmpty().filter { it.id != ViewerProfiles.FIRST_ID }.associate { profile ->
            profile.id to ProfileBackup(
                channelEdits = readEdits(editFolder(profile.id)),
                recent = readText(recentFile(profile.id)),
                settings = PROFILE_FILES.associateWith { readPrefs(ViewerProfiles.scoped(it, profile.id)) },
            )
        },
    )

    /** Replaces what the TV keeps with [data], after checking all of it can be read. */
    fun write(data: BackupData) {
        // Source ids name the edit files, so nothing that could name a file elsewhere.
        val allEdits = listOf(data.channelEdits) + data.profiles.values.map { it.channelEdits }
        if (allEdits.any { edits -> edits.keys.any { !SOURCE_ID.matches(it) } }) throw BackupException("This backup can't be read.")
        // Profile ids name files too.
        if (data.profiles.keys.any { !PROFILE_ID.matches(it) || it == ViewerProfiles.FIRST_ID }) throw BackupException("This backup can't be read.")
        try {
            allEdits.forEach { edits -> edits.values.forEach { ChannelEdits.fromStorageBytes(it.toByteArray(Charsets.UTF_8)) } }
            (listOf(data.recent) + data.profiles.values.map { it.recent }).filterNotNull()
                .forEach { RecentChannels.fromStorageBytes(it.toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            throw BackupException("This backup can't be read.")
        } catch (e: IllegalArgumentException) {
            throw BackupException("This backup can't be read.")
        }

        SourceStore(context).save(data.sources)

        // The extra profiles on this TV now go: the backup's list of profiles replaces theirs.
        for (profile in profilesHere()?.profiles.orEmpty()) {
            if (profile.id == ViewerProfiles.FIRST_ID) continue
            editFolder(profile.id).deleteRecursively()
            recentFile(profile.id).delete()
            for (name in PROFILE_FILES) prefs(ViewerProfiles.scoped(name, profile.id)).edit().clear().commit()
        }

        writeProfile(ViewerProfiles.FIRST_ID, data.channelEdits, data.recent)
        for (name in SETTINGS_FILES) writePrefs(name, data.settings[name].orEmpty())
        // A backup from before profiles has no profile list: the TV then starts with one, as after an update.
        if (PROFILES_FILE !in data.settings) prefs(PROFILES_FILE).edit().clear().commit()

        for ((id, profile) in data.profiles) {
            writeProfile(id, profile.channelEdits, profile.recent)
            for (name in PROFILE_FILES) writePrefs(ViewerProfiles.scoped(name, id), profile.settings[name].orEmpty())
        }
    }

    private fun writeProfile(profileId: String, edits: Map<String, String>, recent: String?) {
        val folder = editFolder(profileId)
        folder.listFiles().orEmpty().forEach { it.delete() }
        folder.mkdirs()
        edits.forEach { (id, text) -> writeText(File(folder, "$id.json"), text) }
        val recentFile = recentFile(profileId)
        if (recent == null) recentFile.delete() else writeText(recentFile, recent)
    }

    private fun writePrefs(name: String, settings: Map<String, BackupSetting>) {
        val editor = prefs(name).edit().clear()
        settings.forEach { (key, setting) -> put(editor, key, setting) }
        if (!editor.commit()) throw BackupException("The TV couldn't save the settings.")
    }

    private fun writeText(target: File, text: String) {
        val file = AtomicFile(target)
        val out = file.startWrite()
        try {
            out.write(text.toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    private fun prefs(name: String): SharedPreferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun setting(value: Any?): BackupSetting? = when (value) {
        is String -> BackupSetting("string", listOf(value))
        is Boolean -> BackupSetting("boolean", listOf(value.toString()))
        is Int -> BackupSetting("int", listOf(value.toString()))
        is Long -> BackupSetting("long", listOf(value.toString()))
        is Float -> BackupSetting("float", listOf(value.toString()))
        is Set<*> -> BackupSetting("set", value.filterIsInstance<String>())
        else -> null
    }

    /** A setting of a type this version doesn't know, or a broken one, is left out. */
    private fun put(editor: SharedPreferences.Editor, key: String, setting: BackupSetting) {
        if (setting.type == "set") {
            editor.putStringSet(key, setting.values.toSet())
            return
        }
        val value = setting.values.firstOrNull() ?: return
        when (setting.type) {
            "string" -> editor.putString(key, value)
            "boolean" -> editor.putBoolean(key, value.toBoolean())
            "int" -> value.toIntOrNull()?.let { editor.putInt(key, it) }
            "long" -> value.toLongOrNull()?.let { editor.putLong(key, it) }
            "float" -> value.toFloatOrNull()?.let { editor.putFloat(key, it) }
        }
    }

    private companion object {
        /** Where ProfileLibrary keeps the list of profiles. */
        const val PROFILES_FILE = "couchside_profiles"

        /** Each profile's own preference files, by the first profile's names (see ViewerProfiles.scoped). */
        val PROFILE_FILES = listOf("couchside_watchlist", "couchside_watch_progress")
        val SETTINGS_FILES = listOf("couchside_app_prefs") + PROFILE_FILES + PROFILES_FILE
        val SOURCE_ID = Regex("[A-Za-z0-9-]{1,80}")
        val PROFILE_ID = Regex("[A-Za-z0-9]{1,20}")
    }
}
