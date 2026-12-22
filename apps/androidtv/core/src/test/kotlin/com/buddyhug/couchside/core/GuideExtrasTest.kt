package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.guide.Catchup
import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.guide.ProgramReminder
import com.buddyhug.couchside.core.guide.ProgramReminders
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamLiveStream
import com.buddyhug.couchside.core.xtream.XtreamShortEpg
import com.buddyhug.couchside.core.xtream.XtreamStreamFormat
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GuideExtrasTest {
    private fun at(text: String) = Instant.parse(text)

    private fun show(start: String, end: String, archive: Boolean = true, serverStart: String? = null) =
        CatchupShow(GuideProgram("Show", null, at(start), at(end)), serverStart, archive)

    @Test
    fun readsWhichChannelsKeepAnArchive() {
        fun stream(json: String) = XtreamLiveStream.fromJson(Json.parseToJsonElement(json).jsonObject)!!.archiveDays
        assertEquals(3, stream("""{"stream_id":1,"tv_archive":1,"tv_archive_duration":"3"}"""))
        assertEquals(1, stream("""{"stream_id":1,"tv_archive":"1"}"""))
        assertEquals(0, stream("""{"stream_id":1,"tv_archive":0,"tv_archive_duration":7}"""))
        assertEquals(0, stream("""{"stream_id":1}"""))
    }

    @Test
    fun readsTheServersOwnStartTimes() {
        val root = Json.parseToJsonElement(
            """{"epg_listings":[{"title":"News at noon","start":"2026-12-21 12:00:00","start_timestamp":"1797872400","stop_timestamp":"1797876000","has_archive":1},
               {"title":"Later on","start":"2026-12-21 13:00:00","start_timestamp":"1797876000","stop_timestamp":"1797879600","has_archive":0}]}""",
        )
        val shows = XtreamShortEpg.shows(root)!!
        assertEquals(listOf("2026-12-21 12:00:00", "2026-12-21 13:00:00"), shows.map { it.serverStart })
        assertEquals(listOf(true, false), shows.map { it.hasArchive })
    }

    @Test
    fun listsWhatTheArchiveStillHas() {
        val now = at("2026-12-22T12:30:00Z")
        val shows = listOf(
            show("2026-12-18T12:00:00Z", "2026-12-18T13:00:00Z"),
            show("2026-12-21T12:00:00Z", "2026-12-21T13:00:00Z"),
            show("2026-12-21T14:00:00Z", "2026-12-21T15:00:00Z", archive = false),
            show("2026-12-22T12:00:00Z", "2026-12-22T13:00:00Z"),
            show("2026-12-22T13:00:00Z", "2026-12-22T14:00:00Z"),
        )
        assertEquals(
            listOf("2026-12-22T12:00:00Z", "2026-12-21T12:00:00Z"),
            Catchup.playable(shows, now, 3).map { it.program.start.toString() },
        )
    }

    @Test
    fun writesTheArchiveLinkOnTheServersClock() {
        val zone = ZoneId.of("America/New_York")
        assertEquals(
            "2026-12-21:07-00",
            Catchup.stamp(show("2026-12-21T12:00:00Z", "2026-12-21T13:00:00Z", serverStart = "2026-12-21 07:00:00"), zone),
        )
        assertEquals("2026-12-21:07-00", Catchup.stamp(show("2026-12-21T12:00:00Z", "2026-12-21T13:00:00Z"), zone))
        val credentials = XtreamCredentials.create("http://example.com:8080", "me", "p/w")
        assertEquals(
            "http://example.com:8080/timeshift/me/p%2Fw/65/2026-12-21:07-00/42.ts",
            credentials.timeshiftUrl(42, "2026-12-21:07-00", 65, XtreamStreamFormat.MPEG_TS),
        )
    }

    @Test
    fun remindsOnceAShowIsAboutToStart() {
        val game = ProgramReminder("s", "c", "ESPN", "Game", 1_000, 2_000)
        val news = ProgramReminder("s", "c", "ESPN", "News", 3_000, 4_000)
        var set = ProgramReminders.toggle(ProgramReminders.toggle(emptyList(), news), game)
        assertEquals(listOf(game, news), set)
        assertNull(ProgramReminders.due(set, Instant.ofEpochSecond(939)))
        assertEquals(game, ProgramReminders.due(set, Instant.ofEpochSecond(940)))
        assertNull(ProgramReminders.due(set, Instant.ofEpochSecond(2_000)))
        assertEquals(listOf(news), ProgramReminders.prune(set, Instant.ofEpochSecond(2_000)))
        set = ProgramReminders.toggle(set, game.copy(title = "Renamed"))
        assertFalse(ProgramReminders.isSet(set, game))
        assertTrue(ProgramReminders.isSet(set, news))
    }

    @Test
    fun findsProgramsByTitleWithoutKeepingTheRest() {
        val xml = """<tv>
            <programme start="20261222120000 +0000" stop="20261222130000 +0000" channel="a"><title>Jeopardy!</title></programme>
            <programme start="20261222130000 +0000" stop="20261222140000 +0000" channel="a"><title>News</title></programme>
            <programme start="20261222120000 +0000" channel="b"><title>Jeopardy Masters</title></programme>
            <programme start="20261222123000 +0000" channel="b"><title>News</title></programme>
        </tv>"""
        val guide = XMLTVGuide.parse(xml.byteInputStream(), titleFilter = { it.contains("jeopardy", ignoreCase = true) })
        assertEquals(setOf("a", "b"), guide.programIds)
        assertEquals(listOf("Jeopardy!"), guide.programs("a").map { it.title })
        // Without a stop time, it ends where the next one starts, kept or not.
        assertEquals(listOf(at("2026-12-22T12:30:00Z")), guide.programs("b").map { it.end })
    }
}
