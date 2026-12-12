package com.buddyhug.couchside.core

import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xtream.XtreamAccount
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamException
import kotlinx.coroutines.CancellationException
import java.time.Instant

/**
 * A new source its server answered, ready to save: an Xtream login or an M3U
 * playlist, and the player the server answered ([askAsPlayers]; null for
 * Couchside itself).
 */
sealed interface CheckedSource {
    val player: PlayerAgent?

    data class Xtream(
        val credentials: XtreamCredentials,
        val account: XtreamAccount,
        override val player: PlayerAgent?,
    ) : CheckedSource

    data class M3U(val address: M3UAddress, override val player: PlayerAgent?) : CheckedSource
}

/**
 * Checks a new Xtream login. A provider's M3U link carries the same login as
 * its Xtream details, and some providers answer only one way of asking: the
 * playlist but not the login check, or the login check from another address
 * than the playlist's. So when the login was read out of a link ([link]),
 * unchanged, and the server turns away every player asking for the login
 * check, the link is checked as an M3U playlist instead. When that fails
 * too, throws [BothWaysFailedException].
 */
suspend fun checkXtreamSource(
    credentials: XtreamCredentials,
    link: String?,
    http: HttpGetting,
    now: Instant = Instant.now(),
): CheckedSource {
    try {
        val (account, player) = XtreamClient(credentials, http).checkNewSource()
        return CheckedSource.Xtream(credentials, account, player)
    } catch (e: TurnedAwayException) {
        // A login typed over the link's isn't the link's, so the link says nothing about it.
        if (link == null || XtreamCredentials.fromLink(link) != credentials) throw e
        return otherWay(e, "the link as an M3U playlist") {
            val (address, player) = M3UClient(M3UAddress.create(link), http).checkNewSource(now)
            CheckedSource.M3U(address, player)
        }
    }
}

/**
 * Checks a new M3U playlist. When the playlist's link carries an Xtream
 * login, as a provider's link does, and the server turns away every player
 * asking for the playlist, or the playlist is too big to load
 * ([M3UException.PlaylistTooBig]), the login is checked as an Xtream login
 * instead. Some providers turn playlist downloads away, and a provider's
 * playlist that lists every movie and series too can run to 100 MB, while
 * an Xtream login loads its channels a folder at a time. When that fails
 * too, throws [BothWaysFailedException].
 */
suspend fun checkM3USource(address: M3UAddress, http: HttpGetting, now: Instant = Instant.now()): CheckedSource {
    try {
        val (checked, player) = M3UClient(address, http).checkNewSource(now)
        return CheckedSource.M3U(checked, player)
    } catch (e: TurnedAwayException) {
        return asXtreamLogin(address, e, http)
    } catch (e: M3UException.PlaylistTooBig) {
        return asXtreamLogin(address, e, http)
    }
}

/** Checks the Xtream login in a playlist's link after [first] stopped the playlist, or throws [first] when there's none. */
private suspend fun asXtreamLogin(address: M3UAddress, first: Exception, http: HttpGetting): CheckedSource {
    val login = XtreamCredentials.fromLink(address.playlist) ?: throw first
    return otherWay(first, "the login in the link as an Xtream login") {
        val (account, player) = XtreamClient(login, http).checkNewSource()
        CheckedSource.Xtream(login, account, player)
    }
}

/**
 * Tries the other way of asking for a new source after the first way
 * ([first]) didn't work. When the other way fails too and says the login
 * is wrong or the account isn't active, that's what to fix, so that's
 * what's thrown. Otherwise the first way's problem is, saying the other
 * way was [tried].
 */
private suspend fun otherWay(
    first: Exception,
    tried: String,
    check: suspend () -> CheckedSource,
): CheckedSource = try {
    check()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    if (e is XtreamException.LoginRejected || e is XtreamException.AccountNotActive) throw e
    throw BothWaysFailedException(first, tried)
}

/**
 * A new source didn't work the way it was given ([first]: the server turned
 * every player away, or the playlist was too big), and asking the other
 * way with the same link didn't work either. The message is the first
 * way's, saying the other was tried. Like the core's other messages, it
 * never holds an address.
 */
class BothWaysFailedException(val first: Exception, tried: String) : Exception(
    "${first.message} Trying $tried didn't work either.",
    first,
)
