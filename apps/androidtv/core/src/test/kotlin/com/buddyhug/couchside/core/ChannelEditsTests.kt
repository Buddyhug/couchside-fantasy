package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.channels.ChannelEditException
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannel
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.GuideChoice
import com.buddyhug.couchside.core.channels.MoveMode
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.channels.moving
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** CouchsideKit's ChannelEditsTests, for the same edits on the Shield. */
class ChannelEditsTest {
    /** Three folders and six channels, one of them in a folder the source doesn't list. */
    private val list = ChannelList(
        folders = listOf(
            SourceFolder("sports", "Sports"),
            SourceFolder("news", "News"),
            SourceFolder("movies", "Movies"),
        ),
        channels = listOf(
            SourceChannel("s1", "Sports One", "10", "sports"),
            SourceChannel("s2", "Sports Two", "11", "sports"),
            SourceChannel("s3", "Sports Three", "12", "sports"),
            SourceChannel("n1", "News One", "20", "news"),
            SourceChannel("n2", "News Two", folderId = "news"),
            SourceChannel("lost", "Lost Channel", folderId = "unlisted"),
        ),
    )

    private fun applied(edits: ChannelEdits) = EditedChannelList(list, edits)

    private fun channel(id: String, edits: ChannelEdits = ChannelEdits.NONE): EditedChannel =
        checkNotNull(applied(edits).channel(id)) { "No channel $id" }

    private fun folder(id: String, edits: ChannelEdits = ChannelEdits.NONE): EditedFolder =
        checkNotNull(applied(edits).folder(id)) { "No folder $id" }

    private fun ids(channels: List<EditedChannel>) = channels.map { it.id }

    private fun invalidNumber(change: () -> Unit) =
        assertSame(ChannelEditException.InvalidNumber, assertThrows(ChannelEditException::class.java, change))

    @Test
    fun `with no edits, folders and channels come as the source gives them`() {
        val edited = applied(ChannelEdits.NONE)
        assertEquals(listOf("sports", "news", "movies"), edited.folders.map { it.id })
        assertEquals(listOf("Sports", "News", "Movies"), edited.folders.map { it.name })
        assertEquals(listOf("s1", "s2", "s3"), ids(edited.channels("sports")))
        assertTrue(edited.channels("movies").isEmpty())
        assertTrue(edited.channels("unlisted").isEmpty())
        assertTrue(edited.favorites.isEmpty())

        val s1 = channel("s1")
        assertEquals("Sports One", s1.name)
        assertEquals("10", s1.number)
        assertEquals("sports", s1.folderId)
        assertFalse(s1.isEdited)
        assertTrue(ChannelEdits().isEmpty)
    }

    @Test
    fun `hidden folders and channels are left out of what's shown, and kept for the editor`() {
        var edits = ChannelEdits.NONE.withFolderHidden("news", true).withChannelHidden("s2", true)
        val edited = applied(edits)
        assertEquals(listOf("sports", "movies"), edited.shownFolders.map { it.id })
        assertEquals(listOf(false, true, false), edited.folders.map { it.isHidden })
        assertEquals(listOf("s1", "s3"), ids(edited.shownChannels("sports")))
        assertEquals(listOf("s1", "s2", "s3"), ids(edited.channels("sports")))
        assertEquals(true, edited.channel("s2")?.isEdited)

        edits = edits.withFolderHidden("news", false).withChannelHidden("s2", false)
        assertTrue(edits.isEmpty)
    }

    @Test
    fun `hiding every folder, then showing them all again`() {
        var edits = ChannelEdits.NONE.withFoldersHidden(list.folders.map { it.id })
        assertTrue(applied(edits).shownFolders.isEmpty())
        edits = edits.withChannelsHidden(listOf("s1", "s2"))
        assertEquals(listOf("s3"), ids(applied(edits).shownChannels("sports")))

        edits = edits.withChannelsShown(listOf("s1", "s2")).withAllFoldersShown()
        assertTrue(edits.isEmpty)
    }

    @Test
    fun `a new name shows in place of the source's, and an empty one or the source's own undoes it`() {
        val sports = folder("sports")
        val s1 = channel("s1")
        var edits = ChannelEdits.NONE.withFolderName(sports, "  Game Day ").withChannelName(s1, "Sports 1 HD")
        val edited = applied(edits)
        assertEquals("Game Day", edited.folder("sports")?.name)
        assertEquals("Sports", edited.folder("sports")?.sourceName)
        assertEquals(true, edited.folder("sports")?.isEdited)
        assertEquals("Sports 1 HD", edited.channel("s1")?.name)
        assertEquals("Sports One", edited.channel("s1")?.sourceName)

        edits = edits.withFolderName(sports, " ").withChannelName(s1, "Sports One")
        assertTrue(edits.isEmpty)
    }

    @Test
    fun `a long name is cut to the longest kept, between characters as people see them`() {
        val edits = ChannelEdits.NONE.withChannelName(channel("s1"), "A".repeat(200))
        assertEquals(ChannelEdits.MAX_NAME_LENGTH, applied(edits).channel("s1")?.name?.length)

        // A thumbs up with a skin tone is one character in four chars. It's kept whole.
        val thumbsUp = "👍🏽"
        val withEmoji = ChannelEdits.NONE.withChannelName(channel("s1"), "A".repeat(59) + thumbsUp + "B")
        assertEquals("A".repeat(59) + thumbsUp, applied(withEmoji).channel("s1")?.name)
    }

    @Test
    fun `a number is up to nine digits with one dot at most, and an empty one or the source's own undoes it`() {
        val s1 = channel("s1")
        val n2 = channel("n2")
        var edits = ChannelEdits.NONE.withChannelNumber(s1, "2.1").withChannelNumber(n2, " 7 ")
        assertEquals("2.1", applied(edits).channel("s1")?.number)
        assertEquals("7", applied(edits).channel("n2")?.number)

        val s2 = channel("s2")
        for (bad in listOf("4a", "1.2.3", ".5", "5.", "-1", "1 2", "1234567890")) {
            invalidNumber { edits.withChannelNumber(s2, bad) }
        }

        edits = edits.withChannelNumber(s1, "").withChannelNumber(n2, "")
        assertTrue(edits.isEmpty)
        edits = edits.withChannelNumber(s1, "10")
        assertTrue(edits.isEmpty)
    }

    @Test
    fun `numbering channels in order from a start, which can't go negative or past nine digits`() {
        val sports = applied(ChannelEdits.NONE).channels("sports")
        val edits = ChannelEdits.NONE.withChannelsNumbered(sports.reversed(), 100)
        val edited = applied(edits)
        assertEquals(listOf("100", "101", "102"), listOf("s3", "s2", "s1").map { edited.channel(it)?.number })

        invalidNumber { edits.withChannelsNumbered(sports, -1) }
        invalidNumber { edits.withChannelsNumbered(sports, 999_999_998) }

        // Numbers that match the source's aren't kept as edits.
        assertTrue(ChannelEdits.NONE.withChannelsNumbered(sports, 10).isEmpty)
    }

    @Test
    fun `folders and channels go in the order given, and ones it leaves out follow in the source's order`() {
        var edits = ChannelEdits.NONE
            .withFolderOrder(listOf("movies", "sports", "movies"))
            .withChannelOrder(listOf("s3", "s1"), "sports")
        val edited = applied(edits)
        assertEquals(listOf("movies", "sports", "news"), edited.folders.map { it.id })
        assertEquals(listOf("s3", "s1", "s2"), ids(edited.channels("sports")))
        assertEquals(listOf("movies", "sports"), edits.folderOrder)

        edits = edits.withChannelOrder(emptyList(), "sports").withFolderOrder(emptyList())
        assertTrue(edits.isEmpty)
    }

    @Test
    fun `moving one place at a time stops at either end`() {
        val ids = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), ids.moving("a", 1))
        assertEquals(listOf("a", "b", "c"), ids.moving("a", -1))
        assertEquals(listOf("a", "c", "b"), ids.moving("b", 1))
        assertEquals(listOf("a", "b", "c"), ids.moving("c", 5))
        assertEquals(listOf("c", "a", "b"), ids.moving("c", -2))
        assertEquals(ids, ids.moving("z", 1))
    }

    @Test
    fun `in move mode, the picked-up item takes the place of the row focus lands on`() {
        var mode = MoveMode("b", listOf("a", "b", "c", "d"))
        assertFalse(mode.hasMoved)
        mode = checkNotNull(mode.movedToPlaceOf("c"))
        assertEquals(listOf("a", "c", "b", "d"), mode.order)
        mode = checkNotNull(mode.movedToPlaceOf("d"))
        assertEquals(listOf("a", "c", "d", "b"), mode.order)
        mode = checkNotNull(mode.movedToPlaceOf("a"))
        assertEquals(listOf("b", "a", "c", "d"), mode.order)
        assertNull(mode.movedToPlaceOf("b"))
        assertNull(mode.movedToPlaceOf("missing"))
        assertTrue(mode.hasMoved)
        assertEquals(listOf("a", "b", "c", "d"), mode.original)

        val rows = listOf("a", "b", "c", "d", "new")
        assertEquals(listOf("b", "a", "c", "d", "new"), mode.arranged(rows) { it })

        mode = checkNotNull(mode.movedToPlaceOf("c"))
        assertEquals(listOf("a", "c", "b", "d"), mode.order)
        mode = checkNotNull(mode.movedToPlaceOf("a"))
        assertNull(mode.movedToPlaceOf("b"))
        assertEquals(listOf("b", "a", "c", "d"), mode.order)
    }

    @Test
    fun `a channel moved to another folder shows there, after that folder's own, and no longer where it was`() {
        var edits = ChannelEdits.NONE.withChannelMoved(channel("s1"), "news")
        var edited = applied(edits)
        assertEquals(listOf("s2", "s3"), ids(edited.channels("sports")))
        assertEquals(listOf("n1", "n2", "s1"), ids(edited.channels("news")))
        assertEquals("news", edited.channel("s1")?.folderId)
        assertEquals("sports", edited.channel("s1")?.sourceFolderId)
        assertEquals(true, edited.channel("s1")?.isEdited)

        edits = edits.withChannelOrder(listOf("s1", "n1"), "news")
        edited = applied(edits)
        assertEquals(listOf("s1", "n1", "n2"), ids(edited.channels("news")))

        // Moving it back to its own folder undoes the move.
        val moved = checkNotNull(edited.channel("s1"))
        edits = edits.withChannelMoved(moved, "sports")
        assertTrue(edits.channelFolders.isEmpty())
        assertEquals(listOf("s1", "s2", "s3"), ids(applied(edits).channels("sports")))
        assertEquals(listOf("n1", "n2"), ids(applied(edits).channels("news")))
    }

    @Test
    fun `a channel moved to a folder the source stops listing goes back to its own, and one in no folder shows where it's moved`() {
        val edits = ChannelEdits.NONE
            .withChannelMoved(channel("s1"), "movies")
            .withChannelMoved(channel("lost"), "news")
        assertEquals(listOf("s1"), ids(applied(edits).channels("movies")))
        assertEquals(listOf("n1", "n2", "lost"), ids(applied(edits).channels("news")))

        val withoutMovies = ChannelList(list.folders.take(2), list.channels)
        val edited = EditedChannelList(withoutMovies, edits)
        assertEquals(listOf("s1", "s2", "s3"), ids(edited.channels("sports")))
        assertEquals("sports", edited.channel("s1")?.folderId)
        // The move is kept, in case the folder comes back.
        assertEquals("movies", edits.channelFolders["s1"])
    }

    @Test
    fun `favorites keep their order, show from hidden folders, and skip channels the source has dropped`() {
        var edits = ChannelEdits.NONE
            .withFavorite("n1", true)
            .withFavorite("dropped", true)
            .withFavorite("s2", true)
            .withFavorite("n1", true)
            .withFolderHidden("news", true)
        var edited = applied(edits)
        assertEquals(listOf("n1", "s2"), ids(edited.favorites))
        assertEquals(listOf("n1", "s2"), ids(edited.shownFavorites))
        assertEquals(true, edited.channel("n1")?.isFavorite)
        assertEquals(false, edited.channel("n1")?.isEdited)

        edits = edits.withFavoriteOrder(listOf("s2", "n1", "s3"))
        assertEquals(listOf("s2", "n1", "dropped"), edits.favorites)

        edits = edits.withChannelHidden("s2", true)
        edited = applied(edits)
        assertEquals(listOf("s2", "n1"), ids(edited.favorites))
        assertEquals(listOf("n1"), ids(edited.shownFavorites))

        edits = edits.withFavorite("n1", false)
        assertEquals(listOf("s2", "dropped"), edits.favorites)
    }

    @Test
    fun `a guide picked by hand is kept, and clearing it goes back to the source's`() {
        var edits = ChannelEdits.NONE
            .withGuide(GuideChoice.GuideChannel("biggame.example"), "s1")
            .withGuide(GuideChoice.NoGuide, "s2")
            .withGuide(GuideChoice.Channel("n1"), "n2")
        val edited = applied(edits)
        assertEquals(GuideChoice.GuideChannel("biggame.example"), edited.channel("s1")?.guide)
        assertEquals(GuideChoice.NoGuide, edited.channel("s2")?.guide)
        assertEquals(true, edited.channel("n2")?.isEdited)
        assertNull(edited.channel("s3")?.guide)

        for (id in listOf("s1", "s2", "n2")) {
            edits = edits.withGuide(null, id)
        }
        assertTrue(edits.isEmpty)
    }

    @Test
    fun `undoing a channel's changes keeps it a favorite, and undoing a folder's keeps its channels' own`() {
        val s1 = channel("s1")
        var edits = ChannelEdits.NONE
            .withChannelName(s1, "Renamed")
            .withChannelNumber(s1, "99")
            .withChannelMoved(s1, "news")
            .withChannelHidden("s1", true)
            .withGuide(GuideChoice.NoGuide, "s1")
            .withFavorite("s1", true)
        val sports = folder("sports")
        edits = edits
            .withFolderName(sports, "Game Day")
            .withFolderHidden("sports", true)
            .withChannelOrder(listOf("s3", "s2"), "sports")
            .withChannelHidden("s3", true)

        edits = edits.withChannelReset(channel("s1", edits))
        val undone = channel("s1", edits)
        assertFalse(undone.isEdited)
        assertTrue(undone.isFavorite)
        assertEquals(listOf("s1"), edits.favorites)

        edits = edits.withFolderReset(folder("sports", edits))
        assertFalse(folder("sports", edits).isEdited)
        assertEquals(listOf("s1", "s2", "s3"), ids(applied(edits).channels("sports")))
        assertEquals(setOf("s3"), edits.hiddenChannels)
    }

    @Test
    fun `edits are kept as JSON that leaves out what's unchanged, and read back the same`() {
        assertEquals("{}", ChannelEdits.NONE.toStorageBytes().decodeToString())

        val s1 = channel("s1")
        val edits = ChannelEdits.NONE
            .withFolderHidden("news", true)
            .withChannelsHidden(listOf("s3", "s2"))
            .withChannelName(s1, "Sports 1 HD")
            .withChannelNumber(s1, "2.1")
            .withFolderOrder(listOf("movies"))
            .withChannelOrder(listOf("s3"), "sports")
            .withChannelMoved(channel("n1"), "sports")
            .withFavorite("n1", true)
            .withGuide(GuideChoice.GuideChannel("news.example"), "n2")
            .withGuide(GuideChoice.NoGuide, "s2")

        val data = edits.toStorageBytes()
        assertEquals(edits, ChannelEdits.fromStorageBytes(data))
        val json = data.decodeToString()
        assertTrue(json.contains(""""hiddenChannels":["s2","s3"]"""), json)
        assertTrue(json.contains(""""s2":{"noGuide":{}}"""), json)
        assertTrue(json.contains(""""n2":{"guideChannel":{"id":"news.example"}}"""), json)
        assertFalse(json.contains("folderNames"), json)
    }

    @Test
    fun `edits saved with fewer fields, as an older version would, still read`() {
        val saved = """{"favorites":["s1"],"guides":{"s2":{"noGuide":{}}},"hiddenFolders":["news"]}"""
        val edits = ChannelEdits.fromStorageBytes(saved.encodeToByteArray())
        assertEquals(setOf("news"), edits.hiddenFolders)
        assertEquals(listOf("s1"), edits.favorites)
        assertEquals(GuideChoice.NoGuide, edits.guides["s2"])
        assertTrue(edits.channelNames.isEmpty())
    }

    @Test
    fun `edits too big to keep aren't kept`() {
        val edits = ChannelEdits.NONE.withChannelsHidden((0 until 30_000).map { "channel-$it" })
        assertSame(ChannelEditException.TooLarge, assertThrows(ChannelEditException::class.java) { edits.toStorageBytes() })
    }

    // Only on the Shield.

    @Test
    fun `a guide picked in a way a newer version knows is left out, and the rest still reads`() {
        val saved = """{"guides":{"s1":{"somethingNew":{"id":"x"}},"s2":{"channel":{"id":"n1"}}},"favorites":["s1"]}"""
        val edits = ChannelEdits.fromStorageBytes(saved.encodeToByteArray())
        assertEquals(mapOf("s2" to GuideChoice.Channel("n1")), edits.guides)
        assertEquals(listOf("s1"), edits.favorites)
    }

    @Test
    fun `edits that aren't JSON, or have the wrong shape, can't be read`() {
        for (saved in listOf("", "not json", "[]", """{"favorites":"s1"}""", """{"favorites":[1]}""", """{"folderNames":{"a":null}}""")) {
            assertThrows(IllegalArgumentException::class.java, { ChannelEdits.fromStorageBytes(saved.encodeToByteArray()) }, saved)
        }
    }
}
