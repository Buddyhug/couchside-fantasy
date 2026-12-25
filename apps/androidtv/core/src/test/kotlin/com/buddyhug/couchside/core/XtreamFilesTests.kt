package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamEpisode
import com.buddyhug.couchside.core.xtream.XtreamFiles
import com.buddyhug.couchside.core.xtream.XtreamFileKind
import com.buddyhug.couchside.core.xtream.XtreamLiveStream
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamSeriesInfo
import com.buddyhug.couchside.core.xtream.XtreamVodInfo
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.Duration
import java.time.Instant

class XtreamFilesTest {
    @TempDir
    lateinit var temp: File

    private val clock = TestClock(Instant.parse("2026-12-24T18:00:00Z"))
    private val folder by lazy { File(temp, "lists") }
    private val files by lazy { XtreamFiles(folder) { clock.now } }

    private val channels = listOf(
        XtreamLiveStream(101, "US: Sports 1 ⁴ᴷ", 1, "http://logos.example.com/1.png", "sports1.us", "12", archiveDays = 7),
        XtreamLiveStream(-7, "", null, null, null, null),
        XtreamLiveStream(Int.MAX_VALUE, "US: Sports 1 ⁴ᴷ", -1, "http://logos.example.com/2.png", "sports1.us", "12"),
        XtreamLiveStream(Int.MIN_VALUE, "Noticias: Ñ 🏈", Int.MAX_VALUE, null, "", "12"),
    )
    private val movies = listOf(
        XtreamVodStream(1, "A Movie", "http://logos.example.com/m.jpg", "8.1", "3", "mkv", 1_766_000_000),
        XtreamVodStream(2, "Another", null, null, null, null, null),
        XtreamVodStream(3, "A Third", null, "8.1", "3", "mkv", Long.MIN_VALUE),
    )
    private val shows = listOf(
        XtreamSeries(9, "A Show", "http://a.example.com/c", "http://a.example.com/b", "Plot\nthat goes on. ".repeat(40), "Drama", "One, Two", "Three", "7", "2020-01-02", "5", 1_766_000_000),
        XtreamSeries(10, "Another"),
    )
    private val movie = XtreamVodInfo("Plot", "Drama", "One, Two", "Three", "2020-01-02", "01:40:00", "http://a.example.com/b", "mkv", "http://a.example.com/w")
    private val show = XtreamSeriesInfo(
        plot = "Plot",
        backdropUrl = "http://a.example.com/b",
        episodesBySeason = mapOf(
            0 to emptyList(),
            2 to listOf(XtreamEpisode("77", 1, "First", 2, "mkv", "Plot", "00:42:00", "http://a.example.com/1"), XtreamEpisode("x8", 2, "Second", 2)),
            1 to listOf(XtreamEpisode("5", 1, "First", 1)),
        ),
    )
    private val categories = listOf(XtreamCategory("12", "US| SPORTS"), XtreamCategory("13", "★ News"))

    @Test
    fun `each kind of list comes back as it went in`() {
        files.write(XtreamFileKind.CHANNELS, "s1", "12", channels, "s3cret")
        files.write(XtreamFileKind.CHANNELS, "s1", null, channels.reversed(), "s3cret")
        files.write(XtreamFileKind.MOVIES, "s1", "12", movies, "s3cret")
        files.write(XtreamFileKind.SHOWS, "s1", "12", shows, "s3cret")
        files.write(XtreamFileKind.CHANNEL_CATEGORIES, "s1", null, categories, "s3cret")
        files.write(XtreamFileKind.MOVIE_CATEGORIES, "s1", null, emptyList(), "s3cret")
        assertEquals(channels, files.read(XtreamFileKind.CHANNELS, "s1", "12")?.value)
        assertEquals(channels.reversed(), files.read(XtreamFileKind.CHANNELS, "s1")?.value)
        assertEquals(movies, files.read(XtreamFileKind.MOVIES, "s1", "12")?.value)
        assertEquals(shows, files.read(XtreamFileKind.SHOWS, "s1", "12")?.value)
        assertEquals(categories, files.read(XtreamFileKind.CHANNEL_CATEGORIES, "s1")?.value)
        assertEquals(emptyList<XtreamCategory>(), files.read(XtreamFileKind.MOVIE_CATEGORIES, "s1")?.value)
        assertNull(files.read(XtreamFileKind.SHOW_CATEGORIES, "s1"))
        assertNull(files.read(XtreamFileKind.CHANNELS, "s2", "12"))
        // Nothing half written is left behind.
        assertEquals(6, folder.list()!!.size)
    }

    @Test
    fun `a list far longer than what's held at once comes back, and a cut one doesn't`() {
        // One plot is longer than the buffer by itself, and the others end anywhere in it.
        val many = List(3_000) { XtreamSeries(it, "Show $it", plot = "Más ".repeat(it % 97), categoryId = "5", updated = it.toLong()) } +
            XtreamSeries(9_999, "Long", plot = "ñ".repeat(100_000)) + XtreamSeries(10_000, "Last")
        // As a category's shows, and as all of a source's, which are read without their plots.
        for (part in listOf("5", null)) {
            files.write(XtreamFileKind.SHOWS, "s1", part, many, null)
            val file = folder.listFiles()!!.single()
            assertTrue(file.length() > 500_000)
            assertEquals(if (part == null) many.map { it.copy(plot = null) } else many, files.read(XtreamFileKind.SHOWS, "s1", part)?.value)
            val whole = file.readBytes()
            for (cut in listOf(1, 70_000, 250_000)) {
                file.writeBytes(whole.copyOf(whole.size - cut))
                file.setLastModified(clock.now.toEpochMilli())
                assertNull(files.read(XtreamFileKind.SHOWS, "s1", part))
                assertFalse(file.exists())
            }
        }
    }

    @Test
    fun `all of a source's shows come back without their plots and directors, whichever version kept them`() {
        val short = shows.map { it.copy(plot = null, director = null) }
        // As the version before kept them, with everything a show says, and as this one does.
        for (kept in listOf(shows, short)) {
            files.write(XtreamFileKind.SHOWS, "s1", null, kept, "s3cret")
            assertEquals(short, files.read(XtreamFileKind.SHOWS, "s1")?.value)
        }
        assertTrue(shows.any { it.plot != null && it.director != null })
        // A category's shows keep theirs: a hero shows them.
        files.write(XtreamFileKind.SHOWS, "s1", "5", shows, "s3cret")
        assertEquals(shows, files.read(XtreamFileKind.SHOWS, "s1", "5")?.value)
    }

    @Test
    fun `what many rows say is one text for all of them`() {
        // Not next to each other, and each its own text going in.
        fun own(text: String) = String(text.toCharArray())
        val manyMovies = List(300) { XtreamVodStream(it, "Movie $it", "http://logos.example.com/$it.jpg", own("${it % 7}.5"), own("${it % 3}"), own(if (it % 2 == 0) "mkv" else "mp4"), it.toLong()) }
        val manyShows = List(300) { XtreamSeries(it, "Show $it", genre = own("Drama ${it % 4}"), rating = own("${it % 7}"), releaseDate = own("2020-01-0${it % 5 + 1}"), categoryId = own("${it % 3}")) }
        val manyChannels = List(300) { XtreamLiveStream(it, "Channel $it", it, null, "ch$it.us", own("${it % 3}")) }
        files.write(XtreamFileKind.MOVIES, "s1", null, manyMovies, null)
        files.write(XtreamFileKind.SHOWS, "s1", "5", manyShows, null)
        files.write(XtreamFileKind.CHANNELS, "s1", null, manyChannels, null)
        val movies = files.read(XtreamFileKind.MOVIES, "s1")!!.value
        val shows = files.read(XtreamFileKind.SHOWS, "s1", "5")!!.value
        val channels = files.read(XtreamFileKind.CHANNELS, "s1")!!.value
        assertEquals(manyMovies, movies)
        assertEquals(manyShows, shows)
        assertEquals(manyChannels, channels)
        fun <T> texts(rows: List<T>, vararg of: (T) -> String?) = of.sumOf { text -> rows.map { java.lang.System.identityHashCode(text(it)) }.distinct().size }
        assertEquals(7 + 3 + 2, texts(movies, { it.rating }, { it.categoryId }, { it.containerExtension }))
        assertEquals(4 + 7 + 5 + 3, texts(shows, { it.genre }, { it.rating }, { it.releaseDate }, { it.categoryId }))
        assertEquals(3, texts(channels, { it.categoryId }))
        // A name is a row's own.
        assertEquals(300, texts(movies, { it.name }))
    }

    @Test
    fun `so do a title's details, with a show's seasons in their order`() {
        files.write(XtreamFileKind.MOVIE_DETAILS, "s1", "7", listOf(movie), "s3cret")
        files.write(XtreamFileKind.SHOW_DETAILS, "s1", "7", listOf(show), "s3cret")
        assertEquals(listOf(movie), files.read(XtreamFileKind.MOVIE_DETAILS, "s1", "7")?.value)
        val back = files.read(XtreamFileKind.SHOW_DETAILS, "s1", "7")?.value
        assertEquals(listOf(show), back)
        assertEquals(listOf(0, 2, 1), back?.single()?.episodesBySeason?.keys?.toList())
        assertNull(files.read(XtreamFileKind.SHOW_DETAILS, "s1", "8"))
    }

    @Test
    fun `it says when a list came, and one the source hasn't sent for two weeks is too old`() {
        files.write(XtreamFileKind.CHANNELS, "s1", "12", channels, null)
        val written = clock.now
        clock.now = written.plus(Duration.ofDays(13))
        assertEquals(written, files.read(XtreamFileKind.CHANNELS, "s1", "12")?.at)
        files.renew(XtreamFileKind.CHANNELS, "s1", "12")
        assertEquals(clock.now, files.read(XtreamFileKind.CHANNELS, "s1", "12")?.at)
        clock.now = clock.now.plus(Duration.ofDays(15))
        assertNull(files.read(XtreamFileKind.CHANNELS, "s1", "12"))
        files.renew(XtreamFileKind.CHANNELS, "s1", "none")
        assertNull(files.read(XtreamFileKind.CHANNELS, "s1", "none"))
    }

    @Test
    fun `no file has the source's password in it`() {
        val named = listOf(
            XtreamLiveStream(1, "One", iconUrl = "http://iptv.example.com:8080/images/alice/s3cret/1.png"),
            XtreamLiveStream(2, "Two", iconUrl = "http://logos.example.com/2.png"),
        )
        files.write(XtreamFileKind.CHANNELS, "s1", null, named, "s3cret")
        assertFalse(folder.listFiles()!!.single().readText().contains("s3cret"))
        assertEquals(listOf(null, "http://logos.example.com/2.png"), files.read(XtreamFileKind.CHANNELS, "s1")?.value?.map { it.iconUrl })
        files.write(XtreamFileKind.MOVIES, "s1", null, listOf(XtreamVodStream(1, "One", "http://iptv.example.com/s3cret.jpg")), "s3cret")
        assertNull(files.read(XtreamFileKind.MOVIES, "s1")!!.value.single().iconUrl)
        val show = XtreamSeries(1, "One", coverUrl = "http://iptv.example.com/s3cret.jpg", backdropUrl = "http://iptv.example.com/s3cret/b.jpg")
        files.write(XtreamFileKind.SHOWS, "s1", null, listOf(show), "s3cret")
        assertEquals(XtreamSeries(1, "One"), files.read(XtreamFileKind.SHOWS, "s1")!!.value.single())
        val info = XtreamVodInfo("Plot", backdropUrl = "http://iptv.example.com/s3cret.jpg", wideUrl = "http://iptv.example.com/s3cret.jpg")
        files.write(XtreamFileKind.MOVIE_DETAILS, "s1", "1", listOf(info), "s3cret")
        assertEquals(XtreamVodInfo("Plot"), files.read(XtreamFileKind.MOVIE_DETAILS, "s1", "1")!!.value.single())
        val episode = XtreamEpisode("1", 1, "One", 1, coverUrl = "http://iptv.example.com/s3cret.jpg")
        files.write(XtreamFileKind.SHOW_DETAILS, "s1", "1", listOf(XtreamSeriesInfo(backdropUrl = "http://iptv.example.com/s3cret", episodesBySeason = mapOf(1 to listOf(episode)))), "s3cret")
        assertEquals(
            XtreamSeriesInfo(episodesBySeason = mapOf(1 to listOf(XtreamEpisode("1", 1, "One", 1)))),
            files.read(XtreamFileKind.SHOW_DETAILS, "s1", "1")!!.value.single(),
        )
    }

    @Test
    fun `a source's lists go with it, and no other's do`() {
        for (source in listOf("s1", "s10", "s1.x")) files.write(XtreamFileKind.CHANNELS, source, "12", channels, null)
        files.forget("s1")
        assertNull(files.read(XtreamFileKind.CHANNELS, "s1", "12"))
        assertNotNull(files.read(XtreamFileKind.CHANNELS, "s10", "12"))
        assertNotNull(files.read(XtreamFileKind.CHANNELS, "s1.x", "12"))
        files.clear()
        assertNull(files.read(XtreamFileKind.CHANNELS, "s10", "12"))
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun `only what the saved sources sent lately stays`() {
        for (source in listOf("s1", "s10", "gone", "a b")) files.write(XtreamFileKind.CHANNELS, source, "12", channels, null)
        files.write(XtreamFileKind.MOVIES, "s1", "12", movies, null)
        clock.now = clock.now.plus(Duration.ofDays(13))
        files.renew(XtreamFileKind.CHANNELS, "s1", "12")
        File(folder, "new123.tmp").writeText("half a list")
        files.keepOnly(listOf("s1", "s10", "a b"))
        assertEquals(4, folder.list()!!.size)
        assertNull(files.read(XtreamFileKind.CHANNELS, "gone", "12"))
        clock.now = clock.now.plus(Duration.ofDays(2))
        files.keepOnly(listOf("s1", "s10", "a b"))
        assertEquals(channels, files.read(XtreamFileKind.CHANNELS, "s1", "12")?.value)
        assertEquals(1, folder.list()!!.size)
        files.keepOnly(emptyList())
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun `whatever a category's id is, its file is in the folder and its own`() {
        val ids = listOf("", ".", "..", "../../x", "a/b", "a\\b", "12", "12 ", "é", "x".repeat(400), "CON", "a:b", "\u0000")
        for (id in ids) files.write(XtreamFileKind.CHANNEL_CATEGORIES, "s1", id, listOf(XtreamCategory(id, "of $id")), null)
        for (id in ids) assertEquals("of $id", files.read(XtreamFileKind.CHANNEL_CATEGORIES, "s1", id)?.value?.single()?.name)
        assertEquals(ids.size, folder.list()!!.size)
        assertEquals(listOf("lists"), temp.list()!!.toList())
    }

    @Test
    fun `a damaged file counts as missing, and never as something else`() {
        files.write(XtreamFileKind.SHOW_DETAILS, "s1", "12", listOf(show), null)
        val file = folder.listFiles()!!.single()
        val good = file.readBytes()
        for (length in good.indices) {
            file.writeBytes(good.copyOf(length))
            file.setLastModified(clock.now.toEpochMilli())
            assertNull(files.read(XtreamFileKind.SHOW_DETAILS, "s1", "12"), "$length bytes")
            assertFalse(file.exists())
        }
        file.writeBytes(good + 1)
        file.setLastModified(clock.now.toEpochMilli())
        assertNull(files.read(XtreamFileKind.SHOW_DETAILS, "s1", "12"))
        // Another version's.
        file.writeBytes(good.copyOf().also { it[0] = 99 })
        file.setLastModified(clock.now.toEpochMilli())
        assertNull(files.read(XtreamFileKind.SHOW_DETAILS, "s1", "12"))
        file.writeBytes(good)
        file.setLastModified(clock.now.toEpochMilli())
        assertEquals(listOf(show), files.read(XtreamFileKind.SHOW_DETAILS, "s1", "12")?.value)
    }

    @Test
    fun `the lists that came longest ago make room for new ones`() {
        val long = listOf(XtreamSeries(1, "A Show", plot = "x".repeat(6 * 1024 * 1024)))
        for (category in 1..9) {
            files.write(XtreamFileKind.SHOWS, "s1", "$category", long, null)
            clock.now = clock.now.plusSeconds(60)
            // The second is asked for again all along.
            files.renew(XtreamFileKind.SHOWS, "s1", "2")
        }
        assertTrue(folder.listFiles()!!.sumOf { it.length() } <= XtreamFiles.MOST_BYTES)
        val left = (1..9).filter { files.read(XtreamFileKind.SHOWS, "s1", "$it") != null }
        assertEquals(listOf(2, 4, 5, 6, 7, 8, 9), left)
    }

    @Test
    fun `there are only so many files`() {
        for (title in 1..XtreamFiles.MOST_FILES + 20) {
            files.write(XtreamFileKind.MOVIE_DETAILS, "s1", "$title", listOf(movie), null)
            clock.now = clock.now.plusSeconds(1)
        }
        assertEquals(XtreamFiles.MOST_FILES, folder.list()!!.size)
        assertNull(files.read(XtreamFileKind.MOVIE_DETAILS, "s1", "20"))
        assertNotNull(files.read(XtreamFileKind.MOVIE_DETAILS, "s1", "21"))
    }

    @Test
    fun `a folder that can't be written to is no trouble`() {
        val file = File(temp, "file").apply { writeText("not a folder") }
        val files = XtreamFiles(file) { clock.now }
        files.write(XtreamFileKind.CHANNELS, "s1", null, channels, null)
        assertNull(files.read(XtreamFileKind.CHANNELS, "s1"))
        files.forget("s1")
        files.keepOnly(listOf("s1"))
        files.clear()
        assertEquals("not a folder", file.readText())
    }
}
