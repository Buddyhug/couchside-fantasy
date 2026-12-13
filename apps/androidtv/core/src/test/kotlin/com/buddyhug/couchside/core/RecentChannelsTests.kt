package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.RecentChannel
import com.buddyhug.couchside.core.channels.RecentChannels
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertThrows

class RecentChannelsTest {
    private fun recent(source: String, channel: String, folder: String = "news") = RecentChannel(source, channel, folder)

    private fun ids(recent: RecentChannels) = recent.entries.map { "${it.sourceId}/${it.channelId}" }

    @Test
    fun theLatestComesFirstAndEachChannelOnce() {
        val played = RecentChannels()
            .played(recent("a", "1"))
            .played(recent("a", "2"))
            .played(recent("b", "1"))
            .played(recent("a", "1", folder = "moved"))
        assertEquals(listOf("a/1", "b/1", "a/2"), ids(played))
        // The folder it was played from last is the one kept.
        assertEquals("moved", played.entries.first().folderId)
    }

    @Test
    fun keepsTheLatestTen() {
        var played = RecentChannels()
        for (n in 1..12) played = played.played(recent("a", "$n"))
        assertEquals(RecentChannels.MAX, played.entries.size)
        assertEquals("12", played.entries.first().channelId)
        assertEquals("3", played.entries.last().channelId)
    }

    @Test
    fun forgetsAChannelOrASource() {
        val played = RecentChannels(listOf(recent("a", "1"), recent("b", "1"), recent("a", "2")))
        assertEquals(listOf("b/1", "a/2"), ids(played.without("a", "1")))
        // Only that source's channel 1.
        assertEquals(listOf("a/1", "a/2"), ids(played.without("b", "1")))
        assertEquals(listOf("b/1"), ids(played.withoutSource("a")))
        assertEquals(listOf("a/1", "a/2"), ids(played.onlySources(setOf("a", "gone"))))
    }

    @Test
    fun keepsAndReadsThemBack() {
        val played = RecentChannels(listOf(recent("a", "x:1", "f 1"), recent("b", "m:3f2a", "")))
        val bytes = played.toStorageBytes()
        assertEquals(
            """{"channels":[{"source":"a","channel":"x:1","folder":"f 1"},{"source":"b","channel":"m:3f2a","folder":""}]}""",
            bytes.decodeToString(),
        )
        assertEquals(played, RecentChannels.fromStorageBytes(bytes))
    }

    @Test
    fun readsWhatItCanOfABadFile() {
        val kept = """
            {"channels":[
              {"source":"a","channel":"1","folder":"news"},
              {"source":"a","channel":"2"},
              {"source":"a","channel":3,"folder":"news"},
              "nonsense",
              {"source":"a","channel":"1","folder":"sports"},
              {"source":"b","channel":"1","folder":"news","later":true}
            ],"version":2}
        """.trimIndent()
        assertEquals(listOf("a/1", "b/1"), ids(RecentChannels.fromStorageBytes(kept.encodeToByteArray())))
        assertEquals(RecentChannels(), RecentChannels.fromStorageBytes("{}".encodeToByteArray()))
        val many = (1..15).joinToString(",", """{"channels":[""", "]}") { """{"source":"a","channel":"$it","folder":""}""" }
        assertEquals(RecentChannels.MAX, RecentChannels.fromStorageBytes(many.encodeToByteArray()).entries.size)
        assertThrows(IllegalArgumentException::class.java) { RecentChannels.fromStorageBytes("[]".encodeToByteArray()) }
        assertThrows(IllegalArgumentException::class.java) { RecentChannels.fromStorageBytes("not json".encodeToByteArray()) }
    }

    @Test
    fun liveTvShowsAChannelThatIsntHidden() {
        val list = ChannelList(
            listOf(SourceFolder("news", "News"), SourceFolder("sports", "Sports")),
            listOf(
                SourceChannel("1", "News One", folderId = "news"),
                SourceChannel("2", "Sports One", folderId = "sports"),
                SourceChannel("3", "Sports Two", folderId = "sports"),
                SourceChannel("4", "Nowhere", folderId = "unlisted"),
                SourceChannel("5", "Sports Three", folderId = "sports"),
            ),
        )
        val edits = ChannelEdits(
            hiddenFolders = setOf("sports"),
            hiddenChannels = setOf("1"),
            favorites = listOf("3", "1"),
            channelFolders = mapOf("5" to "news"),
        )
        val edited = EditedChannelList(list, edits)
        // Hidden, even though it's a favorite.
        assertNull(edited.shownChannel("1"))
        // In a hidden folder.
        assertNull(edited.shownChannel("2"))
        // A favorite shows wherever it is.
        assertEquals("3", edited.shownChannel("3")?.id)
        // In a folder the source doesn't list.
        assertNull(edited.shownChannel("4"))
        // Moved out of the hidden folder.
        assertEquals("news", edited.shownChannel("5")?.folderId)
        assertNull(edited.shownChannel("missing"))
    }
}
