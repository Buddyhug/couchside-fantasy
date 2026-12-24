package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.ProviderCapacity
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.xtream.XtreamAccount
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ChannelFilterTest {
    private val list = ChannelList(
        folders = listOf(
            SourceFolder("1", "US | Sports"),
            SourceFolder("2", "XXX Adults"),
            SourceFolder("3", "FR | Cinéma"),
            SourceFolder("4", "Kids"),
            SourceFolder("5", "[UK] News"),
        ),
        channels = listOf(
            SourceChannel("a", "ESPN", folderId = "1"),
            SourceChannel("b", "Hot Channel", folderId = "2"),
            SourceChannel("c", "Canal+", folderId = "3"),
            SourceChannel("d", "Adult Swim", folderId = "4"),
            SourceChannel("e", "Playboy TV", folderId = "4"),
            SourceChannel("f", "BBC News", folderId = "5"),
        ),
    )

    @Test
    fun `adult folders and channels are left out by default`() {
        val filtered = ChannelFilter().apply(list)
        assertEquals(listOf("1", "3", "4", "5"), filtered.folders.map { it.id })
        assertEquals(listOf("a", "c", "d", "f"), filtered.channels.map { it.id })
    }

    @Test
    fun `adult swim is a cartoon channel`() {
        assertFalse(ChannelFilter.isAdult("Adult Swim"))
        assertFalse(ChannelFilter.isAdult("US | Adult Swim HD"))
        assertTrue(ChannelFilter.isAdult("Adults Only"))
        assertTrue(ChannelFilter.isAdult("18+ Movies"))
        assertTrue(ChannelFilter.isAdult("VOD - XXX"))
        assertFalse(ChannelFilter.isAdult("Sports 18"))
    }

    // The names are looked over before the patterns see them, which can't change what they say.
    @Test
    fun `a name is adult when the patterns say so`() {
        val adult = Regex(
            """(?i)(?<![a-z])(xxx|porn\w*|adults?|for adults|18\s*\+|\+\s*18|erotic\w*|hustler|brazzers|playboy|redlight|private spice)(?![a-z])""",
        )
        val adultSwim = Regex("""(?i)adult\s*swim""")
        val words = listOf(
            "XXX", "xxx", "Xx", "Porno", "PORN", "adult", "Adults", "ADULT  SWIM", "Adult Swim", "18", "+18", "18 +", "Erotica", "Hustler", "Brazzers",
            "playboy", "Playboy TV", "RedLight", "Private Spice", "private", "US", "ESPN", "HD", "Sport 1", "x", "p", "18+", "é", "|", "1", "+", "",
        )
        val random = Random(18)
        repeat(20_000) {
            val name = List(random.nextInt(1, 5)) { words.random(random) }.joinToString(listOf(" ", "", "-", " | ").random(random))
            assertEquals(adult.containsMatchIn(adultSwim.replace(name, " ")), ChannelFilter.isAdult(name), name)
        }
    }

    @Test
    fun `english only keeps unmarked and english folders`() {
        val filter = ChannelFilter(hideAdult = true, keepCountries = ChannelFilter.ENGLISH)
        val filtered = filter.apply(list)
        assertEquals(listOf("1", "4", "5"), filtered.folders.map { it.id })
        assertEquals(listOf("a", "d", "f"), filtered.channels.map { it.id })
    }

    @Test
    fun `country marks`() {
        assertEquals("US", ChannelFilter.countryMark("US | Sports"))
        assertEquals("UK", ChannelFilter.countryMark("UK: Entertainment"))
        assertEquals("FR", ChannelFilter.countryMark("[FR] Sport"))
        assertEquals("AR", ChannelFilter.countryMark("|AR| MBC"))
        assertEquals("DE", ChannelFilter.countryMark("DE - Bundesliga"))
        assertEquals("USA", ChannelFilter.countryMark("USA ★ Locals"))
        assertEquals("ESP", ChannelFilter.countryMark("ESP | LaLiga"))
        // Leagues, networks and plain names aren't countries.
        assertNull(ChannelFilter.countryMark("NFL | Game Pass"))
        assertNull(ChannelFilter.countryMark("NBA | League Pass"))
        assertNull(ChannelFilter.countryMark("PPV | Events"))
        assertNull(ChannelFilter.countryMark("BT | Sport"))
        assertNull(ChannelFilter.countryMark("Sports"))
        assertNull(ChannelFilter.countryMark("USA Network"))
        assertNull(ChannelFilter.countryMark("TV | Locals"))
    }

    @Test
    fun `a filter that hides nothing gives the same list`() {
        assertSame(list, ChannelFilter.OFF.apply(list))
        val clean = ChannelList(listOf(SourceFolder("1", "Sports")), listOf(SourceChannel("a", "ESPN", folderId = "1")))
        assertSame(clean, ChannelFilter().apply(clean))
    }

    @Test
    fun `folders filter`() {
        val kept = ChannelFilter(keepCountries = ChannelFilter.ENGLISH).folders(list.folders)
        assertEquals(listOf("US | Sports", "Kids", "[UK] News"), kept.map { it.name })
    }
}

class ProviderCapacityTest {
    private fun account(active: Int?, max: Int?) = XtreamAccount(
        isAuthorized = true,
        status = "Active",
        expiresAt = null,
        isTrial = false,
        activeConnections = active,
        maxConnections = max,
        allowedOutputFormats = emptyList(),
        serverTimeZone = null,
    )

    @Test
    fun `full when every stream is in use`() {
        assertTrue(ProviderCapacity.isFull(account(2, 2)))
        assertFalse(ProviderCapacity.isFull(account(1, 2)))
        assertTrue(ProviderCapacity.isFull(account(3, 2)))
    }

    @Test
    fun `this TV's own stream frees up when it switches`() {
        assertFalse(ProviderCapacity.isFull(account(1, 1), ownStreams = 1))
        assertTrue(ProviderCapacity.isFull(account(2, 1), ownStreams = 1))
        assertFalse(ProviderCapacity.isFull(account(2, 2), ownStreams = 1))
    }

    @Test
    fun `never full when the account doesn't say`() {
        assertFalse(ProviderCapacity.isFull(account(null, 2)))
        assertFalse(ProviderCapacity.isFull(account(5, null)))
        assertFalse(ProviderCapacity.isFull(account(5, 0)))
        assertNull(ProviderCapacity.usage(account(null, 2)))
        assertEquals("2 of 2 streams in use", ProviderCapacity.usage(account(2, 2)))
        assertEquals("1 of 1 stream in use", ProviderCapacity.usage(account(1, 1)))
    }

    @Test
    fun `name keys match across providers`() {
        assertEquals("espn2", ProviderCapacity.nameKey("US | ESPN 2 FHD"))
        assertEquals("espn2", ProviderCapacity.nameKey("ESPN2 HD"))
        assertEquals("espn2", ProviderCapacity.nameKey("[USA] ESPN 2 ᴴᴰ"))
        assertEquals("nflredzone", ProviderCapacity.nameKey("NFL RedZone 4K"))
        assertEquals("nflredzone", ProviderCapacity.nameKey("US: NFL Red Zone (1080p)"))
        assertEquals("fox5newyork", ProviderCapacity.nameKey("FOX 5 New York HD"))
        assertEquals("", ProviderCapacity.nameKey("HD"))
    }

    private data class Ch(val name: String, val guide: String? = null)

    @Test
    fun `same channel prefers the guide id, then the name`() {
        val candidates = listOf(Ch("ESPN 2"), Ch("US | ESPN FHD"), Ch("Sports One", "espn.us"))
        fun find(name: String, guide: String?) =
            ProviderCapacity.sameChannel(name, guide, candidates.asSequence(), { it.name }, { it.guide })
        assertEquals(Ch("Sports One", "espn.us"), find("ESPN HD", "ESPN.us"))
        assertEquals(Ch("US | ESPN FHD"), find("ESPN HD", null))
        assertEquals(Ch("US | ESPN FHD"), find("ESPN HD", "unknown.id"))
        assertNull(find("ESPNU", null))
        assertNull(find("HD", null))
    }

    @Test
    fun `buffer profiles step around and default to balanced`() {
        assertEquals(BufferProfile.BALANCED, BufferProfile.fromKey(null))
        assertEquals(BufferProfile.STEADY, BufferProfile.fromKey("steady"))
        assertEquals(BufferProfile.BALANCED, BufferProfile.LOW_LATENCY.next())
        for (profile in BufferProfile.entries) {
            assertTrue(profile.bufferForPlaybackMs <= profile.minBufferMs)
            assertTrue(profile.minBufferMs <= profile.maxBufferMs)
            assertTrue(profile.targetBufferBytes <= 48 * 1024 * 1024)
        }
    }
}
