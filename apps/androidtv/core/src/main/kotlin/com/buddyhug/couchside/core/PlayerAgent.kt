package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xtream.XtreamException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttp

/**
 * A player Couchside can ask a server as. Some providers answer only
 * players they know and turn the rest away, often with a bare 404 that
 * doesn't say why. When a server turns Couchside away while a source is
 * being added, Couchside asks again as each of these, in this order, and
 * keeps the first one the server answers ([askAsPlayers]). The source's
 * lists, guide and streams are then asked for the same way. The names are
 * saved with the source, so don't change them.
 */
@Serializable
enum class PlayerAgent(
    /** The User-Agent header. */
    val userAgent: String,
    /** What the app calls it. */
    val label: String,
) {
    @SerialName("vlc")
    VLC("VLC/3.0.21 LibVLC/3.0.21", "VLC"),

    /** OkHttp's own User-Agent, which many Android players send. */
    @SerialName("okhttp")
    OKHTTP("okhttp/${OkHttp.VERSION}", "a generic Android app"),

    @SerialName("browser")
    BROWSER(
        "Mozilla/5.0 (Linux; Android 11; SHIELD Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36",
        "a web browser",
    ),
}

/** What [askAsPlayers] got, and who it asked as: null for Couchside itself. */
data class PlayerAnswer<T>(val value: T, val player: PlayerAgent?)

/**
 * Runs [attempt] asking as Couchside, then as each [PlayerAgent] in turn
 * for as long as the server turns it away ([isTurnedAway]), and returns the
 * first answer. When the server turns them all away, throws
 * [TurnedAwayException] with what Couchside's own attempt threw. Any other
 * problem is thrown as it comes: a login the server read and turned down
 * isn't tried again, so a wrong password costs one request, not four, and a
 * server that's down isn't asked four times either.
 */
suspend fun <T> askAsPlayers(http: HttpGetting, attempt: suspend (HttpGetting) -> T): PlayerAnswer<T> {
    var first: Exception? = null
    for (player in listOf(null) + PlayerAgent.entries) {
        try {
            return PlayerAnswer(attempt(http.askingAs(player)), player)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTurnedAway(e)) throw e
            if (first == null) first = e
        }
    }
    throw TurnedAwayException(first!!)
}

/**
 * Whether the server may have turned away the player rather than the
 * request: an HTTP status that says no (a 4xx, other than "too slow" and
 * "too many"), or an answer that isn't what the server should send, such
 * as a web page saying no.
 */
internal fun isTurnedAway(error: Throwable): Boolean = when (error) {
    is XtreamException.LoginRejected -> error.status != null
    is XtreamException.HttpStatus -> saysNo(error.code)
    is XtreamException.UnexpectedResponse -> true
    is M3UException.PlaylistHttpStatus -> saysNo(error.code)
    is M3UException.GuideHttpStatus -> saysNo(error.code)
    is M3UException.NotAPlaylist -> true
    else -> false
}

/** 4xx, but not 408 (the request took too long) or 429 (too many requests: asking again makes it worse). */
private fun saysNo(status: Int): Boolean = status in 400..499 && status != 408 && status != 429

/**
 * The server turned away Couchside and every [PlayerAgent]. The message is
 * the one Couchside's own attempt got ([first]), and says the players were
 * tried too. Like the core's other messages, it never holds an address.
 */
class TurnedAwayException(val first: Exception) : Exception(
    "${first.message} Couchside also asked as ${PlayerAgent.entries.map { it.label }.spokenList()}, " +
        "and the server turned those away too.",
    first,
)

/** "a, b and c". */
private fun List<String>.spokenList(): String =
    if (size < 2) joinToString("") else dropLast(1).joinToString(", ") + " and " + last()
