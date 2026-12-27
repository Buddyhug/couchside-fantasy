package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelKey
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.GuideChoice
import com.buddyhug.couchside.core.channels.RecentChannel
import com.buddyhug.couchside.core.channels.RecentChannels
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.m3u.M3UChannel
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * P09 dry run. Keep this out of the APK until rollback, all profile restrictions and the
 * actual Android stores have been exercised. No device records are written by this test.
 *
 * The proposal assigns an unchanged legacy key to a proven match on the next load, so
 * every profile can keep its own edit and recent files. Never guess from title or position.
 */
@Serializable
private class AliasDraft(
    val version: Int,
    val sourceId: String,
    val rowCount: Int,
    val aliases: Map<String, String>,
) {
    fun preview(source: String, channels: List<M3UChannel>, restrictions: Set<String> = emptySet()): List<String>? {
        if (version != 1 || source != sourceId || rowCount < aliases.size) return null
        val next = capture(source, channels)
        // A changed or ambiguous cohort needs review. Never silently fall back to showing a blocked row.
        if (rowCount != channels.size || aliases.keys != next.aliases.keys) return null
        val legacy = ChannelKey.m3u(channels)
        val replacements = next.aliases.entries.associate { (identity, current) -> current to aliases.getValue(identity) }
        val keys = legacy.map { replacements[it] ?: it }
        if (keys.toSet().size != keys.size || !keys.containsAll(restrictions)) return null
        return keys
    }

    companion object {
        private val selectors = setOf("stream", "stream_id", "channel", "channel_id")
        private val authorization = setOf("token", "signature", "expires", "sig")
        private val value = Regex("[A-Za-z0-9_-]{1,80}")

        fun capture(source: String, channels: List<M3UChannel>): AliasDraft {
            val legacy = ChannelKey.m3u(channels)
            val urls = channels.map { it.url.toHttpUrlOrNull() }
            val groups = urls.indices.groupBy { urls[it]?.encodedPath }
            val aliases = mutableMapOf<String, String>()
            for ((path, rows) in groups) {
                if (path == null || rows.size < 2) continue
                val proposed = shared(rows, urls, legacy) ?: continue
                aliases.putAll(proposed)
            }
            return AliasDraft(1, source, channels.size, aliases)
        }

        private fun shared(rows: List<Int>, urls: List<HttpUrl?>, legacy: List<String>): Map<String, String>? {
            val proposed = mutableMapOf<String, String>()
            var expected: String? = null
            for (index in rows) {
                val url = urls[index] ?: return null
                if (url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
                val names = url.queryParameterNames
                if (names.size != url.querySize || names.any { it !in selectors && it !in authorization }) return null
                val field = names.singleOrNull { it in selectors } ?: return null
                if (expected != null && field != expected) return null
                expected = field
                val id = url.queryParameter(field)?.takeIf(value::matches) ?: return null
                val identity = listOf(url.scheme, url.host, url.port, url.encodedPath, field, id).joinToString("\u0000")
                val opaque = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString()
                if (proposed.put(opaque, legacy[index]) != null) return null
            }
            return proposed
        }
    }
}

class PlaylistAliasRehearsal {
    private fun station(id: Int, selector: String, token: String = "old", host: String = "demo.invalid") =
        M3UChannel(id, "Station $id", "https://$host/secret-path/play?$selector&token=$token", group = "tv")

    private val old = listOf(station(0, "stream=11"), station(1, "stream=12"))
    private val fresh = listOf(station(0, "stream=12", "new"), station(1, "stream=11", "new"))
    private val draft = AliasDraft.capture("account-a", old)

    @Test
    fun `rotating shared-path tokens with reordering preserves the correct edit and profile`() {
        val keys = ChannelKey.m3u(old)
        assertNotEquals(keys.reversed(), ChannelKey.m3u(fresh))
        val (a, b) = keys
        val edits = ChannelEdits(
            hiddenChannels = setOf(b), channelNames = mapOf(a to "Home"), channelNumbers = mapOf(a to "101"),
            channelOrders = mapOf("tv" to listOf(a, b)), favorites = listOf(a),
            guides = mapOf(a to GuideChoice.GuideChannel("station-a")),
        )
        val saved = edits.toStorageBytes()
        val migrated = requireNotNull(draft.preview("account-a", fresh, edits.hiddenChannels))
        assertEquals(keys.reversed(), migrated)
        val list = ChannelList(listOf(SourceFolder("tv", "TV")), fresh.zip(migrated) { row, key ->
            SourceChannel(key, row.name, folderId = "tv")
        })
        val first = EditedChannelList(list, ChannelEdits.fromStorageBytes(saved))
        assertEquals(keys, first.channels("tv").map { it.id })
        assertEquals("Home", first.shownChannel(a)?.name)
        assertEquals("101", first.shownChannel(a)?.number)
        assertNull(first.shownChannel(b))
        assertEquals("Station 0", EditedChannelList(list, ChannelEdits.NONE).shownChannel(b)?.name)
        val recent = RecentChannels(listOf(RecentChannel("account-a", a, "tv")))
        assertEquals(migrated.last(), RecentChannels.fromStorageBytes(recent.toStorageBytes()).entries.single().channelId)
        assertEquals(edits, ChannelEdits.fromStorageBytes(saved))
        assertNull(draft.preview("account-b", fresh))
    }

    @Test
    fun `untrusted shared paths and duplicate selectors receive no aliases`() {
        for ((left, right) in listOf(
            "token=a" to "token=b", "stream=11" to "stream=11", "stream=11&region=east" to "stream=12",
            "stream=11&stream=12" to "stream=13", "stream=11&channel=3" to "stream=12",
            "stream=" to "stream=12", "stream=11" to "channel=12", "id=1" to "id=2",
        )) {
            val rows = listOf(station(0, left), station(1, right, "different"))
            assertTrue(AliasDraft.capture("account-a", rows).aliases.isEmpty())
            assertNull(draft.preview("account-a", rows))
        }
        assertNull(draft.preview("account-a", fresh, setOf("orphaned-hidden-rule")))
        assertNull(draft.preview("account-a", fresh.take(1)))
        assertNull(draft.preview("account-a", listOf(station(0, "stream=11", host = "other.invalid"), fresh[0])))
    }

    @Test
    fun `a staged draft can be interrupted and retried without changing the edit file`(@TempDir root: Path) {
        val active = root.resolve("active")
        val staged = root.resolve("staged")
        val edit = root.resolve("profile")
        val keys = ChannelKey.m3u(old)
        val before = ChannelEdits(favorites = keys)
        Files.write(edit, before.toStorageBytes())
        val data = Json.encodeToString(draft)
        for (secret in listOf("secret-path", "demo.invalid", "stream=", "token=", "old")) {
            assertFalse(data.contains(secret))
        }
        Files.writeString(staged, data.take(data.length / 2))
        assertFalse(Files.exists(active))
        repeat(2) {
            Files.writeString(staged, data)
            Files.move(staged, active, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            val loaded = Json.decodeFromString<AliasDraft>(Files.readString(active))
            assertEquals(keys.reversed(), loaded.preview("account-a", fresh))
        }
        assertEquals(before, ChannelEdits.fromStorageBytes(Files.readAllBytes(edit)))
        val after = before.copy(favorites = listOf(keys.last()))
        Files.write(edit, after.toStorageBytes())
        Files.delete(active)
        assertEquals(after, ChannelEdits.fromStorageBytes(Files.readAllBytes(edit)))
        // A legacy reader needs the original snapshot to resolve these keys. Keep activation gated.
        assertFalse(ChannelKey.m3u(fresh).contains(keys.last()))
    }
}
