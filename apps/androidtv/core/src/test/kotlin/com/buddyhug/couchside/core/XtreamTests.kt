package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.xtream.GuideText
import com.buddyhug.couchside.core.xtream.XtreamAccount
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamException
import com.buddyhug.couchside.core.xtream.XtreamLiveStream
import com.buddyhug.couchside.core.xtream.XtreamStreamFormat
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File
import java.time.Instant

class XtreamCredentialsTest {
    @Test
    fun `a bare host and port becomes an http address`() {
        val login = XtreamCredentials.create(" iptv.example.com:8080/ ", "alice", "s3cret")
        assertEquals("http://iptv.example.com:8080", login.server)
        assertEquals("iptv.example.com", login.host)
    }

    @Test
    fun `https and a path prefix are kept and trailing slashes dropped`() {
        val login = XtreamCredentials.create("https://iptv.example.com/xc/", "alice", "s3cret")
        assertEquals("https://iptv.example.com/xc", login.server)
    }

    @Test
    fun `spaces around the username and password are trimmed`() {
        val login = XtreamCredentials.create("iptv.example.com", " alice ", "s3cret\n")
        assertEquals("alice", login.username)
        assertEquals("s3cret", login.password)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   ", "http://", "ftp://iptv.example.com"])
    fun `addresses that aren't http(s) are refused`(server: String) {
        assertEquals(XtreamException.InvalidServer, assertThrows<XtreamException> { XtreamCredentials.create(server, "alice", "s3cret") })
    }

    @Test
    fun `both the username and the password are needed`() {
        assertEquals(XtreamException.MissingLogin, assertThrows<XtreamException> { XtreamCredentials.create("iptv.example.com", " ", "s3cret") })
        assertEquals(XtreamException.MissingLogin, assertThrows<XtreamException> { XtreamCredentials.create("iptv.example.com", "alice", "") })
    }

    @Test
    fun `a provider's M3U link gives the server and the login`() {
        val login = checkNotNull(
            XtreamCredentials.fromLink("http://iptv.example.com:8080/get.php?username=alice&password=s3cret&type=m3u_plus&output=ts"),
        )
        assertEquals("http://iptv.example.com:8080", login.server)
        assertEquals("alice", login.username)
        assertEquals("s3cret", login.password)
    }

    @Test
    fun `a player_api link works too, and percent-encoding is undone, but a plus stays a plus`() {
        val login = checkNotNull(XtreamCredentials.fromLink("https://iptv.example.com/player_api.php?username=alice&password=p%26ss+1"))
        assertEquals("https://iptv.example.com", login.server)
        assertEquals("p&ss+1", login.password)
    }

    @Test
    fun `a short playlist link with the login in its path gives the server and the login`() {
        val login = checkNotNull(XtreamCredentials.fromLink("http://iptv.example.com:8080/playlist/alice/s3cret/m3u_plus?output=ts"))
        assertEquals("http://iptv.example.com:8080", login.server)
        assertEquals("alice", login.username)
        assertEquals("s3cret", login.password)
    }

    @Test
    fun `a short playlist link keeps a path prefix, needs no scheme or type, and undoes percent-encoding`() {
        val login = checkNotNull(XtreamCredentials.fromLink("iptv.example.com/xc/Playlist/alice/p%2Fss+1/"))
        assertEquals("http://iptv.example.com/xc", login.server)
        assertEquals("alice", login.username)
        assertEquals("p/ss+1", login.password)
    }

    @Test
    fun `the hosts of links, with or without a scheme`() {
        assertEquals("iptv.example.com", hostOfLink("http://iptv.example.com:8080/playlist/alice/s3cret/m3u"))
        assertEquals("iptv.example.com", hostOfLink(" iptv.example.com/get.php?username=alice "))
        assertNull(hostOfLink(""))
        assertNull(hostOfLink("ftp://iptv.example.com/list.m3u"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "http://iptv.example.com:8080/get.php?username=alice",
            "http://iptv.example.com:8080/get.php?username=alice&password=",
            "http://iptv.example.com:8080/",
            "",
            "http://iptv.example.com:8080/playlist/alice",
            "http://iptv.example.com:8080/playlist/alice/s3cret/guide.xml",
            "http://iptv.example.com:8080/playlist/alice/s3cret/m3u_plus/extra",
        ],
    )
    fun `a link without both a username and a password isn't a login`(link: String) {
        assertNull(XtreamCredentials.fromLink(link))
    }

    @Test
    fun `the login never shows up in descriptions`() {
        val login = XtreamCredentials.create("iptv.example.com", "alice", "s3cret")
        val source = SourceConfig(kind = SourceKind.XTREAM, label = "Home", xtream = login)
        for (text in listOf(login.toString(), "$login", source.toString())) {
            assertFalse("alice" in text, text)
            assertFalse("s3cret" in text, text)
            assertTrue("iptv.example.com" in text, text)
        }
    }

    @Test
    fun `API addresses carry the login, percent-encoded`() {
        val login = XtreamCredentials.create("iptv.example.com:8080", "al ice", "p&ss+w/rd=")
        assertEquals(
            "http://iptv.example.com:8080/player_api.php?username=al%20ice&password=p%26ss%2Bw%2Frd%3D&action=get_live_streams&category_id=12",
            login.apiUrl(listOf("action" to "get_live_streams", "category_id" to "12")),
        )
    }

    @Test
    fun `live stream addresses come in the format asked for`() {
        val login = XtreamCredentials.create("iptv.example.com:8080", "alice", "p/ss")
        assertEquals("http://iptv.example.com:8080/live/alice/p%2Fss/101.ts", login.liveStreamUrl(101, XtreamStreamFormat.MPEG_TS))
        assertEquals("http://iptv.example.com:8080/live/alice/p%2Fss/101.m3u8", login.liveStreamUrl(101, XtreamStreamFormat.HLS))
    }

    @Test
    fun `percent-encoding leaves only unreserved characters as they are`() {
        assertEquals("Az09-._~", percentEncode("Az09-._~"))
        assertEquals("a%20b%26c%2F%C3%A9", percentEncode("a b&c/é"))
        assertEquals("a b&c/é+", percentDecode("a%20b%26c%2F%C3%A9+"))
        assertEquals("100%", percentDecode("100%"))
    }
}

class SourceConfigTest {
    private val json = Json

    @Test
    fun `a saved source round-trips through JSON, login included`() {
        val login = XtreamCredentials.create("iptv.example.com:8080", "alice", "s3cret")
        val source = SourceConfig(
            kind = SourceKind.XTREAM,
            label = login.host,
            maxStreams = 2,
            xtream = login,
            liveFormat = XtreamStreamFormat.HLS,
            player = PlayerAgent.VLC,
        )
        assertEquals(source, json.decodeFromString<SourceConfig>(json.encodeToString(source)))
    }

    @Test
    fun `a source saved without the newer fields still reads`() {
        val saved = """
            [{"id":"6F9619FF-8B86-D011-B42D-00C04FC964FF","kind":"xtream","label":"Home IPTV","maxStreams":2,"priority":0,
              "xtream":{"server":"http://iptv.example.com:8080","username":"alice","password":"not-a-real-password"}}]
        """.trimIndent()
        val sources = json.decodeFromString<List<SourceConfig>>(saved)
        assertEquals(1, sources.size)
        assertEquals(SourceKind.XTREAM, sources[0].kind)
        assertEquals("alice", sources[0].xtream?.username)
        assertNull(sources[0].m3u)
        assertNull(sources[0].liveFormat)
        assertNull(sources[0].player)
    }

    @Test
    fun `an M3U source saves and reads back`() {
        val address = M3UAddress.create("dvr.example.com:8089/devices/ANY/channels.m3u", "dvr.example.com:8089/devices/ANY/guide/xmltv")
        val source = SourceConfig(kind = SourceKind.M3U, label = "Channels DVR", maxStreams = 4, m3u = address)
        val decoded = json.decodeFromString<SourceConfig>(json.encodeToString(source))
        assertEquals(source, decoded)
        assertEquals("http://dvr.example.com:8089/devices/ANY/guide/xmltv", decoded.m3u?.guide)
    }
}

class XtreamClientTest {
    private val login = XtreamCredentials.create("iptv.example.com:8080", "alice", "s3cret")

    @Test
    fun `account() checks the login against player_api`() = runTest {
        val http = FakeHttp(Fixture.data("xtream/account-active.json"))
        val account = XtreamClient(login, http).account()
        assertEquals(2, account.maxConnections)
        assertEquals(listOf("http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret"), http.requests)
    }

    @Test
    fun `a turned-down login throws LoginRejected`() = runTest {
        val http = FakeHttp(Fixture.data("xtream/account-rejected.json"))
        assertEquals(XtreamException.LoginRejected(), assertFailsWith<XtreamException> { XtreamClient(login, http).account() })
    }

    @Test
    fun `an expired account throws AccountNotActive`() = runTest {
        val http = FakeHttp(Fixture.data("xtream/account-expired.json"))
        assertEquals(
            XtreamException.AccountNotActive("Expired"),
            assertFailsWith<XtreamException> { XtreamClient(login, http).account() },
        )
    }

    @ParameterizedTest
    @ValueSource(ints = [401, 403])
    fun `HTTP 401 and 403 mean the login was turned down`(status: Int) = runTest {
        val http = FakeHttp(ByteArray(0), status)
        assertEquals(XtreamException.LoginRejected(status), assertFailsWith<XtreamException> { XtreamClient(login, http).account() })
    }

    @Test
    fun `other HTTP errors are reported with their status`() = runTest {
        val http = FakeHttp("Bad gateway", 502)
        assertEquals(XtreamException.HttpStatus(502), assertFailsWith<XtreamException> { XtreamClient(login, http).liveCategories() })
    }

    @Test
    fun `a web page instead of JSON is an unexpected response`() = runTest {
        val http = FakeHttp("<html><body>Welcome</body></html>")
        assertEquals(XtreamException.UnexpectedResponse, assertFailsWith<XtreamException> { XtreamClient(login, http).account() })
        assertEquals(XtreamException.UnexpectedResponse, assertFailsWith<XtreamException> { XtreamClient(login, http).liveStreams() })
    }

    @Test
    fun `liveCategories() decodes the category list`() = runTest {
        val http = FakeHttp(Fixture.data("xtream/live-categories.json"))
        val categories = XtreamClient(login, http).liveCategories()
        assertEquals(listOf("Sports", "News"), categories.map { it.name })
        assertEquals(
            listOf("http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_live_categories"),
            http.requests,
        )
    }

    @Test
    fun `liveStreams(categoryId) asks for that category only`() = runTest {
        val http = FakeHttp(Fixture.data("xtream/live-streams.json"))
        val streams = XtreamClient(login, http).liveStreams(categoryId = "1")
        assertEquals(3, streams.size)
        assertEquals(
            listOf("http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_live_streams&category_id=1"),
            http.requests,
        )
    }

    @Test
    fun `liveStreams() saves every channel to a file, reads it a channel at a time, and deletes it`() = runTest {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val http = DownloadOnlyHttp { it.writeBytes(bom + Fixture.data("xtream/live-streams.json")) }
        val streams = XtreamClient(login, http).liveStreams()
        assertEquals(listOf(101, 102, 201), streams.map { it.id })
        assertEquals(
            listOf("http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_live_streams"),
            http.requests,
        )
        assertTrue(http.files.none { it.exists() })
    }

    @Test
    fun `every channel can run past what's held in memory`() = runTest {
        val count = 60_000
        val http = DownloadOnlyHttp { file ->
            file.bufferedWriter().use { out ->
                out.write("[")
                for (i in 1..count) {
                    if (i > 1) out.write(",")
                    out.write("""{"num":$i,"name":"Example Channel $i","stream_id":$i,"category_id":"${i % 300}",""")
                    out.write(""""direct_source":"${"x".repeat(220)}"}""")
                }
                out.write("]")
            }
        }
        val streams = XtreamClient(login, http).liveStreams()
        assertTrue(http.sizes.single() > MAX_RESPONSE_BYTES)
        assertEquals(count, streams.size)
        assertEquals("Example Channel 60000", streams.last().name)
        assertTrue(http.files.none { it.exists() })
    }

    @Test
    fun `a turned-down login or a server error while saving every channel is reported, and the file deleted`() = runTest {
        for ((status, error) in listOf(403 to XtreamException.LoginRejected(403), 502 to XtreamException.HttpStatus(502))) {
            val http = DownloadOnlyHttp(status) { it.writeText("Nope") }
            assertEquals(error, assertFailsWith<XtreamException> { XtreamClient(login, http).liveStreams() })
            assertTrue(http.files.none { it.exists() })
        }
    }

    /** A server whose answers only come saved to a file, as big ones do on the Shield. Asking for one in memory fails the test. */
    private class DownloadOnlyHttp(private val status: Int = 200, private val write: (File) -> Unit) : HttpGetting {
        val requests = mutableListOf<String>()
        val files = mutableListOf<File>()
        val sizes = mutableListOf<Long>()

        override suspend fun get(url: String): HttpResponse = throw AssertionError("Asked to hold an answer in memory")

        override suspend fun download(url: String): HttpDownload {
            requests += url
            val file = File.createTempFile("couchside-test", ".json")
            write(file)
            files += file
            sizes += file.length()
            return HttpDownload(file, status)
        }

        override fun askingAs(player: PlayerAgent?): HttpGetting = this
    }

    @Test
    fun `a byte-order mark before the JSON is skipped`() = runTest {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val http = FakeHttp(bom + Fixture.data("xtream/live-categories.json"))
        assertEquals(2, XtreamClient(login, http).liveCategories().size)
    }

    @Test
    fun `error messages never include the login`() {
        val errors = listOf(
            XtreamException.InvalidServer, XtreamException.MissingLogin,
            XtreamException.LoginRejected(), XtreamException.LoginRejected(403),
            XtreamException.AccountNotActive("Expired"),
            XtreamException.HttpStatus(500), XtreamException.HttpStatus(404),
            XtreamException.UnexpectedResponse,
        )
        for (error in errors) {
            val message = error.message.orEmpty()
            assertTrue(message.isNotEmpty())
            assertFalse("alice" in message)
            assertFalse("s3cret" in message)
        }
    }
}

class XtreamDecodingTest {
    private fun account(text: String) = XtreamAccount.fromJson(Json.parseToJsonElement(text).jsonObject)!!

    @Test
    fun `an active account, with its numbers sent as strings`() {
        val account = account(Fixture.text("xtream/account-active.json"))
        assertTrue(account.isAuthorized)
        assertEquals("Active", account.status)
        assertEquals(2, account.maxConnections)
        assertEquals(0, account.activeConnections)
        assertFalse(account.isTrial)
        assertEquals(Instant.ofEpochSecond(1_798_761_600), account.expiresAt)
        assertEquals(listOf("m3u8", "ts"), account.allowedOutputFormats)
        assertTrue(account.supportsHls)
        assertEquals(XtreamStreamFormat.MPEG_TS, account.preferredFormat)
        assertEquals("America/New_York", account.serverTimeZone)
    }

    @Test
    fun `a turned-down login decodes as not authorized, with nothing else`() {
        val account = account(Fixture.text("xtream/account-rejected.json"))
        assertFalse(account.isAuthorized)
        assertNull(account.status)
        assertNull(account.maxConnections)
        assertNull(account.expiresAt)
        assertTrue(account.supportsHls)
    }

    @Test
    fun `a server that only offers MPEG-TS doesn't support HLS`() {
        val account = account("""{"user_info": {"auth": "1", "status": "Active", "allowed_output_formats": ["ts"]}}""")
        assertTrue(account.isAuthorized)
        assertFalse(account.supportsHls)
        assertEquals(XtreamStreamFormat.MPEG_TS, account.preferredFormat)
    }

    @Test
    fun `a server that only offers HLS gets HLS`() {
        val account = account("""{"user_info": {"auth": 1, "allowed_output_formats": ["m3u8"]}}""")
        assertEquals(XtreamStreamFormat.HLS, account.preferredFormat)
    }

    @Test
    fun `category ids come as text or numbers and one without an id is skipped`() {
        val categories = Json.decodeFromString(LossyListSerializer(XtreamCategory::fromJson), Fixture.text("xtream/live-categories.json"))
        assertEquals(listOf(XtreamCategory("1", "Sports"), XtreamCategory("2", "News")), categories)
    }

    @Test
    fun `live streams with mixed types, and an entry without a stream_id is skipped`() {
        val streams = Json.decodeFromString(LossyListSerializer(XtreamLiveStream::fromJson), Fixture.text("xtream/live-streams.json"))
        assertEquals(listOf(101, 102, 201), streams.map { it.id })

        val first = streams[0]
        assertEquals("Example Sports 1", first.name)
        assertEquals(1, first.number)
        assertEquals("http://iptv.example.com/logos/sports1.png", first.iconUrl)
        assertEquals("sports1.example", first.epgChannelId)
        assertEquals("1", first.categoryId)

        val second = streams[1]
        assertEquals("Example Sports 2", second.name)
        assertEquals(2, second.number)
        assertNull(second.iconUrl)
        assertNull(second.epgChannelId)
        assertEquals("1", second.categoryId)

        val third = streams[2]
        assertEquals("Example News", third.name)
        assertNull(third.number)
        assertNull(third.iconUrl)
        assertEquals("2", third.categoryId)
    }
}

class XtreamGuideTest {
    private val login = XtreamCredentials.create("iptv.example.com:8080", "alice", "s3cret")

    @Test
    fun `shortEpg asks get_short_epg for that channel`() = runTest {
        val http = FakeHttp(Fixture.data("xtream/short-epg.json"))
        XtreamClient(login, http).shortEpg(101)
        assertEquals(
            listOf("http://iptv.example.com:8080/player_api.php?username=alice&password=s3cret&action=get_short_epg&stream_id=101&limit=4"),
            http.requests,
        )
    }

    @Test
    fun `base64 titles and descriptions are decoded, and programs come in start order`() = runTest {
        val programs = XtreamClient(login, FakeHttp(Fixture.data("xtream/short-epg.json"))).shortEpg(101)
        // Listings with no times, times that run backward, or no title are dropped.
        assertEquals(listOf("Pregame Show", "Football: Hawks at Owls", "Late Highlights"), programs.map { it.title })
        assertEquals("Previews, café chat and the afternoon's games.", programs[0].summary)
        assertEquals(Sunday.at(17), programs[0].start)
        assertEquals(Sunday.at(18), programs[0].end)
        assertNull(programs[1].summary)
        assertEquals(Sunday.at(18), programs[1].start)
        assertEquals(Sunday.at(21, 15), programs[1].end)
    }

    @Test
    fun `without stop_timestamp, the end is the start plus the gap between the start and end texts`() = runTest {
        val highlights = XtreamClient(login, FakeHttp(Fixture.data("xtream/short-epg.json"))).shortEpg(101).last()
        assertEquals("Late Highlights", highlights.title)
        assertEquals(Sunday.at(21, 15), highlights.start)
        assertEquals(Sunday.at(22), highlights.end)
    }

    @Test
    fun `a plain-text guide is left alone, even a title that happens to be valid base64`() = runTest {
        val programs = XtreamClient(login, FakeHttp(Fixture.data("xtream/short-epg-plain.json"))).shortEpg(101)
        assertEquals(listOf("Kids", "Late Highlights"), programs.map { it.title })
        assertEquals("Cartoons", programs.first().summary)
        assertEquals(Sunday.at(20), programs.first().start)
        assertEquals(Sunday.at(20, 30), programs.first().end)
    }

    @ParameterizedTest
    @ValueSource(strings = ["""{"epg_listings": []}""", """{"epg_listings": null}""", """{"epg_listings": false}""", "{}", "[]"])
    fun `a channel without a guide gives an empty list`(body: String) = runTest {
        assertTrue(XtreamClient(login, FakeHttp(body)).shortEpg(101).isEmpty())
    }

    @Test
    fun `a web page instead of a guide is an unexpected response`() = runTest {
        val http = FakeHttp("<html><body>Not found</body></html>")
        assertEquals(XtreamException.UnexpectedResponse, assertFailsWith<XtreamException> { XtreamClient(login, http).shortEpg(101) })
    }

    @Test
    fun `text is read as base64 only when it decodes to readable UTF-8`() {
        assertEquals("Pregame Show", GuideText.base64Decoded("UHJlZ2FtZSBTaG93"))
        assertEquals("Café", GuideText.base64Decoded("Q2Fmw6k="))
        // A space, a length that isn't a multiple of 4, too much padding, nothing.
        assertNull(GuideText.base64Decoded("Late Highlights"))
        assertNull(GuideText.base64Decoded("abc"))
        assertNull(GuideText.base64Decoded("QUJD===="))
        assertNull(GuideText.base64Decoded(""))
        // Plain words that are valid base64 but decode to bytes that aren't
        // UTF-8 ("News") or to a control character ("Show").
        assertNull(GuideText.base64Decoded("News"))
        assertNull(GuideText.base64Decoded("Show"))
        // "Kids" gets through, which is why a whole answer is judged at once.
        assertEquals("*'l", GuideText.base64Decoded("Kids"))
        assertTrue(GuideText.isBase64(listOf("S2lkcw==", "UHJlZ2FtZSBTaG93")))
        assertFalse(GuideText.isBase64(listOf("Kids", "Late Highlights")))
        assertFalse(GuideText.isBase64(emptyList()))
    }
}
