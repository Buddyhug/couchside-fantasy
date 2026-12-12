package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelKey
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.m3u.M3UPlaylist
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamLiveStream
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChannelListTest {
    private fun channel(index: Int, address: String) = M3UChannel(id = index, name = "Channel $index", url = address)

    @Test
    fun `an Xtream source's list - its categories as folders, and its streams keyed by stream id`() {
        val categories = Json.decodeFromString(LossyListSerializer(XtreamCategory::fromJson), Fixture.text("xtream/live-categories.json"))
        val streams = Json.decodeFromString(LossyListSerializer(XtreamLiveStream::fromJson), Fixture.text("xtream/live-streams.json"))
        val list = ChannelList.of(categories, streams)
        assertEquals(listOf("1", "2"), list.folders.map { it.id })
        assertEquals(listOf("Sports", "News"), list.folders.map { it.name })
        assertEquals(listOf("101", "102", "201"), list.channels.map { it.id })
        assertEquals(listOf("1", "1", "2"), list.channels.map { it.folderId })
        assertEquals(listOf("1", "2", null), list.channels.map { it.number })
        assertEquals(listOf("Example Sports 1", "Example Sports 2", "Example News"), list.channels.map { it.name })
        assertEquals(listOf("101", "102"), list.channels(inFolder = "1").map { it.id })
    }

    @Test
    fun `a Channels DVR playlist's list - its groups as folders, and its channels keyed by stream`() {
        val playlist = M3UPlaylist.parse(Fixture.data("m3u/channels-dvr.m3u"), "http://dvr.example.com:8089/devices/ANY/channels.m3u?format=hls")
        val list = ChannelList.of(playlist)
        assertEquals(
            listOf(
                SourceFolder("Local", "Local"),
                SourceFolder("TV Everywhere, Sports", "TV Everywhere, Sports"),
                SourceFolder("", "Other channels"),
            ),
            list.folders,
        )
        // Pinned, and the same as the Apple TV app's, because edits saved by these keys have to keep matching.
        assertEquals(listOf("u7f256846f281fd41", "u13dde892bba5e49b", "ua81c484e56abc61f", "uca54597e8a58a5e8"), list.channels.map { it.id })
        assertEquals(listOf("Local", "Local", "TV Everywhere, Sports", ""), list.channels.map { it.folderId })
        assertEquals(listOf("2.1", "4.1", "6070", "9.1"), list.channels.map { it.number })
        assertEquals("Big Game Network HD", list.channel("ua81c484e56abc61f")?.name)
    }

    @Test
    fun `keys hash with 64-bit FNV-1a, which gives its published values`() {
        assertEquals("cbf29ce484222325", ChannelKey.hex(ChannelKey.fnv1a("")))
        assertEquals("af63dc4c8601ec8c", ChannelKey.hex(ChannelKey.fnv1a("a")))
        assertEquals("85944171f73967e8", ChannelKey.hex(ChannelKey.fnv1a("foobar")))
    }

    @Test
    fun `a playlist channel's key stays put when channels are added before it, and when the server's address changes`() {
        val before = ChannelKey.m3u(
            listOf(
                channel(0, "http://dvr.example.com:8089/devices/ANY/channels/2.1/stream.mpg"),
                channel(1, "http://dvr.example.com:8089/devices/ANY/channels/4.1/stream.mpg"),
            ),
        )
        val after = ChannelKey.m3u(
            listOf(
                channel(0, "http://tv.example.com:9000/devices/ANY/channels/9.1/stream.mpg"),
                channel(1, "http://tv.example.com:9000/devices/ANY/channels/2.1/stream.mpg"),
                channel(2, "http://tv.example.com:9000/devices/ANY/channels/4.1/stream.mpg"),
            ),
        )
        assertEquals(before, after.drop(1))
        assertEquals(3, after.toSet().size)
    }

    @Test
    fun `a key doesn't hold the stream's address, which can carry a login`() {
        val key = ChannelKey.m3u(listOf(channel(0, "http://iptv.example.com/live/alice/not-a-real-password/101.ts"))).first()
        assertEquals(17, key.length)
        assertTrue(key.startsWith("u"))
        assertFalse("alice" in key)
        assertFalse("not-a-real-password" in key)
    }

    @Test
    fun `channels on the same path are told apart by their query, then by their order`() {
        val keys = ChannelKey.m3u(
            listOf(
                channel(0, "http://iptv.example.com/play?stream=1"),
                channel(1, "http://iptv.example.com/play?stream=2"),
                channel(2, "http://iptv.example.com/same.ts"),
                channel(3, "http://iptv.example.com/same.ts"),
            ),
        )
        assertEquals(4, keys.toSet().size)
        assertEquals(keys[2] + "#2", keys[3])
        assertFalse("#" in keys[2])
    }

    @Test
    fun `a token in the query that changes from load to load doesn't change a key`() {
        val monday = ChannelKey.m3u(listOf(channel(0, "http://iptv.example.com/live/101.m3u8?token=abc")))
        val tuesday = ChannelKey.m3u(listOf(channel(0, "http://iptv.example.com/live/101.m3u8?token=xyz")))
        assertEquals(monday, tuesday)
    }

    @Test
    fun `where an id repeats, the first with it is kept`() {
        val list = ChannelList(
            folders = listOf(SourceFolder("a", "A"), SourceFolder("a", "Again")),
            channels = listOf(
                SourceChannel(id = "x", name = "First", folderId = "a"),
                SourceChannel(id = "x", name = "Second", folderId = "a"),
            ),
        )
        assertEquals(listOf("A"), list.folders.map { it.name })
        assertEquals(listOf("First"), list.channels.map { it.name })
        assertEquals(1, list.channels(inFolder = "a").size)
    }
}
