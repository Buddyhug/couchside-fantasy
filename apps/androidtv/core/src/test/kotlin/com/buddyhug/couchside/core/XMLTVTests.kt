package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.m3u.M3UChannel
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.m3u.M3UPlaylist
import com.buddyhug.couchside.core.xmltv.MatchKey
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import com.buddyhug.couchside.core.xmltv.XMLTVTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPOutputStream

class XMLTVGuideTest {
    private fun fixture() = Fixture.data("xmltv/channels-dvr.xml")

    private fun playlist() = M3UPlaylist.parse(Fixture.data("m3u/channels-dvr.m3u"), "http://dvr.example.com:8089/devices/ANY/channels.m3u")

    @Test
    fun `reads the channels - ids, display names and icons`() {
        val guide = XMLTVGuide.parse(fixture())
        assertEquals(listOf("2.1", "4.1", "biggame.example", "weather.example", "movies.example"), guide.channels.map { it.id })
        assertEquals(listOf("2.1 WAAA", "WAAA"), guide.channels[0].names)
        assertEquals("http://dvr.example.com:8089/tmc/Images/waaa.png", guide.channels[0].iconUrl)
        // A relative icon has nothing to resolve against.
        assertNull(guide.channels[3].iconUrl)
    }

    @Test
    fun `reads a channel's programs in start order`() {
        assertEquals(
            listOf(
                Sunday.pregame,
                Sunday.game,
                Sunday.highlights,
                GuideProgram("Local News", start = Sunday.at(22), end = Sunday.at(22, 30)),
            ),
            XMLTVGuide.parse(fixture()).programs("4.1"),
        )
    }

    @Test
    fun `reads time zones, entities, CDATA, the first title, and a missing stop time`() {
        val guide = XMLTVGuide.parse(fixture())
        assertEquals(
            listOf(
                GuideProgram("Hometown News & Weather", "The morning's stories, and the week ahead.", Sunday.at(17), Sunday.at(18)),
                // No stop time: it ends when the next program starts.
                GuideProgram("Cooking at Home", start = Sunday.at(18), end = Sunday.at(19)),
                GuideProgram("Afternoon Movie", "A film for a <quiet> Sunday.", Sunday.at(19), Sunday.at(20)),
            ),
            guide.programs("2.1"),
        )
        // No zone means UTC.
        assertEquals(listOf(GuideProgram("Weather All Day", start = Sunday.at(0), end = Sunday.at(24))), guide.programs("weather.example"))
    }

    @Test
    fun `keeps only the programs that overlap the window`() {
        val guide = XMLTVGuide.parse(fixture(), TimeWindow(Sunday.at(18), Sunday.at(21)))
        assertEquals(listOf(Sunday.game), guide.programs("4.1"))
        assertEquals(listOf("Cooking at Home", "Afternoon Movie"), guide.programs("2.1").map { it.title })
        assertEquals(listOf("Sunday Football All Day"), guide.programs("biggame.example").map { it.title })
    }

    @Test
    fun `a program without a stop time ends when the next starts, even when that one is outside the window`() {
        // Cooking at Home has no stop time, and Afternoon Movie, which ends it, starts as the window ends.
        val guide = XMLTVGuide.parse(fixture(), TimeWindow(Sunday.at(18), Sunday.at(19)))
        assertEquals(listOf(GuideProgram("Cooking at Home", start = Sunday.at(18), end = Sunday.at(19))), guide.programs("2.1"))
    }

    @Test
    fun `a program without a stop time that ended before the window is left out`() {
        val xml = """
            <tv>
              <programme start="20261213120000 +0000" channel="a"><title>Morning</title></programme>
              <programme start="20261213130000 +0000" stop="20261213140000 +0000" channel="a"><title>Lunch</title></programme>
              <programme start="20261213180000 +0000" stop="20261213190000 +0000" channel="a"><title>Evening</title></programme>
            </tv>
        """.trimIndent()
        val guide = XMLTVGuide.parse(xml.toByteArray(), TimeWindow(Sunday.at(17), Sunday.at(20)))
        assertEquals(listOf("Evening"), guide.programs("a").map { it.title })
    }

    @Test
    fun `matches playlist channels by tvg-id, by tvg-id in another case, and by name`() {
        val guide = XMLTVGuide.parse(fixture())
        val channels = playlist().channels
        assertEquals(listOf("2.1", "4.1", "biggame.example", "weather.example"), channels.map { guide.channelId(it) })
        assertEquals(Sunday.pregame, guide.programs(channels[1]).first())
    }

    @Test
    fun `matches names regardless of case, spaces, punctuation and a trailing HD`() {
        val guide = XMLTVGuide.parse(fixture())
        fun id(name: String, guideName: String? = null) =
            guide.channelId(M3UChannel(id = 0, name = name, url = "http://a.example.com/1.m3u8", guideName = guideName))
        assertEquals("movies.example", id("Movie Vault HD"))
        assertEquals("movies.example", id("movie-vault"))
        assertEquals("2.1", id("Something Else", guideName = "WAAA"))
        assertNull(id("Movie"))
    }

    @Test
    fun `matches a tvg-id that only programs use, with no channel element`() {
        val guide = XMLTVGuide.parse(fixture())
        val channel = M3UChannel(id = 0, name = "Elsewhere", url = "http://a.example.com/1.m3u8", guideId = "nowhere.example")
        assertEquals(listOf("A Channel Without a Channel Element"), guide.programs(channel).map { it.title })
    }

    @Test
    fun `a name whose last word only looks like HD keeps it - WSD isn't W`() {
        assertEquals(listOf("espnhd", "espn"), MatchKey.keys("ESPN HD"))
        assertEquals(listOf("foxsports14k", "foxsports1"), MatchKey.keys("Fox Sports 1 (4K)"))
        assertEquals(listOf("wsd"), MatchKey.keys("WSD"))
        assertEquals(emptyList<String>(), MatchKey.keys(" -- "))
    }

    @Test
    fun `a guide cut off partway keeps what came before the break`() {
        val text = Fixture.text("xmltv/channels-dvr.xml")
        val guide = XMLTVGuide.parse(text.substring(0, text.indexOf("Late High")).toByteArray())
        assertEquals(listOf(Sunday.pregame, Sunday.game), guide.programs("4.1"))
        assertEquals(5, guide.channels.size)
    }

    @ParameterizedTest
    @ValueSource(strings = ["<html><body>Sign in</body></html>", "{\"error\":\"not found\"}", ""])
    fun `a web page, JSON or nothing isn't a guide`(text: String) {
        assertEquals(M3UException.NotAGuide, assertThrows<M3UException> { XMLTVGuide.parse(text.toByteArray()) })
    }

    @Test
    fun `a gzip-compressed guide is read as it comes`() {
        // The Apple TV app turns these down; the Shield reads them.
        val compressed = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(fixture()) } }.toByteArray()
        val guide = XMLTVGuide.parse(compressed)
        assertEquals(5, guide.channels.size)
        assertEquals(XMLTVGuide.parse(fixture()).programs("4.1"), guide.programs("4.1"))
    }

    @Test
    fun `broken gzip data isn't a guide`() {
        assertEquals(
            M3UException.NotAGuide,
            assertThrows<M3UException> { XMLTVGuide.parse(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00, 0x00)) },
        )
    }

    @Test
    fun `an external entity is never fetched`() {
        val xml = """
            <?xml version="1.0"?>
            <!DOCTYPE tv [<!ENTITY secret SYSTEM "file:///etc/hostname">]>
            <tv><channel id="a"><display-name>&secret;Channel A</display-name></channel></tv>
        """.trimIndent()
        val guide = XMLTVGuide.parse(xml.toByteArray())
        assertEquals(listOf("a"), guide.channels.map { it.id })
        assertEquals(listOf("Channel A"), guide.channels[0].names)
    }

    @Test
    fun `keeps a big guide down to the window - 200 channels of a whole day, 6 hours kept`() {
        val xml = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv>\n")
        for (channel in 0 until 200) {
            xml.append("<channel id=\"c$channel\"><display-name>Channel $channel</display-name></channel>\n")
        }
        // 72 programs of 20 minutes each, from midnight to midnight.
        for (channel in 0 until 200) {
            for (slot in 0 until 72) {
                val start = Sunday.at(0, slot * 20)
                val end = Sunday.at(0, slot * 20 + 20)
                xml.append("<programme start=\"${stamp(start)}\" stop=\"${stamp(end)}\" channel=\"c$channel\">")
                xml.append("<title>Show $slot</title></programme>\n")
            }
        }
        xml.append("</tv>\n")
        val guide = XMLTVGuide.parse(xml.toString().toByteArray(), TimeWindow(Sunday.at(12), Sunday.at(18)))
        assertEquals(200, guide.channels.size)
        for (channel in listOf(0, 99, 199)) {
            val programs = guide.programs("c$channel")
            assertEquals(18, programs.size)
            assertEquals(Sunday.at(12), programs.first().start)
            assertEquals(Sunday.at(18), programs.last().end)
        }
    }

    /** `20261213180000 +0000` for a date. */
    private fun stamp(date: Instant): String =
        DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC).format(date) + " +0000"
}

class XMLTVTimeTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "20261213180000 +0000",
            "20261213180000",
            "202612131800",
            "20261213180000+0000",
            "20261213130000 -0500",
            "20261213190000 +01:00",
            "20261213190000 +01",
            "20261213180000 Z",
            "20261213180000 UTC",
            "20261213180000 GMT",
            "20261213130000 EST",
        ],
    )
    fun `reads the zone as an offset, with or without a colon, and no zone as UTC`(text: String) {
        assertEquals(Sunday.at(18), XMLTVTime.date(text))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "2026-12-13 18:00",
            "20261313180000 +0000",
            "20261213250000 +0000",
            "20261213180000 +5",
            "20261213180000 +1:00",
            "2026121318",
            "",
        ],
    )
    fun `turns down malformed times`(text: String) {
        assertNull(XMLTVTime.date(text))
    }

    @Test
    fun `counts days from 1970 the way the calendar does`() {
        assertEquals(0, XMLTVTime.daysFromCivil(1970, 1, 1))
        assertEquals(-1, XMLTVTime.daysFromCivil(1969, 12, 31))
        assertEquals(11_017, XMLTVTime.daysFromCivil(2000, 3, 1))
        assertEquals(20_800, XMLTVTime.daysFromCivil(2026, 12, 13))
    }
}
