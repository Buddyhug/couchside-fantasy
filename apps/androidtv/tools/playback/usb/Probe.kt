import com.buddyhug.couchside.core.*
import com.buddyhug.couchside.core.channels.ProviderCapacity
import com.buddyhug.couchside.core.playback.*
import com.buddyhug.couchside.core.xtream.*
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

private const val base = "http://127.0.0.1:18787"
private object LocalOnly : HttpGetting {
    val client = OkHttpClient.Builder().followRedirects(false).build()
    override fun askingAs(player: PlayerAgent?) = this
    override suspend fun get(url: String): HttpResponse {
        check(url.startsWith("$base/"))
        return client.newCall(Request.Builder().url(url).build()).execute().use { it.toHttpResponse() }
    }
}
fun main(args: Array<String>) = runBlocking {
    val us = XtreamClient(XtreamCredentials.create(base,"us","lab"), LocalOnly)
    val ca = XtreamClient(XtreamCredentials.create(base,"ca","lab"), LocalOnly)
    val source = us.liveStreams("1").single()
    val other = ca.liveStreams("1").single()
    check(source.epgChannelId != other.epgChannelId)
    check(ProviderCapacity.sameChannel(source.name,source.epgChannelId,sequenceOf(other),{it.name},{it.epgChannelId})==other)
    val gate = LiveRequests()
    val target = LiveRequests.Target("viewer", "us", source.id.toString())
    var refused = 0
    var openings = 0
    var tick = 0L
    val trace = PlaybackTrace { tick }
    val probe = trace.player(MediaKind.LIVE)
    suspend fun attempt(retry: Boolean, healthy: Boolean=false) {
        val before = tick
        gate.select(target, retry, healthy, {true}, {us.account()}) { full ->
            probe.select(if (retry) StartKind.RETRY else StartKind.FULL,before)
            if (full != null) {
                refused++
                probe.fail()
            } else {
                val address = us.credentials.liveStreamUrl(source.id, XtreamStreamFormat.HLS)
                check(address.startsWith("$base/live/us/"))
                probe.open(StreamKind.HLS)
                probe.prepare()
                LocalOnly.client.newCall(Request.Builder().url(address).build()).execute().use { r ->
                    check(r.code==200)
                    val manifest=r.body.string()
                    check("/segment/us/" in manifest && "/segment/ca/" !in manifest)
                }
                openings++
            }
        }
    }
    val busy=File(args.single(),"busy")
    check(busy.createNewFile())
    try {
        check(!ProviderCapacity.isFull(ca.account()))
        attempt(false)
        check(openings==0 && refused==1)
    } finally { busy.delete() }
    attempt(true)
    attempt(false,true)
    check(openings==1 && refused==1)
    val snapshot=trace.snapshot()
    check(snapshot.counts[TraceEvent.PREPARE]==1L && snapshot.counts[TraceEvent.OPEN]==1L)
    println("PASS   Kotlin Xtream client with local HTTP streams and synthetic account responses")
    println("PASS   Deliberate US/CA name collision reproduced in suggestion matcher")
    println("PASS   Full US slot, CA free: one refusal, zero alternate opens")
    println("PASS   Freed slot and one retry: one US manifest fetched, one prepare marker")
    println("PASS   Reselect while healthy: no extra opens or prepares")
    println("Host-only selection and HTTP test. No Media3 decoder or device timing.")
    LocalOnly.client.dispatcher.executorService.shutdown()
}
