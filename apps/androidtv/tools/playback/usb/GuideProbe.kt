import com.buddyhug.couchside.core.TimeWindow
import com.buddyhug.couchside.core.channels.ChannelKey
import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.xmltv.GuideFiles
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import com.buddyhug.couchside.data.OkHttpGetting
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.nio.file.Files
import java.time.Instant

/** Run against the loopback server started with --catalog. No Shield or account required. */
fun main() = runBlocking {
    val folder = Files.createTempDirectory("guide-lab").toFile()
    val transport = OkHttpClient.Builder().followRedirects(false).build()
    val base = "http://127.0.0.1:18787"
    val files = GuideFiles()
    try {
        val client = M3UClient(
            M3UAddress.create("$base/large.m3u", "$base/large.xml.gz"),
            OkHttpGetting(transport, folder),
        )
        val playlist = client.playlist()
        check(playlist.channels.size == 2000)
        check(ChannelKey.m3u(playlist.channels).distinct().size == 2000)
        val now = Instant.now()
        val window = TimeWindow(now.minusSeconds(7200), now.plusSeconds(86400))
        val rows = client.checkedGuide(playlist, window)
        check(folder.listFiles()?.isEmpty() == true)
        check(rows.channels.size == 2000)
        check(playlist.channels.all { rows.channelId(it) == it.guideId })
        check(rows.programIds.sumOf { rows.programs(it).size } == 48000)
        println("PASS   2,000 distinct channels matched to 48,000 programs over loopback HTTP")
        var downloads = 0
        suspend fun search(text: String) = files.read("test", fetch = {
            downloads++
            client.downloadGuide()
        }) { file ->
            file.inputStream().use { XMLTVGuide.parseImport(it, window) { title -> title.contains(text) } }
        }
        for (id in listOf(1, 2000)) {
            val result = requireNotNull(search("Orbit " + id.toString().padStart(4, '0')))
            check(result.programIds.single() == "demo.$id")
            check(result.programs("demo.$id").size == 24)
        }
        check(downloads == 1 && folder.listFiles()?.size == 1)
        files.clear()
        check(folder.listFiles()?.isEmpty() == true)
        println("PASS   Two filtered searches reused one guide download and cleaned up the file")
    } finally {
        files.clear()
        transport.dispatcher.executorService.shutdown()
        transport.connectionPool.evictAll()
        folder.deleteRecursively()
    }
}
