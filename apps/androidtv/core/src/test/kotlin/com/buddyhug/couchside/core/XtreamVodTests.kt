package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class XtreamVodTest {
    private val creds = XtreamCredentials.create("https://tv.example:443", "alice", "secret")

    @Test
    fun `builds movie and series episode URLs`() {
        assertEquals("https://tv.example/movie/alice/secret/42.mkv", creds.vodStreamUrl(42, "mkv"))
        assertEquals("https://tv.example/movie/alice/secret/42.mp4", creds.vodStreamUrl(42, null))
        assertEquals("https://tv.example/series/alice/secret/901.mp4", creds.seriesEpisodeUrl("901", ".mp4"))
    }

    @Test
    fun `decodes VOD movies, movie info, series, and episodes`() = runBlocking {
        val http = object : HttpGetting {
            override suspend fun get(url: String): HttpResponse {
                val action = Regex("action=([^&]+)").find(url)?.groupValues?.get(1)
                val body = when (action) {
                    "get_vod_categories" -> """[{"category_id":"10","category_name":"Action & Sci-Fi"}]"""
                    "get_vod_streams" -> """[{"stream_id":55,"name":"Beyond the Horizon","stream_icon":"https://img.example/poster.jpg","rating":"8.5","category_id":"10","container_extension":"mp4","added":"1700000000"}]"""
                    "get_vod_info" -> """{"info":{"plot":"A deep space rescue.","genre":"Sci-Fi","releasedate":"2025-06-01","duration":"02:08:00","backdrop_path":["https://img.example/bg.jpg"]},"movie_data":{"container_extension":"mkv"}}"""
                    "get_series_categories" -> """[{"category_id":"20","category_name":"Drama"}]"""
                    "get_series" -> """[{"series_id":88,"name":"Gridiron Nights","cover":"https://img.example/s.jpg","backdrop_path":["https://img.example/sbg.jpg"],"plot":"Football drama.","rating":"9.1","category_id":"20"}]"""
                    "get_series_info" -> """{"info":{"plot":"Football drama.","genre":"Sports"},"episodes":{"1":[{"id":"1001","episode_num":1,"title":"Pilot","container_extension":"mp4","info":{"plot":"Opening kickoff.","duration":"48m"}}],"2":[{"id":"2001","episode_num":1,"title":"Season 2","container_extension":"mkv"}]}}"""
                    else -> "[]"
                }
                return HttpResponse(body.toByteArray(), 200)
            }

            override fun askingAs(player: PlayerAgent?): HttpGetting = this
        }
        val client = XtreamClient(creds, http)

        val vodCats = client.vodCategories()
        assertEquals("Action & Sci-Fi", vodCats.single().name)

        val movies = client.vodStreams("10")
        assertEquals("Beyond the Horizon", movies.single().name)
        assertEquals("8.5", movies.single().rating)

        val vodInfo = client.vodInfo(55)
        assertEquals("A deep space rescue.", vodInfo.plot)
        assertEquals("https://img.example/bg.jpg", vodInfo.backdropUrl)
        assertEquals("mkv", vodInfo.containerExtension)

        val seriesList = client.series("20")
        assertEquals("Gridiron Nights", seriesList.single().name)
        assertEquals("Football drama.", seriesList.single().plot)

        val seriesInfo = client.seriesInfo(88)
        assertEquals(listOf(1, 2), seriesInfo.seasons)
        assertEquals("Pilot", seriesInfo.episodesBySeason[1]?.single()?.title)
        assertEquals("1001", seriesInfo.episodesBySeason[1]?.single()?.id)
    }

    @Test
    fun `all of a source's shows come without their plots and directors, and say the rest`() = runBlocking {
        val rows = (1..40).joinToString(",") { n ->
            """{"num":$n,"series_id":${100 + n},"name":"Show $n","cover":"https://img.example/s$n.jpg","plot":"Plot \"$n\" {[, that runs on.","cast":"Ana $n, Ben","director":"Dee $n","genre":"Drama","releaseDate":"2024-03-0${n % 3 + 1}","last_modified":"17000000$n","rating":"${n % 4}.5","backdrop_path":["https://img.example/b$n.jpg"],"category_id":"${n % 2 + 20}"}"""
        }
        val http = object : HttpGetting {
            override suspend fun get(url: String) = HttpResponse("[$rows]".toByteArray(), 200)

            override fun askingAs(player: PlayerAgent?): HttpGetting = this
        }
        val client = XtreamClient(creds, http)
        val all = client.series()
        val category = client.series("20")
        assertEquals(40, all.size)
        assertEquals(category.map { it.copy(plot = null, director = null) }, all)
        assertEquals("Plot \"7\" {[, that runs on.", category[6].plot)
        assertEquals("Dee 7", category[6].director)
        assertEquals("Ana 7, Ben", all[6].cast)
        assertEquals("https://img.example/b7.jpg", all[6].backdropUrl)
        // What rows say over and over, they share: a provider has tens of thousands of shows.
        for (list in listOf(all, category)) {
            assertEquals(1, list.map { System.identityHashCode(it.genre) }.distinct().size)
            assertEquals(4, list.map { System.identityHashCode(it.rating) }.distinct().size)
            assertEquals(3, list.map { System.identityHashCode(it.releaseDate) }.distinct().size)
            assertEquals(2, list.map { System.identityHashCode(it.categoryId) }.distinct().size)
        }
    }
}
