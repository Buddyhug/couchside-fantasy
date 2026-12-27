package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xmltv.GuideFiles
import com.buddyhug.couchside.core.xmltv.GuideImport
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.zip.GZIPOutputStream

class GuideImportTests {
    @TempDir lateinit var root: File
    private val xml = """<tv><channel id="a"><display-name>Test station</display-name></channel></tv>"""
    private val free = GuideImport.RESERVE_BYTES + 20

    @Test
    fun `exact fits pass but length headers cannot bypass the streaming budget`() = runTest {
        val output = ByteArrayOutputStream()
        GuideImport.copy("1234".byteInputStream(), output, -1, { free }, 4)
        assertEquals("1234", output.toString())
        for (reported in listOf(-1L, 1L, 4L, 5L)) {
            output.reset()
            assertFailsWith<ResponseTooLargeException> {
                GuideImport.copy("12345".byteInputStream(), output, reported, { free }, 4)
            }
            assertTrue(output.size() <= 4)
        }
    }

    @Test
    fun `the disk reserve applies before and during the copy even for unknown sizes`() = runTest {
        val output = ByteArrayOutputStream()
        for (reported in listOf(-1L, 21L)) {
            assertFailsWith<IOException> {
                GuideImport.copy(ByteArray(21).inputStream(), output, reported, { free })
            }
        }
        assertEquals(0, output.size())
        var checks = 0
        assertFailsWith<IOException> {
            GuideImport.copy(ByteArray(5 shl 20).inputStream(), output, -1, {
                if (++checks == 1) free + (5 shl 20) else GuideImport.RESERVE_BYTES
            })
        }
        assertEquals(4 shl 20, output.size())
    }

    @Test
    fun `the expanded limit applies to plain XML and gzip including an exact fit`() = runTest {
        val payload = xml.replace("Test station", "s".repeat(10000)).toByteArray()
        val compressed = ByteArrayOutputStream().also { GZIPOutputStream(it).use { gzip -> gzip.write(payload) } }.toByteArray()
        for (data in listOf(payload, compressed)) {
            val parsed = XMLTVGuide.parseImport(data.inputStream(), maxBytes = payload.size.toLong())
            assertEquals("a", parsed.channels.single().id)
            assertFailsWith<ResponseTooLargeException> {
                XMLTVGuide.parseImport(data.inputStream(), maxBytes = payload.size - 1L)
            }
        }
    }

    @Test
    fun `a complete XML document in an incomplete gzip stream is rejected`() = runTest {
        val compressed = ByteArrayOutputStream().also { GZIPOutputStream(it).use { gzip -> gzip.write(xml.toByteArray()) } }.toByteArray()
        for (missing in 1..8) {
            assertFailsWith<M3UException.NotAGuide> {
                XMLTVGuide.parseImport(compressed.copyOf(compressed.size - missing).inputStream())
            }
        }
        compressed[compressed.size - 8] = (compressed[compressed.size - 8].toInt() xor 1).toByte()
        assertFailsWith<M3UException.NotAGuide> { XMLTVGuide.parseImport(compressed.inputStream()) }
    }

    @Test
    fun `a partial guide is readable for recovery but cannot replace the live guide`() = runTest {
        val cut = xml.removeSuffix("</tv>")
        assertEquals(1, XMLTVGuide.parse(cut.toByteArray()).channels.size)
        for (bad in listOf(cut, "<tv/>", "<html>$xml</html>", xml.replace("Test station", "x".repeat(65537)))) {
            assertFailsWith<M3UException.NotAGuide> { XMLTVGuide.parseImport(bad.byteInputStream()) }
        }
    }

    @Test
    fun `failed refresh keeps the old search file until a parsed replacement arrives`() = runTest {
        var now = Instant.EPOCH
        val files = GuideFiles { now }
        val old = File(root, "one").apply { writeText("good") }
        val bad = File(root, "two").apply { writeText("broken") }
        val fresh = File(root, "three").apply { writeText("new") }
        assertEquals("good", files.read("a", { old }) { it.readText() })
        now = now.plusSeconds(7201)
        assertEquals("good", files.read("a", { bad }) { if (it == bad) throw IOException() else it.readText() })
        assertFalse(bad.exists())
        assertTrue(old.exists())
        assertEquals("good", files.read("a", { error("backoff") }) { it.readText() })
        now = now.plusSeconds(301)
        assertEquals("new", files.read("a", { fresh }) { it.readText() })
        assertFalse(old.exists())
        files.clear()
        assertFalse(fresh.exists())
    }

    @Test
    fun `cancelled parse deletes only the candidate and can immediately retry`() = runTest {
        var now = Instant.EPOCH
        val files = GuideFiles { now }
        val old = File(root, "one").apply { writeText("kept") }
        val candidate = File(root, "two").apply { writeText("new") }
        files.read("a", { old }) { it.readText() }
        now = now.plusSeconds(7201)
        val started = CompletableDeferred<Unit>()
        val job = launch {
            files.read<String>("a", { candidate }) { started.complete(Unit); awaitCancellation() }
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(old.exists())
        assertFalse(candidate.exists())
        var retried = false
        assertEquals("kept", files.read("a", { retried = true; throw IOException() }) { it.readText() })
        assertTrue(retried)
    }

    @Test
    fun `source removal discards a late download and never erases the replacement`() = runTest {
        val files = GuideFiles()
        val abandoned = File(root, "late").apply { writeText("old") }
        val replacement = File(root, "current").apply { writeText("new") }
        val started = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<File>()
        val late = async { files.read("a", { started.complete(Unit); ready.await() }) { it.readText() } }
        started.await()
        files.forget("a")
        files.read("a", { replacement }) { it.readText() }
        ready.complete(abandoned)
        assertNull(late.await())
        assertFalse(abandoned.exists())
        assertEquals("new", files.read("a", { null }) { it.readText() })
    }
}
