package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.SearchMatch
import com.buddyhug.couchside.core.channels.SearchQuery
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.channels.search
import com.buddyhug.couchside.core.channels.searchFolders
import com.buddyhug.couchside.core.channels.searchKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Finding channels and folders by name or number, as Live TV shows them. */
class ChannelSearchTest {
    /** Four folders and eleven made-up channels, one of them in a folder the source doesn't list. */
    private val list = ChannelList(
        folders = listOf(
            SourceFolder("us", "US| Entertainment"),
            SourceFolder("sports", "US| Sports"),
            SourceFolder("news", "News"),
            SourceFolder("intl", "International"),
        ),
        channels = listOf(
            SourceChannel("ae", "A&E", "118", "us"),
            SourceChannel("fox5", "FOX 5 New York", "5", "us"),
            SourceChannel("espn", "ESPN", "206", "sports"),
            SourceChannel("espn2", "ESPN 2", "209", "sports"),
            SourceChannel("usespn", "US: ESPN HD", folderId = "sports"),
            SourceChannel("espnews", "ESPNews", "207", "sports"),
            SourceChannel("foxnews", "Fox News Channel", "360", "news"),
            SourceChannel("tele", "Télé-Québec", "2.1", "intl"),
            SourceChannel("bein", "beIN Sports", folderId = "intl"),
            SourceChannel("ch5", "Channel 5 HD", "55", "intl"),
            SourceChannel("lost", "Lost ESPN", folderId = "unlisted"),
        ),
    )

    private fun found(text: String, edits: ChannelEdits = ChannelEdits.NONE): List<String> =
        EditedChannelList(list, edits).search(SearchQuery(text)).map { it.channel.id }

    private fun foundFolders(text: String, edits: ChannelEdits = ChannelEdits.NONE): List<String> =
        EditedChannelList(list, edits).searchFolders(SearchQuery(text)).map { it.folder.id }

    private fun edited(edits: ChannelEdits = ChannelEdits.NONE) = EditedChannelList(list, edits)

    @Test
    fun `names are cut down to lowercase words, without accents or punctuation`() {
        assertEquals("us espn 2 hd", searchKey("US| ESPN-2 (HD)"))
        assertEquals("tele quebec", searchKey("Télé-Québec"))
        assertEquals("a e", searchKey("  A&E  "))
        // Full-width letters and small raised ones, as some playlists write them.
        assertEquals("espnhd", searchKey("ＥＳＰＮᴴᴰ"))
        assertEquals("", searchKey(" !! | "))
    }

    @Test
    fun `a name matches by how much of it was typed`() {
        val espn = SearchQuery("espn")
        assertEquals(SearchMatch.NAME, espn.match("ESPN"))
        assertEquals(SearchMatch.START, espn.match("ESPN 2"))
        assertEquals(SearchMatch.START, espn.match("ESPNews"))
        assertEquals(SearchMatch.WORD, espn.match("US: ESPN HD"))
        assertEquals(SearchMatch.WORDS, SearchQuery("news fox").match("Fox News Channel"))
        assertEquals(SearchMatch.PART, SearchQuery("espn2").match("ESPN 2"))
        assertEquals(SearchMatch.PART, SearchQuery("ae").match("A&E"))
        assertEquals(SearchMatch.PART, SearchQuery("spn").match("ESPN"))
        assertEquals(SearchMatch.NAME, SearchQuery("TELE QUEBEC").match("Télé-Québec"))
        assertNull(SearchQuery("cnn").match("ESPN"))
        assertNull(SearchQuery("news cnn").match("Fox News Channel"))
    }

    @Test
    fun `a number finds the channel with that number before any name`() {
        assertEquals(SearchMatch.NUMBER, SearchQuery("206").match("ESPN", "206"))
        assertEquals(SearchMatch.NUMBER, SearchQuery(" 2.1 ").match("Télé-Québec", "2.1"))
        assertNull(SearchQuery("20").match("ESPN", "206"))
        assertEquals(listOf("fox5", "ch5"), found("5"))
    }

    @Test
    fun `nothing typed finds nothing`() {
        assertTrue(SearchQuery(" - ").isEmpty)
        assertFalse(SearchQuery("a").isEmpty)
        assertTrue(found("").isEmpty())
        assertTrue(found(" | ").isEmpty())
        assertTrue(foundFolders("").isEmpty())
    }

    @Test
    fun `best matches come first, then Live TV's order`() {
        // The channel in a folder the source doesn't list shows nowhere, so it isn't found.
        assertEquals(listOf("espn", "espn2", "espnews", "usespn"), found("espn"))
        // Fox 5 New York has "new", not "news".
        assertEquals(listOf("foxnews"), found("news fox"))
    }

    @Test
    fun `equal matches follow the folders' order and each folder's order`() {
        assertEquals(listOf("fox5", "foxnews"), found("fox"))
        val reordered = ChannelEdits.NONE
            .withFolderOrder(listOf("news", "us", "sports", "intl"))
        assertEquals(listOf("foxnews", "fox5"), found("fox", reordered))
        val channelsReordered = ChannelEdits.NONE.withChannelOrder(listOf("espnews", "espn", "espn2", "usespn"), "sports")
        assertEquals(listOf("espn", "espnews", "espn2", "usespn"), found("espn", channelsReordered))
    }

    @Test
    fun `favorites come first among equal matches`() {
        val edits = ChannelEdits.NONE.withFavorite("espnews", true)
        assertEquals(listOf("espn", "espnews", "espn2", "usespn"), found("espn", edits))
    }

    @Test
    fun `hidden channels and the channels in hidden folders aren't found, unless they're favorites`() {
        assertEquals(listOf("espn", "espnews", "usespn"), found("espn", ChannelEdits.NONE.withChannelHidden("espn2", true)))
        val folderHidden = ChannelEdits.NONE.withFolderHidden("sports", true)
        assertTrue(found("espn", folderHidden).isEmpty())
        val favorite = folderHidden.withFavorite("espn2", true)
        val results = edited(favorite).search(SearchQuery("espn"))
        assertEquals(listOf("espn2"), results.map { it.channel.id })
        // Its folder comes with it, hidden as it is.
        assertEquals("sports", results.single().folder?.id)
        assertTrue(results.single().folder?.isHidden == true)
        // A hidden favorite stays hidden.
        assertTrue(found("espn", favorite.withChannelHidden("espn2", true)).isEmpty())
    }

    @Test
    fun `a renamed channel is found by both names, and a renumbered one by its new number`() {
        val channel = checkNotNull(edited().channel("usespn"))
        val renamed = ChannelEdits.NONE.withChannelName(channel, "Sports Center")
        assertEquals(listOf("usespn"), found("sports center", renamed))
        assertEquals(listOf("espn", "espn2", "espnews", "usespn"), found("espn", renamed))
        val renumbered = ChannelEdits.NONE.withChannelNumber(channel, "2")
        assertEquals(SearchMatch.NUMBER, edited(renumbered).search(SearchQuery("2")).first().match)
        assertEquals("usespn", found("2", renumbered).first())
    }

    @Test
    fun `a moved channel is found in the folder it was moved to`() {
        val channel = checkNotNull(edited().channel("bein"))
        val moved = ChannelEdits.NONE.withChannelMoved(channel, "sports")
        val result = edited(moved).search(SearchQuery("bein")).single()
        assertEquals("sports", result.folder?.id)
        // Moved out of a hidden folder, it's found; moved into one, it isn't.
        assertEquals(listOf("bein"), found("bein", moved.withFolderHidden("intl", true)))
        assertTrue(found("bein", moved.withFolderHidden("sports", true)).isEmpty())
    }

    @Test
    fun `folders are found by their names, and hidden ones aren't`() {
        assertEquals(listOf("sports"), foundFolders("sports"))
        assertEquals(listOf("us", "sports"), foundFolders("us"))
        assertEquals(listOf("news"), foundFolders("news"))
        assertTrue(foundFolders("sports", ChannelEdits.NONE.withFolderHidden("sports", true)).isEmpty())
        val folder = checkNotNull(edited().folder("intl"))
        val renamed = ChannelEdits.NONE.withFolderName(folder, "World")
        assertEquals(listOf("intl"), foundFolders("world", renamed))
        assertEquals(listOf("intl"), foundFolders("international", renamed))
        // Numbers are for channels.
        assertTrue(foundFolders("5").isEmpty())
    }
}
