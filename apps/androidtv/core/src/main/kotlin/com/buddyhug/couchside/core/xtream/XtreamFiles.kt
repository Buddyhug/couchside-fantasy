package com.buddyhug.couchside.core.xtream

import com.buddyhug.couchside.core.Kept
import com.buddyhug.couchside.core.Repeated
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

/**
 * A kind of answer an Xtream source gives, and how a row of it is written down and read back. A title's
 * details are a list of one. [readWhole] reads a row of everything a source has, where that leaves out some
 * of what a category's rows say.
 */
class XtreamFileKind<T : Any> private constructor(
    internal val name: String,
    internal val write: RowWriter.(T) -> Unit,
    internal val read: RowReader.() -> T,
    internal val readWhole: RowReader.() -> T = read,
) {
    companion object {
        val CHANNEL_CATEGORIES = categories("channel-categories")
        val MOVIE_CATEGORIES = categories("movie-categories")
        val SHOW_CATEGORIES = categories("show-categories")

        val CHANNELS = XtreamFileKind<XtreamLiveStream>(
            "channels",
            write = {
                whole(it.id)
                text(it.name)
                number(it.number?.toLong())
                address(it.iconUrl)
                text(it.epgChannelId)
                text(it.categoryId)
                whole(it.archiveDays)
            },
            read = {
                XtreamLiveStream(
                    id = whole(),
                    name = text().orEmpty(),
                    number = number()?.toInt(),
                    iconUrl = text(),
                    epgChannelId = text(),
                    categoryId = again(),
                    archiveDays = whole(),
                )
            },
        )

        val MOVIES = XtreamFileKind<XtreamVodStream>(
            "movies",
            write = {
                whole(it.id)
                text(it.name)
                address(it.iconUrl)
                text(it.rating)
                text(it.categoryId)
                text(it.containerExtension)
                number(it.added)
            },
            read = {
                XtreamVodStream(
                    id = whole(),
                    name = text().orEmpty(),
                    iconUrl = text(),
                    rating = again(),
                    categoryId = again(),
                    containerExtension = again(),
                    added = number(),
                )
            },
        )

        val SHOWS = XtreamFileKind<XtreamSeries>(
            "shows",
            write = {
                whole(it.id)
                text(it.name)
                address(it.coverUrl)
                address(it.backdropUrl)
                text(it.plot)
                text(it.genre)
                text(it.cast)
                text(it.director)
                text(it.rating)
                text(it.releaseDate)
                text(it.categoryId)
                number(it.updated)
            },
            read = { show(whole = false) },
            // As XtreamSeries.WHOLE_ROWS leaves them out. A file from before that still has them, and they're passed over.
            readWhole = { show(whole = true) },
        )

        private fun RowReader.show(whole: Boolean): XtreamSeries {
            val id = whole()
            val name = text().orEmpty()
            val coverUrl = text()
            val backdropUrl = text()
            val plot = if (whole) pass() else text()
            val genre = again()
            val cast = text()
            val director = if (whole) pass() else text()
            return XtreamSeries(id, name, coverUrl, backdropUrl, plot, genre, cast, director, rating = again(), releaseDate = again(), categoryId = again(), updated = number())
        }

        val MOVIE_DETAILS = XtreamFileKind<XtreamVodInfo>(
            "movie-details",
            write = {
                text(it.plot)
                text(it.genre)
                text(it.cast)
                text(it.director)
                text(it.releaseDate)
                text(it.duration)
                address(it.backdropUrl)
                text(it.containerExtension)
                address(it.wideUrl)
            },
            read = {
                XtreamVodInfo(
                    plot = text(),
                    genre = text(),
                    cast = text(),
                    director = text(),
                    releaseDate = text(),
                    duration = text(),
                    backdropUrl = text(),
                    containerExtension = text(),
                    wideUrl = text(),
                )
            },
        )

        val SHOW_DETAILS = XtreamFileKind<XtreamSeriesInfo>(
            "show-details",
            write = {
                text(it.plot)
                text(it.genre)
                text(it.cast)
                text(it.director)
                text(it.releaseDate)
                address(it.backdropUrl)
                whole(it.episodesBySeason.size)
                for ((season, episodes) in it.episodesBySeason) {
                    whole(season)
                    whole(episodes.size)
                    for (episode in episodes) {
                        text(episode.id)
                        whole(episode.episodeNum)
                        text(episode.title)
                        text(episode.containerExtension)
                        text(episode.plot)
                        text(episode.duration)
                        address(episode.coverUrl)
                    }
                }
            },
            read = {
                XtreamSeriesInfo(
                    plot = text(),
                    genre = text(),
                    cast = text(),
                    director = text(),
                    releaseDate = text(),
                    backdropUrl = text(),
                    episodesBySeason = buildMap {
                        repeat(some()) {
                            val season = whole()
                            this[season] = List(some()) {
                                XtreamEpisode(
                                    id = text().orEmpty(),
                                    episodeNum = whole(),
                                    title = text().orEmpty(),
                                    season = season,
                                    containerExtension = text(),
                                    plot = text(),
                                    duration = text(),
                                    coverUrl = text(),
                                )
                            }
                        }
                    },
                )
            },
        )

        private fun categories(name: String) = XtreamFileKind<XtreamCategory>(
            name,
            write = {
                text(it.id)
                text(it.name)
            },
            read = { XtreamCategory(text().orEmpty(), text().orEmpty()) },
        )
    }
}

/**
 * What Xtream sources answered last, one file for each answer in [folder], for the app to open on
 * while it asks again. Reading one back takes a fraction of what reading the source's own answer
 * does. An answer is told apart by its source, its kind, and its part: the category a list is of,
 * or the title details are of.
 *
 * They hold what Couchside shows and nothing of the login: a source's lists name channels by number,
 * and a picture's address with the source's password in it is left out. A file that's damaged, or
 * that another version of the app wrote, counts as missing. Everything here reads and writes files,
 * so call it off the main thread.
 */
class XtreamFiles(private val folder: File, private val now: () -> Instant = Instant::now) {
    /** What's kept of one [part] of a source, or of all of it for null. Null when there's nothing, or it's too old to show. */
    fun <T : Any> read(kind: XtreamFileKind<T>, sourceId: String, part: String? = null): Kept<List<T>>? {
        val file = file(kind, sourceId, part)
        val at = Instant.ofEpochMilli(file.lastModified())
        if (Duration.between(at, now()) > LONGEST) return null
        return try {
            Kept(file.inputStream().use { RowReader(it, file.length()).rows(if (part == null) kind.readWhole else kind.read) }, at)
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            file.delete()
            null
        }
    }

    /** When what's kept of one [part] of a source came, or null when nothing is, without reading it. */
    fun cameAt(kind: XtreamFileKind<*>, sourceId: String, part: String? = null): Instant? =
        file(kind, sourceId, part).lastModified().takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    /** Keeps an answer that just came. [password] is the source's. */
    fun <T : Any> write(kind: XtreamFileKind<T>, sourceId: String, part: String?, rows: List<T>, password: String?) {
        try {
            folder.mkdirs()
            val new = File.createTempFile("new", null, folder)
            try {
                new.outputStream().use { RowWriter(it, password).rows(rows, kind.write) }
                new.setLastModified(now().toEpochMilli())
                // In one step, so a file is never read half written.
                Files.move(new.toPath(), file(kind, sourceId, part).toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
            } finally {
                new.delete()
            }
            makeRoom()
        } catch (e: IOException) {
            // The Shield is full, perhaps. It only has to be asked for the next time.
        } catch (e: OutOfMemoryError) {
            // Nor is a list that couldn't be kept worth closing the app for.
        }
    }

    /** What's kept came again, unchanged. */
    fun renew(kind: XtreamFileKind<*>, sourceId: String, part: String? = null) {
        file(kind, sourceId, part).setLastModified(now().toEpochMilli())
    }

    /** Deletes everything kept for a source. */
    fun forget(sourceId: String) {
        val start = "${safe(sourceId)}."
        folder.listFiles()?.forEach { if (it.name.startsWith(start)) it.delete() }
    }

    /** Deletes what no source of [sourceIds] is behind, what's too old to show, and what was half written when the Shield was switched off. */
    fun keepOnly(sourceIds: Collection<String>) {
        val starts = sourceIds.map { "${safe(it)}." }
        val oldest = now().minus(LONGEST).toEpochMilli()
        folder.listFiles()?.forEach { file ->
            if (file.lastModified() < oldest || starts.none(file.name::startsWith)) file.delete()
        }
    }

    fun clear() {
        folder.listFiles()?.forEach { it.delete() }
    }

    /** Deletes what came longest ago until the rest is within [MOST_BYTES] and [MOST_FILES]. */
    private fun makeRoom() {
        val files = folder.listFiles().orEmpty()
        var count = files.size
        var bytes = files.sumOf { it.length() }
        if (count <= MOST_FILES && bytes <= MOST_BYTES) return
        for (file in files.sortedBy { it.lastModified() }) {
            count -= 1
            bytes -= file.length()
            file.delete()
            if (count <= MOST_FILES && bytes <= MOST_BYTES) return
        }
    }

    private fun file(kind: XtreamFileKind<*>, sourceId: String, part: String?) =
        File(folder, "${safe(sourceId)}.${kind.name}.${if (part == null) "" else safe(part)}")

    /** An id as part of a file's name. A server can send anything as a category's, so one with other characters goes by its digest. */
    private fun safe(id: String): String {
        if (id.length in 1..60 && id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }) return id
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        return "~" + digest.take(16).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** What a source hasn't sent again for this long is too old to show. */
        private val LONGEST: Duration = Duration.ofDays(14)

        internal const val MOST_BYTES = 48L * 1024 * 1024
        internal const val MOST_FILES = 500
    }
}

/**
 * Writes rows as bytes: numbers in as few as they need, and text as its length and its UTF-8. Text
 * that's the same as in the row before, as a category's id is all the way down a list, takes one.
 *
 * It goes to [out] a piece at a time. All of a provider's shows come to over 16 MB, and a TV box
 * gives an app 192 MB for everything, so a list is never held as bytes in one piece.
 */
internal class RowWriter(private val out: OutputStream, private val password: String?) {
    private val bytes = ByteArray(ROW_BUFFER)
    private var size = 0
    private val before = ArrayList<String?>()
    private var place = 0

    fun <T> rows(rows: List<T>, write: RowWriter.(T) -> Unit) {
        byte(FORMAT)
        whole(rows.size)
        for (row in rows) {
            place = 0
            write(row)
        }
        byte(FORMAT)
        flush()
    }

    fun whole(value: Int) = count(zigzag(value.toLong()))

    fun number(value: Long?) {
        if (value == null) {
            byte(0)
        } else {
            byte(1)
            count(zigzag(value))
        }
    }

    fun text(value: String?) {
        val at = place++
        if (at == before.size) before += null
        when (value) {
            null -> count(0)
            before[at] -> count(1)
            else -> {
                before[at] = value
                val utf8 = value.toByteArray()
                count(utf8.size + 2L)
                if (utf8.size > bytes.size) {
                    flush()
                    out.write(utf8)
                } else {
                    room(utf8.size)
                    utf8.copyInto(bytes, size)
                    size += utf8.size
                }
            }
        }
    }

    /** A picture's address, unless it has the source's password in it. */
    fun address(value: String?) = text(value?.takeIf { password.isNullOrEmpty() || password !in it })

    private fun byte(value: Int) {
        room(1)
        bytes[size++] = value.toByte()
    }

    /** Seven bits a byte, the lowest first, with the top bit set while more follow. */
    private fun count(value: Long) {
        room(10)
        var rest = value
        while (rest and 0x7F.inv() != 0L) {
            bytes[size++] = (rest and 0x7F or 0x80).toByte()
            rest = rest ushr 7
        }
        bytes[size++] = rest.toByte()
    }

    private fun zigzag(value: Long): Long = value shl 1 xor (value shr 63)

    private fun room(more: Int) {
        if (size + more > bytes.size) flush()
    }

    private fun flush() {
        out.write(bytes, 0, size)
        size = 0
    }

    internal companion object {
        /** Changes whenever what's written does, so files from another version aren't misread. It starts and ends each one. */
        const val FORMAT = 1
    }
}

/** How much of a file [RowWriter] and [RowReader] hold at once. */
private const val ROW_BUFFER = 64 * 1024

/**
 * Reads back what [RowWriter] wrote, [length] bytes off [input], a piece at a time. It throws a
 * RuntimeException when it can't have written this.
 */
internal class RowReader(private val input: InputStream, length: Long) {
    private var bytes = ByteArray(ROW_BUFFER)
    private var at = 0
    private var end = 0

    /** What's left of the file after what's in [bytes]. */
    private var rest = length
    private val before = ArrayList<String?>()
    private var place = 0
    private val repeated = Repeated()

    fun <T> rows(read: RowReader.() -> T): List<T> {
        require(byte() == RowWriter.FORMAT) { "Written by another version" }
        val rows = List(some()) {
            place = 0
            read()
        }
        require(byte() == RowWriter.FORMAT && left == 0L) { "Damaged" }
        return rows
    }

    fun whole(): Int = Math.toIntExact(unzigzag(count()))

    /** How many of something follow, each at least a byte. */
    fun some(): Int = whole().also { require(it in 0..left) { "Damaged" } }

    fun number(): Long? = if (byte() == 0) null else unzigzag(count())

    fun text(): String? {
        val place = place++
        if (place == before.size) before += null
        return when (val count = count()) {
            0L -> null
            1L -> before[place]
            else -> {
                val length = Math.toIntExact(count - 2)
                require(length in 0..left) { "Damaged" }
                need(length)
                String(bytes, at, length, Charsets.UTF_8).also {
                    at += length
                    before[place] = it
                }
            }
        }
    }

    /** A text that many rows of a list say, such as a category's id: they all get the one copy ([Repeated]). */
    fun again(): String? = repeated.once(text())

    /** Goes past a text without making it. Always null. */
    fun pass(): String? {
        // What the row before had here is never asked for: a place that's passed over is passed over in every row.
        if (place++ == before.size) before += null
        val count = count()
        if (count < 2) return null
        var length = Math.toIntExact(count - 2)
        require(length in 0..left) { "Damaged" }
        while (length > 0) {
            if (at == end) need(1)
            val step = minOf(length, end - at)
            at += step
            length -= step
        }
        return null
    }

    private val left: Long get() = rest + (end - at)

    /** Has the next [count] bytes in [bytes], from [at] on. */
    private fun need(count: Int) {
        if (end - at >= count) return
        require(count <= left) { "Damaged" }
        val into = if (count > bytes.size) ByteArray(count) else bytes
        bytes.copyInto(into, 0, at, end)
        end -= at
        at = 0
        bytes = into
        while (end < count) {
            val got = input.read(bytes, end, minOf((bytes.size - end).toLong(), rest).toInt())
            require(got > 0) { "Damaged" }
            end += got
            rest -= got
        }
    }

    private fun byte(): Int {
        need(1)
        return bytes[at++].toInt()
    }

    private fun count(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val byte = byte().toLong()
            value = value or (byte and 0x7F shl shift)
            if (byte >= 0) return value
            shift += 7
            require(shift < 64) { "Damaged" }
        }
    }

    private fun unzigzag(value: Long): Long = value ushr 1 xor -(value and 1)
}
