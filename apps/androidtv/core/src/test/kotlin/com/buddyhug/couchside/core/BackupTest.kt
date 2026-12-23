package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.backup.Backup
import com.buddyhug.couchside.core.backup.BackupData
import com.buddyhug.couchside.core.backup.BackupException
import com.buddyhug.couchside.core.backup.BackupServer
import com.buddyhug.couchside.core.backup.BackupSetting
import com.buddyhug.couchside.core.backup.ProfileBackup
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BackupTest {
    private val data = BackupData(
        channelEdits = mapOf("one" to "{\"favorites\":[]}"),
        recent = "[]",
        settings = mapOf("app" to mapOf("buffer" to BackupSetting("string", listOf("balanced")))),
    )

    @Test
    fun `a backup opens with its password only`() {
        val sealed = Backup.seal(data, "correct horse")
        assertEquals(data, Backup.open(sealed, "correct horse"))
        assertFalse(String(sealed, Charsets.ISO_8859_1).contains("balanced"))
        assertThrows(BackupException::class.java) { Backup.open(sealed, "wrong horse!") }
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        assertThrows(BackupException::class.java) { Backup.open(sealed, "correct horse") }
        assertThrows(BackupException::class.java) { Backup.open("hello".toByteArray(), "correct horse") }
        assertThrows(BackupException::class.java) { Backup.seal(data, "short") }
    }

    @Test
    fun `every profile's favorites and shelves go in the backup and come back`() {
        val withProfiles = data.copy(
            profiles = mapOf(
                "p2" to ProfileBackup(
                    channelEdits = mapOf("one" to "{\"favorites\":[\"7\"]}"),
                    recent = "[]",
                    settings = mapOf("couchside_watchlist" to mapOf("items" to BackupSetting("string", listOf("[]")))),
                ),
            ),
        )
        assertEquals(withProfiles, Backup.open(Backup.seal(withProfiles, "correct horse"), "correct horse"))
    }

    private class Answer(val status: Int, val body: ByteArray)

    private fun post(port: Int, path: String, code: String, password: String, body: ByteArray = ByteArray(0)): Answer {
        val connection = URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection
        connection.requestMethod = "POST"
        connection.setRequestProperty("X-Code", code)
        connection.setRequestProperty("X-Password", password)
        connection.doOutput = true
        connection.outputStream.use { it.write(body) }
        val status = connection.responseCode
        val stream = if (status < 400) connection.inputStream else connection.errorStream
        return Answer(status, stream.use { it.readBytes() })
    }

    @Test
    fun `the page gives a backup out and takes one back with the code`() {
        var given: Pair<ByteArray, String>? = null
        val done = CountDownLatch(1)
        val server = BackupServer(
            export = { password -> "file for $password".toByteArray() },
            restore = { file, password -> given = file to password },
            restored = { done.countDown() },
            locked = {},
            code = "123456",
        )
        server.use {
            val port = it.start(0)
            val page = URI("http://127.0.0.1:$port/").toURL().readText()
            assertTrue(page.contains("Couchside backup"))
            assertEquals(403, post(port, "/backup", "000000", "pw").status)
            val saved = post(port, "/backup", "123456", "two%20words")
            assertEquals(200, saved.status)
            assertEquals("file for two words", String(saved.body))
            assertEquals(200, post(port, "/restore", "123456", "secret", byteArrayOf(1, 2, 3)).status)
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertArrayEquals(byteArrayOf(1, 2, 3), given!!.first)
            assertEquals("secret", given!!.second)
        }
    }

    @Test
    fun `five wrong codes shut the page`() {
        val shut = CountDownLatch(1)
        val server = BackupServer({ ByteArray(0) }, { _, _ -> }, {}, { shut.countDown() }, code = "123456")
        server.use {
            val port = it.start(0)
            repeat(4) { assertEquals(403, post(port, "/backup", "000000", "pw").status) }
            assertEquals(429, post(port, "/backup", "000000", "pw").status)
            assertTrue(shut.await(5, TimeUnit.SECONDS))
            assertThrows(java.io.IOException::class.java) { post(port, "/backup", "123456", "pw") }
        }
    }
}
