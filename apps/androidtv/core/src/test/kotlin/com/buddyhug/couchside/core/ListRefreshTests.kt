package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.ListRefresh
import com.buddyhug.couchside.core.xtream.RefreshEvery
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamFileKind
import com.buddyhug.couchside.core.xtream.XtreamFiles
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class ListRefreshTest {
    @TempDir
    lateinit var temp: File

    private val start = Instant.parse("2026-12-24T18:00:00Z")
    private val clock = TestClock(start)
    private val files by lazy { XtreamFiles(File(temp, "lists")) { clock.now } }
    private val login = XtreamCredentials.create("http://iptv.example.com:8080", "alice", "s3cret")
    private val source = SourceConfig(id = "s1", kind = SourceKind.XTREAM, label = "One", xtream = login)

    /** What the server answers for each action, a category's as "action/id". What isn't here is a 404. */
    private class Server(val answers: MutableMap<String, String>, val status: Int = 404) : HttpGetting {
        val asked = ArrayList<String>()

        override suspend fun get(url: String): HttpResponse {
            val query = url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
            val name = listOfNotNull(query["action"], query["category_id"]).joinToString("/")
            asked += name
            return answers[name]?.let { HttpResponse(it.toByteArray(), 200) } ?: HttpResponse(ByteArray(0), status)
        }

        override fun askingAs(player: PlayerAgent?): HttpGetting = this
    }

    private fun server() = Server(
        mutableMapOf(
            "get_live_categories" to """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"}]""",
            "get_vod_categories" to """[{"category_id":"7","category_name":"New"},{"category_id":"8","category_name":"Old"}]""",
            "get_series_categories" to "[]",
            "get_live_streams" to """[{"stream_id":10,"name":"CNN","category_id":"1"},{"stream_id":11,"name":"ESPN","category_id":"2"}]""",
            "get_live_streams/2" to """[{"stream_id":11,"name":"ESPN","category_id":"2"}]""",
            "get_vod_streams/7" to """[{"stream_id":21,"name":"B"}]""",
            "get_vod_streams/8" to """[{"stream_id":22,"name":"C"}]""",
        ),
    )

    private fun refresh(server: Server) = ListRefresh(files, { XtreamClient(it.xtream!!, server) }, now = { clock.now })

    private fun movie(id: Int, name: String) = XtreamVodStream(id, name, null, null, null, null, null)

    private fun movies(part: String) = files.read(XtreamFileKind.MOVIES, "s1", part)?.value?.map { it.name }

    @Test
    fun `it asks for categories, all channels, and the lists opened before, oldest first`() = runTest {
        files.write(XtreamFileKind.MOVIES, "s1", "8", listOf(movie(1, "A")), "s3cret")
        clock.now = start.plus(Duration.ofHours(1))
        files.write(XtreamFileKind.MOVIES, "s1", "7", listOf(movie(1, "A")), "s3cret")
        clock.now = start.plus(Duration.ofHours(6))
        val server = server()

        assertEquals(6, refresh(server).run(listOf(source)))
        assertEquals(
            listOf("get_live_categories", "get_vod_categories", "get_series_categories", "get_live_streams", "get_vod_streams/8", "get_vod_streams/7"),
            server.asked,
        )
        assertEquals(listOf("C"), movies("8"))
        assertEquals(listOf("CNN", "ESPN"), files.read(XtreamFileKind.CHANNELS, "s1")?.value?.map { it.name })
        assertEquals(clock.now, files.cameAt(XtreamFileKind.MOVIES, "s1", "7"))
        // Never opened, so not asked for or kept.
        assertNull(files.cameAt(XtreamFileKind.CHANNELS, "s1", "2"))
    }

    @Test
    fun `what came while the app was just open isn't asked for`() = runTest {
        files.write(XtreamFileKind.MOVIES, "s1", "7", listOf(movie(1, "A")), "s3cret")
        clock.now = start.plus(Duration.ofMinutes(50))
        val server = server()
        refresh(server).run(listOf(source))
        assertEquals(listOf("A"), movies("7"))
        assertEquals(false, "get_vod_streams/7" in server.asked)
    }

    @Test
    fun `an empty or failed answer leaves what's kept`() = runTest {
        files.write(XtreamFileKind.MOVIES, "s1", "7", listOf(movie(1, "A")), "s3cret")
        files.write(XtreamFileKind.MOVIES, "s1", "8", listOf(movie(2, "B")), "s3cret")
        clock.now = start.plus(Duration.ofHours(6))
        val server = server()
        server.answers["get_vod_streams/7"] = "[]"
        server.answers.remove("get_vod_streams/8")
        refresh(server).run(listOf(source))
        assertEquals(listOf("A"), movies("7"))
        assertEquals(listOf("B"), movies("8"))
        assertEquals(start, files.cameAt(XtreamFileKind.MOVIES, "s1", "7"))
    }

    @Test
    fun `a server that's down is left alone after three tries, and one that turns the login away after one`() = runTest {
        val down = Server(mutableMapOf(), status = 500)
        assertEquals(0, refresh(down).run(listOf(source)))
        assertEquals(3, down.asked.size)
        val refused = Server(mutableMapOf(), status = 403)
        assertEquals(0, refresh(refused).run(listOf(source)))
        assertEquals(1, refused.asked.size)
    }

    @Test
    fun `the next run is hours away, or at four in the morning where the TV is`() {
        val home = ZoneId.of("America/New_York")
        assertNull(RefreshEvery.OFF.nextRun(start, home))
        assertEquals(start.plus(Duration.ofHours(3)), RefreshEvery.THREE_HOURS.nextRun(start, home))
        assertEquals(Instant.parse("2026-12-25T09:00:00Z"), RefreshEvery.OVERNIGHT.nextRun(start, home))
        // Just before four is this night's own run, so the next is tomorrow's.
        assertEquals(Instant.parse("2026-12-26T09:00:00Z"), RefreshEvery.OVERNIGHT.nextRun(Instant.parse("2026-12-25T08:59:00Z"), home))
        assertEquals(Instant.parse("2026-12-26T09:00:00Z"), RefreshEvery.OVERNIGHT.nextRun(Instant.parse("2026-12-25T09:20:00Z"), home))
        assertEquals(RefreshEvery.SIX_HOURS, RefreshEvery.fromKey(null))
        assertEquals(RefreshEvery.OFF, RefreshEvery.OVERNIGHT.next())
    }
}
