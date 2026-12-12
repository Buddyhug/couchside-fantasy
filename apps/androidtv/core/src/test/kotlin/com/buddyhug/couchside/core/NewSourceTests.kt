package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.PlayerAgent.OKHTTP
import com.buddyhug.couchside.core.PlayerAgent.VLC
import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A provider's M3U link and the Xtream login in it, as providers hand out both. */
private object Provider {
    const val LINK = "http://iptv.example.com:8080/get.php?username=alice&password=s3cret&type=m3u_plus&output=ts"
    const val API = "http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret"

    /** The guide the playlist names. */
    const val GUIDE = "http://dvr.example.com:8089/devices/ANY/guide/xmltv"

    val login = XtreamCredentials.create("http://iptv.example.com:8080", "alice", "s3cret")
    val account = Fixture.data("xtream/account-active.json") to 200
    val playlist = Fixture.data("m3u/channels-dvr.m3u") to 200
    val guide = Fixture.data("xmltv/channels-dvr.xml") to 200

    /** Who asks, in order, when the server turns everyone away. */
    val everyone: List<PlayerAgent?> = listOf(null) + PlayerAgent.entries
}

class CheckXtreamSourceTest {
    @Test
    fun `a login the server answers is an Xtream source`() = runTest {
        val http = RoutedHttp(mapOf(Provider.API to Provider.account))
        val xtream = assertInstanceOf(CheckedSource.Xtream::class.java, checkXtreamSource(Provider.login, Provider.LINK, http))
        assertEquals(Provider.login, xtream.credentials)
        assertEquals(2, xtream.account.maxConnections)
        assertNull(xtream.player)
        assertEquals(listOf(Provider.API), http.requests)
    }

    @Test
    fun `when every player is turned away from the login check, the link the login came from is tried as a playlist`() = runTest {
        val http = RoutedHttp(mapOf(Provider.LINK to Provider.playlist, Provider.GUIDE to Provider.guide))
        val source = checkXtreamSource(Provider.login, Provider.LINK, http, now = Sunday.at(17))
        val m3u = assertInstanceOf(CheckedSource.M3U::class.java, source)
        assertEquals(Provider.LINK, m3u.address.playlist)
        assertEquals(Provider.GUIDE, m3u.address.guide)
        assertNull(m3u.player)
        assertEquals(List(4) { Provider.API } + listOf(Provider.LINK, Provider.GUIDE), http.requests)
    }

    @Test
    fun `the playlist keeps asking as the player the server answered`() = runTest {
        val http = PlayerHttp(VLC, RoutedHttp(mapOf(Provider.LINK to Provider.playlist)))
        val source = checkXtreamSource(Provider.login, Provider.LINK, http)
        assertEquals(VLC, assertInstanceOf(CheckedSource.M3U::class.java, source).player)
        assertEquals(
            Provider.everyone.map { it to Provider.API } +
                listOf(null to Provider.LINK, VLC to Provider.LINK, VLC to Provider.GUIDE),
            http.requests,
        )
    }

    @Test
    fun `a login typed over the link's isn't tried as the link's playlist`() = runTest {
        val typed = XtreamCredentials.create("http://iptv.example.com:8080", "alice", "typed-over")
        val http = RoutedHttp(mapOf(Provider.LINK to Provider.playlist))
        assertFailsWith<TurnedAwayException> { checkXtreamSource(typed, Provider.LINK, http) }
        assertEquals(4, http.requests.size)
        assertFalse(http.requests.any { "/get.php" in it })
    }

    @Test
    fun `a login typed with no link isn't tried as a playlist`() = runTest {
        val http = RoutedHttp(mapOf(Provider.LINK to Provider.playlist))
        assertFailsWith<TurnedAwayException> { checkXtreamSource(Provider.login, null, http) }
        assertEquals(List(4) { Provider.API }, http.requests)
    }

    @Test
    fun `a login the server read and turned down isn't tried as a playlist`() = runTest {
        val rejected = Fixture.data("xtream/account-rejected.json") to 200
        val http = RoutedHttp(mapOf(Provider.API to rejected, Provider.LINK to Provider.playlist))
        assertEquals(
            XtreamException.LoginRejected(),
            assertFailsWith<XtreamException> { checkXtreamSource(Provider.login, Provider.LINK, http) },
        )
        assertEquals(listOf(Provider.API), http.requests)
    }

    @Test
    fun `when the playlist is turned away too, the login check's problem is given, saying the playlist was tried`() = runTest {
        val http = RoutedHttp(emptyMap())
        val error = assertFailsWith<BothWaysFailedException> { checkXtreamSource(Provider.login, Provider.LINK, http) }
        assertEquals(XtreamException.HttpStatus(404), assertInstanceOf(TurnedAwayException::class.java, error.first).first)
        assertEquals(
            "The server turned the request down (HTTP 404). Check the server address, username and password. " +
                "Couchside also asked as VLC, a generic Android app and a web browser, and the server turned those away too. " +
                "Trying the link as an M3U playlist didn't work either.",
            error.message,
        )
        assertFalse("alice" in error.message.orEmpty())
        assertFalse("s3cret" in error.message.orEmpty())
        assertEquals(List(4) { Provider.API } + List(4) { Provider.LINK }, http.requests)
    }
}

class CheckM3USourceTest {
    private val address = M3UAddress.create(Provider.LINK)

    @Test
    fun `a playlist the server answers is an M3U source`() = runTest {
        val http = RoutedHttp(mapOf(Provider.LINK to Provider.playlist, Provider.GUIDE to Provider.guide))
        val m3u = assertInstanceOf(CheckedSource.M3U::class.java, checkM3USource(address, http, now = Sunday.at(17)))
        assertEquals(Provider.GUIDE, m3u.address.guide)
        assertNull(m3u.player)
        assertEquals(listOf(Provider.LINK, Provider.GUIDE), http.requests)
    }

    @Test
    fun `when every player is turned away from the playlist, the login in its link is tried as an Xtream login`() = runTest {
        val http = RoutedHttp(mapOf(Provider.API to Provider.account))
        val xtream = assertInstanceOf(CheckedSource.Xtream::class.java, checkM3USource(address, http))
        assertEquals(Provider.login, xtream.credentials)
        assertEquals(2, xtream.account.maxConnections)
        assertNull(xtream.player)
        assertEquals(List(4) { Provider.LINK } + listOf(Provider.API), http.requests)
    }

    @Test
    fun `the Xtream login keeps asking as the player the server answered`() = runTest {
        val http = PlayerHttp(OKHTTP, RoutedHttp(mapOf(Provider.API to Provider.account)))
        assertEquals(OKHTTP, checkM3USource(address, http).player)
        assertEquals(
            Provider.everyone.map { it to Provider.LINK } +
                listOf(null to Provider.API, VLC to Provider.API, OKHTTP to Provider.API),
            http.requests,
        )
    }

    @Test
    fun `a playlist link with no login in it isn't tried as Xtream`() = runTest {
        val channels = "http://dvr.example.com:8089/devices/ANY/channels.m3u"
        val http = RoutedHttp(emptyMap())
        assertFailsWith<TurnedAwayException> { checkM3USource(M3UAddress.create(channels), http) }
        assertEquals(List(4) { channels }, http.requests)
    }

    @Test
    fun `a playlist server that's down isn't tried as Xtream`() = runTest {
        val http = RoutedHttp(mapOf(Provider.LINK to ("Bad gateway".toByteArray() to 502), Provider.API to Provider.account))
        assertEquals(M3UException.PlaylistHttpStatus(502), assertFailsWith<M3UException> { checkM3USource(address, http) })
        assertEquals(listOf(Provider.LINK), http.requests)
    }

    @Test
    fun `when the Xtream login check says the login is wrong, that's the problem given`() = runTest {
        val http = RoutedHttp(mapOf(Provider.API to (Fixture.data("xtream/account-rejected.json") to 200)))
        assertEquals(XtreamException.LoginRejected(), assertFailsWith<XtreamException> { checkM3USource(address, http) })
    }

    @Test
    fun `when it says the account has run out, that's the problem given`() = runTest {
        val http = RoutedHttp(mapOf(Provider.API to (Fixture.data("xtream/account-expired.json") to 200)))
        assertEquals(
            XtreamException.AccountNotActive("Expired"),
            assertFailsWith<XtreamException> { checkM3USource(address, http) },
        )
    }

    @Test
    fun `when the Xtream login check is turned away too, the playlist's problem is given, saying Xtream was tried`() = runTest {
        val http = RoutedHttp(emptyMap())
        val error = assertFailsWith<BothWaysFailedException> { checkM3USource(address, http) }
        assertEquals(M3UException.PlaylistHttpStatus(404), assertInstanceOf(TurnedAwayException::class.java, error.first).first)
        assertEquals(
            "The playlist's server answered with an error (HTTP 404). Check the address. " +
                "Couchside also asked as VLC, a generic Android app and a web browser, and the server turned those away too. " +
                "Trying the login in the link as an Xtream login didn't work either.",
            error.message,
        )
        assertFalse("s3cret" in error.message.orEmpty())
        assertEquals(List(4) { Provider.LINK } + List(4) { Provider.API }, http.requests)
    }
}

/** Answers as [server] does, except that [tooBig] is too big to hold, as a provider's whole playlist can be. */
private class TooBigHttp(private val tooBig: String, private val server: HttpGetting) : HttpGetting {
    val requests = mutableListOf<String>()

    override suspend fun get(url: String): HttpResponse {
        requests += url
        if (url == tooBig) throw ResponseTooLargeException()
        return server.get(url)
    }

    override fun askingAs(player: PlayerAgent?): HttpGetting = this
}

class BigPlaylistTest {
    private val address = M3UAddress.create(Provider.LINK)
    private val tooBig =
        "That playlist is too big for the Shield: more than 16 MB. A provider's playlist gets that big when it " +
            "lists every movie and series too, so add your provider's Xtream login instead."

    @Test
    fun `a playlist too big to hold is a problem that says why, and isn't asked for again as other players`() = runTest {
        val http = TooBigHttp(Provider.LINK, RoutedHttp(emptyMap()))
        val error = assertFailsWith<M3UException> { M3UClient(address, http).checkNewSource() }
        assertEquals(M3UException.PlaylistTooBig(MAX_RESPONSE_BYTES), error)
        assertEquals(tooBig, error.message)
        assertEquals(listOf(Provider.LINK), http.requests)
    }

    @Test
    fun `a saved playlist that grew too big says so instead of loading`() = runTest {
        val http = TooBigHttp(Provider.LINK, RoutedHttp(emptyMap()))
        assertEquals(M3UException.PlaylistTooBig(MAX_RESPONSE_BYTES), assertFailsWith<M3UException> { M3UClient(address, http).playlist() })
    }

    @Test
    fun `a playlist too big to hold, with an Xtream login in its link, is added as that login`() = runTest {
        val http = TooBigHttp(Provider.LINK, RoutedHttp(mapOf(Provider.API to Provider.account)))
        val xtream = assertInstanceOf(CheckedSource.Xtream::class.java, checkM3USource(address, http))
        assertEquals(Provider.login, xtream.credentials)
        assertEquals(2, xtream.account.maxConnections)
        assertEquals(listOf(Provider.LINK, Provider.API), http.requests)
    }

    @Test
    fun `a playlist too big to hold, with no login in its link, says it's too big`() = runTest {
        val channels = "http://dvr.example.com:8089/devices/ANY/channels.m3u"
        val http = TooBigHttp(channels, RoutedHttp(emptyMap()))
        val error = assertFailsWith<M3UException> { checkM3USource(M3UAddress.create(channels), http) }
        assertEquals(M3UException.PlaylistTooBig(MAX_RESPONSE_BYTES), error)
        assertEquals(listOf(channels), http.requests)
    }

    @Test
    fun `when its Xtream login is turned away too, the problem says both`() = runTest {
        val http = TooBigHttp(Provider.LINK, RoutedHttp(emptyMap()))
        val error = assertFailsWith<BothWaysFailedException> { checkM3USource(address, http) }
        assertEquals(M3UException.PlaylistTooBig(MAX_RESPONSE_BYTES), error.first)
        assertEquals("$tooBig Trying the login in the link as an Xtream login didn't work either.", error.message)
        assertEquals(listOf(Provider.LINK) + List(4) { Provider.API }, http.requests)
    }

    @Test
    fun `an Xtream login whose link's playlist is too big, when the login check is turned away, says both`() = runTest {
        val http = TooBigHttp(Provider.LINK, RoutedHttp(emptyMap()))
        val error = assertFailsWith<BothWaysFailedException> { checkXtreamSource(Provider.login, Provider.LINK, http) }
        assertInstanceOf(TurnedAwayException::class.java, error.first)
        assertTrue(error.message.orEmpty().endsWith("Trying the link as an M3U playlist didn't work either."))
        assertEquals(List(4) { Provider.API } + listOf(Provider.LINK), http.requests)
    }
}
