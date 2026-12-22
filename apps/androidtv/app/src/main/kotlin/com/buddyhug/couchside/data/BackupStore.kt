package com.buddyhug.couchside.data

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import com.buddyhug.couchside.core.backup.BackupData
import com.buddyhug.couchside.core.backup.BackupException
import com.buddyhug.couchside.core.backup.BackupSetting
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.RecentChannels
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
    private val editFolder = File(context.noBackupFilesDir, "channel-edits")
    private val recentFile = File(context.noBackupFilesDir, "recent-channels.json")

    fun read(): BackupData = BackupData(
        sources = SourceStore(context).load(),
        channelEdits = editFolder.listFiles { file -> file.name.endsWith(".json") }.orEmpty().associate {
            it.name.removeSuffix(".json") to String(AtomicFile(it).readFully(), Charsets.UTF_8)
        },
        recent = if (recentFile.exists()) String(AtomicFile(recentFile).readFully(), Charsets.UTF_8) else null,
        settings = SETTINGS_FILES.associateWith { name ->
            prefs(name).all.mapNotNull { (key, value) -> setting(value)?.let { key to it } }.toMap()
        },
    )

    /** Replaces what the TV keeps with [data], after checking all of it can be read. */
    fun write(data: BackupData) {
        // Source ids name the edit files, so nothing that could name a file elsewhere.
        if (data.channelEdits.keys.any { !SOURCE_ID.matches(it) }) throw BackupException("This backup can't be read.")
        try {
            data.channelEdits.values.forEach { ChannelEdits.fromStorageBytes(it.toByteArray(Charsets.UTF_8)) }
            data.recent?.let { RecentChannels.fromStorageBytes(it.toByteArray(Charsets.UTF_8)) }
        } catch (e: IOException) {
            throw BackupException("This backup can't be read.")
        } catch (e: IllegalArgumentException) {
            throw BackupException("This backup can't be read.")
        }

        SourceStore(context).save(data.sources)

        editFolder.listFiles().orEmpty().forEach { it.delete() }
        editFolder.mkdirs()
        data.channelEdits.forEach { (id, text) -> writeText(File(editFolder, "$id.json"), text) }

        if (data.recent == null) recentFile.delete() else writeText(recentFile, data.recent!!)

        for (name in SETTINGS_FILES) {
            val editor = prefs(name).edit().clear()
            data.settings[name].orEmpty().forEach { (key, setting) -> put(editor, key, setting) }
            if (!editor.commit()) throw BackupException("The TV couldn't save the settings.")
        }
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
        val SETTINGS_FILES = listOf("couchside_app_prefs", "couchside_watchlist", "couchside_watch_progress")
        val SOURCE_ID = Regex("[A-Za-z0-9-]{1,80}")
    }
}
