package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.guide.GuideProgram
import kotlinx.coroutines.CompletableDeferred
import java.time.Instant
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

/**
 * Files in CouchsideKit's Tests/CouchsideKitTests/Fixtures, which the build
 * adds to this module's test resources.
 */
object Fixture {
    fun data(path: String): ByteArray =
        Fixture::class.java.classLoader.getResource(path)?.readBytes() ?: error("No fixture at $path")

    fun text(path: String): String = String(data(path), Charsets.UTF_8)
}

/** Answers every request with the same body and status, and remembers the URLs. */
class FakeHttp(private val body: ByteArray, private val status: Int = 200) : HttpGetting {
    constructor(body: String, status: Int = 200) : this(body.toByteArray(), status)

    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override suspend fun get(url: String): HttpResponse {
        requests += url
        return HttpResponse(body, status)
    }

    /** It answers every player the same. */
    override fun askingAs(player: PlayerAgent?): HttpGetting = this
}

/** Answers each URL with its own body and status, 404 for any other, and remembers the URLs asked for. */
class RoutedHttp(private val routes: Map<String, Pair<ByteArray, Int>>) : HttpGetting {
    val requests: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override suspend fun get(url: String): HttpResponse {
        requests += url
        val (body, status) = routes[url] ?: ("Not found".toByteArray() to 404)
        return HttpResponse(body, status)
    }

    /** It answers every player the same. */
    override fun askingAs(player: PlayerAgent?): HttpGetting = this
}

/**
 * A server that answers each player its own way, as some providers do:
 * with the server [servers] gives for it, or with a bare 404 for a player
 * it doesn't list (null is Couchside). Remembers who asked for what.
 */
class PlayerHttp private constructor(
    private val servers: Map<PlayerAgent?, HttpGetting>,
    private val player: PlayerAgent?,
    val requests: MutableList<Pair<PlayerAgent?, String>>,
) : HttpGetting {
    constructor(servers: Map<PlayerAgent?, HttpGetting>) : this(servers, null, Collections.synchronizedList(mutableListOf()))

    /** Answers only [player], with [server]. */
    constructor(player: PlayerAgent?, server: HttpGetting) : this(mapOf(player to server))

    /** Who asked, in order. */
    val askers: List<PlayerAgent?>
        get() = requests.map { it.first }

    override suspend fun get(url: String): HttpResponse {
        requests += player to url
        return servers[player]?.get(url) ?: HttpResponse("<html><body>404 Not Found</body></html>".toByteArray(), 404)
    }

    override fun askingAs(player: PlayerAgent?): HttpGetting = PlayerHttp(servers, player, requests)
}

/** Sunday 2026-12-13, the day the guide fixtures are set on, and a few of its programs. All times are UTC. */
object Sunday {
    val midnight: Instant = Instant.ofEpochSecond(1_797_120_000)

    fun at(hour: Int, minute: Int = 0): Instant = midnight.plusSeconds(hour * 3_600L + minute * 60L)

    val pregame = GuideProgram("Pregame Show", start = at(17), end = at(18))
    val game = GuideProgram("Football: Hawks at Owls", start = at(18), end = at(21, 15))
    val highlights = GuideProgram("Late Highlights", start = at(21, 15), end = at(22))
}

/** A clock that moves only when a test moves it. */
class TestClock(start: Instant) {
    @Volatile
    var now: Instant = start
}

/** Holds whoever waits on it until the test opens it. */
class Gate {
    private val opened = CompletableDeferred<Unit>()

    /** How many have arrived, held or not. */
    val arrivals = AtomicInteger()

    suspend fun wait() {
        arrivals.incrementAndGet()
        opened.await()
    }

    fun open() {
        opened.complete(Unit)
    }
}

/** Tracks how many things run at once, and the most there ever were. */
class Probe {
    private var running = 0

    @Volatile
    var peak = 0
        private set

    @Synchronized
    fun enter() {
        running += 1
        peak = maxOf(peak, running)
    }

    @Synchronized
    fun leave() {
        running -= 1
    }
}

/** Runs a suspending block and returns what it throws, failing when it throws nothing or something else. */
suspend inline fun <reified T : Throwable> assertFailsWith(block: suspend () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw AssertionError("Expected ${T::class.simpleName}, but got $e", e)
    }
    throw AssertionError("Expected ${T::class.simpleName}, but nothing was thrown")
}
