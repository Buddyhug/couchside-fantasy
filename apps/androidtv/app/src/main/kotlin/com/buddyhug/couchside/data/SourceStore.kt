package com.buddyhug.couchside.data

import android.content.Context
import com.buddyhug.couchside.core.SourceConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Keeps the list of sources, logins included, in one file encrypted with
 * AES-GCM under a key that never leaves this device ([SealedFile]). Nothing
 * about a source is written anywhere else.
 */
class SourceStore(context: Context) {
    private val file = SealedFile(context, "sources.bin", "couchside.sources")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SourceConfig.serializer())

    /** The saved sources, or none when nothing has been saved. Throws when the file can't be read. */
    fun load(): List<SourceConfig> {
        val plain = file.read() ?: return emptyList()
        return json.decodeFromString(serializer, String(plain, Charsets.UTF_8))
    }

    fun save(sources: List<SourceConfig>) {
        file.write(json.encodeToString(serializer, sources).toByteArray(Charsets.UTF_8))
    }
}
