package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.PlayerAgent.BROWSER
import com.buddyhug.couchside.core.PlayerAgent.OKHTTP
import com.buddyhug.couchside.core.PlayerAgent.VLC
import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.IOException

class PlayerAgentTest {
    @Test
    fun `asks as VLC, then a generic Android app, then a web browser`() {
        assertEquals(listOf(VLC, OKHTTP, BROWSER), PlayerAgent.entries)
        assertTrue(VLC.userAgent.startsWith("VLC/"))
        assertTrue(OKHTTP.userAgent.startsWith("okhttp/"))
        assertTrue(BROWSER.userAgent.startsWith("Mozilla/5.0"))
    }

    @Test
    fun `players are saved by names that don't change`() {
        assertEquals(listOf("\"vlc\"", "\"okhttp\"", "\"browser\""), PlayerAgent.entries.map { Json.encodeToString(it) })
    }

    @ParameterizedTest
    @ValueSource(ints = [400, 401, 403, 404, 405, 406, 410, 451])
    fun `an HTTP status that says no may be the server turning the player away`(status: Int) {
        assertTrue(isTurnedAway(XtreamException.HttpStatus(status)))
        assertTrue(isTurnedAway(M3UException.PlaylistHttpStatus(status)))
        assertTrue(isTurnedAway(M3UException.GuideHttpStatus(status)))
    }

    @ParameterizedTest
    @ValueSource(ints = [408, 429, 500, 502, 503, 504])
    fun `too slow, too many, and server errors aren't`(status: Int) {
        assertFalse(isTurnedAway(XtreamException.HttpStatus(status)))
        assertFalse(isTurnedAway(M3UException.PlaylistHttpStatus(status)))
        assertFalse(isTurnedAway(M3UException.GuideHttpStatus(status)))
    }

    @Test
    fun `a web page instead of the answer may be, but a login the server read and turned down isn't`() {
        assertTrue(isTurnedAway(XtreamException.UnexpectedResponse))
        assertTrue(isTurnedAway(M3UException.NotAPlaylist))
        assertTrue(isTurnedAway(XtreamException.LoginRejected(403)))
        assertFalse(isTurnedAway(XtreamException.LoginRejected()))
        assertFalse(isTurnedAway(XtreamException.AccountNotActive("Expired")))
        assertFalse(isTurnedAway(M3UException.NoChannels))
        assertFalse(isTurnedAway(IOException("Connection reset")))
    }
}

class AskAsPlayersTest {
    private val login = XtreamCredentials.create("iptv.example.com:8080", "alice", "s3cret")
    private val api = "http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret"
    private val account = FakeHttp(Fixture.data("xtream/account-active.json"))

    @Test
    fun `a server that answers Couchside is asked once, as Couchside`() = runTest {
        val http = PlayerHttp(null, account)
        val (answer, player) = XtreamClient(login, http).checkNewSource()
        assertEquals(2, answer.maxConnections)
        assertNull(player)
        assertEquals(listOf(null to api), http.requests)
    }

    @Test
    fun `a server that turns Couchside away is asked as each player in turn, until one is answered`() = runTest {
        val http = PlayerHttp(BROWSER, account)
        val (answer, player) = XtreamClient(login, http).checkNewSource()
        assertEquals(2, answer.maxConnections)
        assertEquals(BROWSER, player)
        assertEquals(listOf(null, VLC, OKHTTP, BROWSER), http.askers)
        assertEquals(listOf(api), http.requests.map { it.second }.distinct())
    }

    @Test
    fun `a web page instead of JSON is asked again too`() = runTest {
        val http = PlayerHttp(mapOf(null to FakeHttp("<html><body>Access denied</body></html>"), VLC to account))
        assertEquals(VLC, XtreamClient(login, http).checkNewSource().player)
        assertEquals(listOf(null, VLC), http.askers)
    }

    @Test
    fun `a login the server read and turned down isn't asked again`() = runTest {
        val rejected = FakeHttp(Fixture.data("xtream/account-rejected.json"))
        val http = PlayerHttp((listOf<PlayerAgent?>(null) + PlayerAgent.entries).associateWith { rejected })
        assertEquals(XtreamException.LoginRejected(), assertFailsWith<XtreamException> { XtreamClient(login, http).checkNewSource() })
        assertEquals(listOf(null), http.askers)
    }

    @Test
    fun `when Couchside is turned away and VLC's login is turned down, the login is what's wrong`() = runTest {
        val http = PlayerHttp(VLC, FakeHttp(Fixture.data("xtream/account-rejected.json")))
        assertEquals(XtreamException.LoginRejected(), assertFailsWith<XtreamException> { XtreamClient(login, http).checkNewSource() })
        assertEquals(listOf(null, VLC), http.askers)
    }

    @Test
    fun `a server that's down isn't asked four times`() = runTest {
        val down = FakeHttp("Bad gateway", 502)
        val http = PlayerHttp(mapOf(null to down, VLC to account))
        assertEquals(XtreamException.HttpStatus(502), assertFailsWith<XtreamException> { XtreamClient(login, http).checkNewSource() })
        assertEquals(listOf(null), http.askers)
    }

    @Test
    fun `when the server turns everyone away, Couchside's own problem is given, saying the players were tried`() = runTest {
        val http = PlayerHttp(emptyMap())
        val error = assertFailsWith<TurnedAwayException> { XtreamClient(login, http).checkNewSource() }
        assertEquals(XtreamException.HttpStatus(404), error.first)
        assertEquals(
            "The server turned the request down (HTTP 404). Check the server address, username and password. " +
                "Couchside also asked as VLC, a generic Android app and a web browser, and the server turned those away too.",
            error.message,
        )
        assertFalse("alice" in error.message.orEmpty())
        assertFalse("s3cret" in error.message.orEmpty())
        assertEquals(listOf(null, VLC, OKHTTP, BROWSER), http.askers)
    }
}

class M3UAskAsPlayersTest {
    private val playlistUrl = "http://dvr.example.com:8089/devices/ANY/channels.m3u"
    private val guideUrl = "http://dvr.example.com:8089/devices/ANY/guide/xmltv"
    private val server = RoutedHttp(
        mapOf(
            playlistUrl to (Fixture.data("m3u/channels-dvr.m3u") to 200),
            guideUrl to (Fixture.data("xmltv/channels-dvr.xml") to 200),
        ),
    )

    @Test
    fun `a playlist server that turns Couchside away is asked as other players, and the guide as the one it answered`() = runTest {
        val http = PlayerHttp(VLC, server)
        val (address, player) = M3UClient(M3UAddress.create(playlistUrl, null), http).checkNewSource(now = Sunday.at(17))
        assertEquals(VLC, player)
        assertEquals(guideUrl, address.guide)
        assertEquals(listOf(null to playlistUrl, VLC to playlistUrl, VLC to guideUrl), http.requests)
    }

    @Test
    fun `a guide that doesn't work doesn't get the playlist asked for again`() = runTest {
        val playlistOnly = RoutedHttp(mapOf(playlistUrl to (Fixture.data("m3u/channels-dvr.m3u") to 200)))
        val http = PlayerHttp(null, playlistOnly)
        assertEquals(
            M3UException.GuideHttpStatus(404),
            assertFailsWith<M3UException> { M3UClient(M3UAddress.create(playlistUrl, guideUrl), http).checkNewSource() },
        )
        assertEquals(listOf(null to playlistUrl, null to guideUrl), http.requests)
    }

    @Test
    fun `a playlist server that turns everyone away says so`() = runTest {
        val error = assertFailsWith<TurnedAwayException> {
            M3UClient(M3UAddress.create(playlistUrl, null), PlayerHttp(emptyMap())).checkNewSource()
        }
        assertEquals(M3UException.PlaylistHttpStatus(404), error.first)
        assertTrue(error.message.orEmpty().startsWith("The playlist's server answered with an error (HTTP 404)."))
    }
}
