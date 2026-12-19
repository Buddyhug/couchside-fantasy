package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.m3u.M3UPlaylist
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.time.Duration.Companion.hours

class M3UAddressTest {
    @Test
    fun `adds http when there's no scheme, and leaves Channels DVR's playlist as it is`() {
        // The Apple TV app asks Channels DVR for HLS; the Shield plays its MPEG-TS.
        val address = M3UAddress.create(" dvr.example.com:8089/devices/ANY/channels.m3u ")
        assertEquals("http://dvr.example.com:8089/devices/ANY/channels.m3u", address.playlist)
        assertNull(address.guide)
        assertEquals("dvr.example.com", address.host)
    }

    @Test
    fun `keeps a format Channels DVR was already asked for`() {
        val address = M3UAddress.create("http://dvr.example.com:8089/devices/ANY/channels.m3u?format=ts")
        assertEquals("http://dvr.example.com:8089/devices/ANY/channels.m3u?format=ts", address.playlist)
    }

    @Test
    fun `leaves other playlists' addresses as they are`() {
        val text = "https://iptv.example.com/get.php?username=alice&password=not-a-real-password&type=m3u_plus"
        assertEquals(text, M3UAddress.create(text).playlist)
    }

    @Test
    fun `an empty guide means none, and a guide that isn't http(s) is turned down`() {
        assertNull(M3UAddress.create("a.example.com/list.m3u", "  ").guide)
        val address = M3UAddress.create("a.example.com/list.m3u", "epg.example.com/guide.xml")
        assertEquals("http://epg.example.com/guide.xml", address.guide)
        assertEquals("epg.example.com", address.guideHost)
        assertEquals(
            M3UException.InvalidGuideAddress,
            assertThrows<M3UException> { M3UAddress.create("a.example.com/list.m3u", "ftp://epg.example.com/guide.xml") },
        )
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   ", "rtmp://a.example.com/live", "http://"])
    fun `turns down a playlist address that isn't http(s)`(text: String) {
        assertEquals(M3UException.InvalidPlaylistAddress, assertThrows<M3UException> { M3UAddress.create(text) })
    }

    @Test
    fun `knows where Channels DVR keeps the guide for its playlist`() {
        val address = M3UAddress.create("http://dvr.example.com:8089/devices/ANY/channels.m3u")
        assertEquals("http://dvr.example.com:8089/devices/ANY/guide/xmltv", address.channelsDvrGuide)
        assertNull(M3UAddress.create("http://a.example.com/list.m3u").channelsDvrGuide)
    }

    @Test
    fun `shows only hosts in descriptions, never the addresses`() {
        val address = M3UAddress.create(
            "https://iptv.example.com/get.php?username=alice&password=not-a-real-password",
            "https://iptv.example.com/xmltv.php?username=alice&password=not-a-real-password",
        )
        for (text in listOf(address.toString(), "$address")) {
            assertTrue("iptv.example.com" in text, text)
            assertFalse("alice" in text, text)
            assertFalse("not-a-real-password" in text, text)
        }
    }

    @Test
    fun `saves and reads back as JSON`() {
        val address = M3UAddress.create("dvr.example.com:8089/devices/ANY/channels.m3u", "dvr.example.com:8089/devices/ANY/guide/xmltv")
        assertEquals(address, Json.decodeFromString<M3UAddress>(Json.encodeToString(address)))
        val noGuide = M3UAddress.create("dvr.example.com:8089/devices/ANY/channels.m3u")
        assertEquals(noGuide, Json.decodeFromString<M3UAddress>("""{"playlist":"http://dvr.example.com:8089/devices/ANY/channels.m3u"}"""))
    }
}

class M3UPlaylistTest {
    private val base = "http://dvr.example.com:8089/devices/ANY/channels.m3u"

    private fun playlist(text: String) = M3UPlaylist.parse(text.toByteArray(), base)

    private fun fixture() = M3UPlaylist.parse(Fixture.data("m3u/channels-dvr.m3u"), base)

    @Test
    fun `reads a Channels DVR playlist - names, streams, guide ids, logos, groups and numbers`() {
        val playlist = fixture()
        assertEquals(listOf("WAAA Hometown 2", "KBBB Sports 4", "Big Game Network HD", "Weather Now"), playlist.channels.map { it.name })
        assertEquals(listOf(0, 1, 2, 3), playlist.channels.map { it.id })
        assertEquals("http://dvr.example.com:8089/devices/ANY/guide/xmltv", playlist.guideUrl)

        val waaa = playlist.channels[0]
        assertEquals("http://dvr.example.com:8089/devices/ANY/channels/2.1/hls/master.m3u8", waaa.url)
        assertEquals("2.1", waaa.guideId)
        assertEquals("WAAA", waaa.guideName)
        assertEquals("http://dvr.example.com:8089/tmc/Images/waaa.png", waaa.logoUrl)
        assertEquals("Local", waaa.group)
        assertEquals("2.1", waaa.number)

        assertEquals("TV Everywhere, Sports", playlist.channels[2].group)
        assertNull(playlist.channels[2].guideName)
    }

    @Test
    fun `resolves relative streams and logos against the playlist's address`() {
        val weather = fixture().channels[3]
        assertEquals("http://dvr.example.com:8089/devices/ANY/channels/9.1/hls/master.m3u8", weather.url)
        assertEquals("http://dvr.example.com:8089/tmc/Images/weather.png", weather.logoUrl)
        assertNull(weather.guideId)
        assertNull(weather.group)
        assertEquals("9.1", weather.number)
    }

    @Test
    fun `leaves out streams that aren't http(s), and counts them`() {
        val playlist = fixture()
        assertFalse(playlist.channels.any { it.name == "Old Radio Feed" })
        assertEquals(1, playlist.skipped)
    }

    @Test
    fun `groups channels in the order groups first appear, with the ungrouped last`() {
        val groups = fixture().groups
        assertEquals(listOf("Local", "TV Everywhere, Sports", "Other channels"), groups.map { it.name })
        assertEquals(listOf("Local", "TV Everywhere, Sports", ""), groups.map { it.id })
        assertEquals(listOf("WAAA Hometown 2", "KBBB Sports 4"), groups[0].channels.map { it.name })
        assertEquals(listOf("Weather Now"), groups[2].channels.map { it.name })
    }

    @Test
    fun `a playlist with no groups has one - All channels`() {
        val groups = playlist("#EXTM3U\n#EXTINF:-1,One\nhttp://a.example.com/1.m3u8\n#EXTINF:-1,Two\nhttp://a.example.com/2.m3u8\n").groups
        assertEquals(listOf("All channels"), groups.map { it.name })
        assertEquals(2, groups[0].channels.size)
    }

    @Test
    fun `reads quoted values with commas, single quotes, bare values, and names with commas`() {
        val channel = playlist(
            """
            #EXTM3U
            #EXTINF:-1 tvg-id=abc.example tvg-name='Name, With Comma' group-title="News, Local" TVG-LOGO="http://a.example.com/logo.png",Hawks, Owls & More
            http://a.example.com/1.m3u8
            """.trimIndent(),
        ).channels[0]
        assertEquals("Hawks, Owls & More", channel.name)
        assertEquals("abc.example", channel.guideId)
        assertEquals("Name, With Comma", channel.guideName)
        assertEquals("News, Local", channel.group)
        assertEquals("http://a.example.com/logo.png", channel.logoUrl)
    }

    @Test
    fun `the first of a repeated attribute wins`() {
        val channel = playlist("#EXTM3U\n#EXTINF:-1 tvg-id=\"first\" tvg-id=\"second\",A\nhttp://a.example.com/1.m3u8").channels[0]
        assertEquals("first", channel.guideId)
    }

    @Test
    fun `takes the group from EXTGRP when there's no group-title, for that channel only`() {
        val channels = playlist(
            """
            #EXTM3U
            #EXTINF:-1,Movie One
            #EXTGRP:Movies
            #EXTVLCOPT:http-user-agent=Couchside
            http://a.example.com/1.m3u8
            #EXTINF:-1,Plain
            http://a.example.com/2.m3u8
            """.trimIndent(),
        ).channels
        assertEquals(listOf("Movies", null), channels.map { it.group })
    }

    @Test
    fun `names a channel by tvg-name, then by its place, when the entry has no name`() {
        val channels = playlist(
            """
            #EXTM3U
            #EXTINF:-1 tvg-name="From Tvg-Name",
            http://a.example.com/1.m3u8
            http://a.example.com/2.m3u8
            """.trimIndent(),
        ).channels
        assertEquals(listOf("From Tvg-Name", "Channel 2"), channels.map { it.name })
    }

    @Test
    fun `takes the first http guide address when the header lists several`() {
        val playlist = playlist("#EXTM3U x-tvg-url=\"ftp://old.example.com/a.xml,https://epg.example.com/b.xml\"\n#EXTINF:-1,A\nhttp://a.example.com/1.m3u8")
        assertEquals("https://epg.example.com/b.xml", playlist.guideUrl)
    }

    @Test
    fun `reads Windows line endings and a byte-order mark`() {
        val channels = playlist("﻿#EXTM3U\r\n#EXTINF:-1 group-title=\"Local\",One\r\nhttp://a.example.com/1.m3u8\r\n").channels
        assertEquals(listOf("One"), channels.map { it.name })
        assertEquals("http://a.example.com/1.m3u8", channels[0].url)
        assertEquals("Local", channels[0].group)
    }

    @Test
    fun `reads a playlist without the EXTM3U header when it has entries`() {
        assertEquals(listOf("One"), playlist("#EXTINF:-1,One\nhttp://a.example.com/1.m3u8\n").channels.map { it.name })
    }

    @Test
    fun `reads Latin-1 text, as old playlists use`() {
        // é is 0xE9 in Latin-1, which isn't valid UTF-8 on its own.
        val data = "#EXTM3U\n#EXTINF:-1,Télé\nhttp://a.example.com/1.m3u8\n".toByteArray(Charsets.ISO_8859_1)
        assertEquals(listOf("Télé"), M3UPlaylist.parse(data, base).channels.map { it.name })
    }

    @Test
    fun `a header with no entries is a playlist with no channels`() {
        val playlist = playlist("#EXTM3U\n")
        assertTrue(playlist.channels.isEmpty())
        assertTrue(playlist.groups.isEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["<html><body>Sign in</body></html>", "{\"user_info\":{\"auth\":0}}", ""])
    fun `a web page, JSON or nothing at all isn't a playlist`(text: String) {
        assertEquals(M3UException.NotAPlaylist, assertThrows<M3UException> { playlist(text) })
    }

    @Test
    fun `a channel's stream address never shows up in its description`() {
        val channel = M3UChannel(id = 0, name = "Hidden", url = "http://iptv.example.com/live/alice/not-a-real-password/1.m3u8")
        for (text in listOf(channel.toString(), "$channel")) {
            assertFalse("alice" in text, text)
            assertFalse("not-a-real-password" in text, text)
        }
    }
}

class M3UClientTest {
    private val playlistUrl = "http://dvr.example.com:8089/devices/ANY/channels.m3u"
    private val guideUrl = "http://dvr.example.com:8089/devices/ANY/guide/xmltv"
    private val window = TimeWindow.starting(Sunday.at(17), 1.hours)

    private fun address(guide: String? = null) = M3UAddress.create(playlistUrl, guide)

    private fun ok(data: ByteArray) = data to 200

    @Test
    fun `gets the playlist from its address, as it is`() = runTest {
        val http = RoutedHttp(mapOf(playlistUrl to ok(Fixture.data("m3u/channels-dvr.m3u"))))
        val playlist = M3UClient(address(), http).playlist()
        assertEquals(4, playlist.channels.size)
        assertEquals(listOf(playlistUrl), http.requests)
    }

    @Test
    fun `reports the playlist server's HTTP errors`() = runTest {
        assertEquals(
            M3UException.PlaylistHttpStatus(404),
            assertFailsWith<M3UException> { M3UClient(address(), RoutedHttp(emptyMap())).playlist() },
        )
    }

    @Test
    fun `a web page isn't a playlist, and a playlist with nothing playable has no channels`() = runTest {
        val page = RoutedHttp(mapOf(playlistUrl to ok("<html>Sign in</html>".toByteArray())))
        assertEquals(M3UException.NotAPlaylist, assertFailsWith<M3UException> { M3UClient(address(), page).playlist() })
        val radio = RoutedHttp(mapOf(playlistUrl to ok("#EXTM3U\n#EXTINF:-1,Radio\nrtmp://a.example.com/live\n".toByteArray())))
        assertEquals(M3UException.NoChannels, assertFailsWith<M3UException> { M3UClient(address(), radio).playlist() })
    }

    @Test
    fun `gets the guide, keeping the window`() = runTest {
        val http = RoutedHttp(mapOf(guideUrl to ok(Fixture.data("xmltv/channels-dvr.xml"))))
        val guide = M3UClient(address(guideUrl), http).guide(window)
        assertEquals(listOf(Sunday.pregame), guide.programs("4.1"))
    }

    @Test
    fun `a source without a guide address says so, and guide servers' HTTP errors are reported`() = runTest {
        assertEquals(M3UException.NoGuide, assertFailsWith<M3UException> { M3UClient(address(), RoutedHttp(emptyMap())).guide(window) })
        assertEquals(
            M3UException.GuideHttpStatus(404),
            assertFailsWith<M3UException> { M3UClient(address(guideUrl), RoutedHttp(emptyMap())).guide(window) },
        )
    }

    @Test
    fun `a new source keeps the guide it was given, once it reads and lists the playlist's channels`() = runTest {
        val http = RoutedHttp(
            mapOf(
                playlistUrl to ok(Fixture.data("m3u/channels-dvr.m3u")),
                "http://epg.example.com/guide.xml" to ok(Fixture.data("xmltv/channels-dvr.xml")),
            ),
        )
        val given = address("http://epg.example.com/guide.xml")
        assertEquals(PlayerAnswer(given, null), M3UClient(given, http).checkNewSource(now = Sunday.at(17)))
    }

    @Test
    fun `a new source's guide has to list some of the playlist's channels`() = runTest {
        val otherGuide = "<tv><channel id=\"x\"><display-name>Someone Else's</display-name></channel></tv>"
        val http = RoutedHttp(
            mapOf(
                playlistUrl to ok(Fixture.data("m3u/channels-dvr.m3u")),
                "http://epg.example.com/guide.xml" to ok(otherGuide.toByteArray()),
            ),
        )
        assertEquals(
            M3UException.GuideMatchesNoChannels,
            assertFailsWith<M3UException> { M3UClient(address("http://epg.example.com/guide.xml"), http).checkNewSource() },
        )
    }

    @Test
    fun `with no guide given, a new source takes the one its playlist names`() = runTest {
        val http = RoutedHttp(
            mapOf(
                playlistUrl to ok(Fixture.data("m3u/channels-dvr.m3u")),
                guideUrl to ok(Fixture.data("xmltv/channels-dvr.xml")),
            ),
        )
        assertEquals(guideUrl, M3UClient(address(), http).checkNewSource(now = Sunday.at(17)).value.guide)
    }

    @Test
    fun `when the playlist names no guide that works, Channels DVR's own is tried`() = runTest {
        val playlist = "#EXTM3U url-tvg=\"http://gone.example.com/guide.xml\"\n" +
            "#EXTINF:-1 tvg-id=\"4.1\",KBBB\nhttp://dvr.example.com:8089/devices/ANY/channels/4.1/stream.mpg\n"
        val http = RoutedHttp(
            mapOf(
                playlistUrl to ok(playlist.toByteArray()),
                guideUrl to ok(Fixture.data("xmltv/channels-dvr.xml")),
            ),
        )
        assertEquals(guideUrl, M3UClient(address(), http).checkNewSource(now = Sunday.at(17)).value.guide)
        assertEquals(listOf(playlistUrl, "http://gone.example.com/guide.xml", guideUrl), http.requests)
    }

    @Test
    fun `a new source with no guide to be found is saved without one`() = runTest {
        val http = RoutedHttp(mapOf(playlistUrl to ok(Fixture.data("m3u/channels-dvr.m3u"))))
        assertNull(M3UClient(address(), http).checkNewSource().value.guide)
    }
}
