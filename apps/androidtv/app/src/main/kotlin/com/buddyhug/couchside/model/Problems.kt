package com.buddyhug.couchside.model

import com.buddyhug.couchside.core.BothWaysFailedException
import com.buddyhug.couchside.core.ResponseTooLargeException
import com.buddyhug.couchside.core.TurnedAwayException
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.xtream.XtreamException
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** What [load] gives, or null when the source can't be reached or answers with something else. */
internal suspend fun <T> orNull(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/**
 * What went wrong, for the person at the TV. Network errors get written
 * here rather than shown as they come, because their messages can hold
 * addresses, and addresses can hold logins.
 */
fun problemText(error: Throwable): String = when (error) {
    is XtreamException, is M3UException, is TurnedAwayException, is BothWaysFailedException, is StoreException ->
        error.message ?: SOMETHING_WENT_WRONG
    is ResponseTooLargeException -> "The server's answer is too big for the Shield to hold."
    is UnknownHostException -> "Couldn't find that server. Check the address, and that the Shield is online."
    is SocketTimeoutException -> "The server took too long to answer. Try again in a minute."
    is ConnectException -> "Couldn't connect to the server. Check the address, and that the server is on."
    is SSLException -> "Couldn't make a secure connection to the server."
    is IOException -> "Couldn't reach the server. Check the address and your network."
    else -> SOMETHING_WENT_WRONG
}

private const val SOMETHING_WENT_WRONG = "Something went wrong. Try again."
