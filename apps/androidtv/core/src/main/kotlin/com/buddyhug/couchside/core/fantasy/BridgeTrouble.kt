package com.buddyhug.couchside.core.fantasy

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Why the TV can't reach the bridge, in words that say what to do about it. The bridge
 * runs on a PC at home, so the two usual causes are told apart: the PC answers but the
 * bridge isn't running on it, or the PC doesn't answer at all.
 */
object BridgeTrouble {
    const val NOT_RUNNING = "The bridge isn't running on your PC."
    const val PC_AWAY = "Your PC isn't answering. It may be off or asleep."

    /**
     * [status]: the HTTP status the bridge's address answered a connection with, if it answered.
     * 502 to 504 come from what stands in front of the bridge (Tailscale Serve) when the
     * bridge itself is down.
     */
    fun reason(t: Throwable, status: Int?): String = when {
        status != null && status in 502..504 -> NOT_RUNNING
        status != null -> "The bridge answered HTTP $status."
        t is UnknownHostException -> "Can't find the bridge's address."
        t is ConnectException && refused(t) -> NOT_RUNNING
        t is ConnectException || t is NoRouteToHostException || t is SocketTimeoutException -> PC_AWAY
        else -> "The connection to the bridge dropped."
    }

    /** What to do about [reason], or null when waiting is all there is. */
    fun hint(reason: String): String? = when (reason) {
        NOT_RUNNING -> "Start it there: npm run dev in the bridge folder. npm run autostart makes it start with Windows."
        PC_AWAY -> "Wake it up, and check it's on your home network."
        else -> null
    }

    /** A few words for a small label. */
    fun short(reason: String): String = when (reason) {
        NOT_RUNNING -> "Bridge isn't running"
        PC_AWAY -> "PC isn't answering"
        else -> "Reconnecting…"
    }

    /** The PC turned the connection down: nothing listens on the bridge's port. */
    private fun refused(t: Throwable): Boolean =
        generateSequence(t) { it.cause.takeIf { cause -> cause !== it } }.take(5).any { it.message?.contains("refused", ignoreCase = true) == true }
}
