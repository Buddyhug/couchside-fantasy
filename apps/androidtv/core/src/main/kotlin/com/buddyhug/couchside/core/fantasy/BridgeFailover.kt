package com.buddyhug.couchside.core.fantasy

import okhttp3.HttpUrl

/**
 * Which of the bridge's addresses the TV uses now. The first is the main one (usually the
 * home network's, such as http://192.168.1.234:8787) and the second an optional fallback
 * (usually Tailscale's). Both reach the same bridge, so the device token works on either.
 *
 * The main address always goes first: a failure moves on to the fallback at once, and when
 * both have failed in a row the caller waits (its backoff) and begins again at the main one.
 */
class BridgeFailover {
    var index = 0
        private set

    private var failedInRound = 0

    /** True while the fallback is the address in use. */
    val onFallback: Boolean get() = index > 0

    /** The address in use among [addresses], falling back to the first when the list shrank. */
    fun active(addresses: List<HttpUrl>): HttpUrl? = addresses.getOrNull(index) ?: addresses.firstOrNull()

    /** A connection worked: the next failure starts a new round. */
    fun succeeded() {
        failedInRound = 0
    }

    /**
     * The address in use failed. True when the other one should be tried right away; false when
     * every address has failed this round, the next try is after a wait, and it starts at the main one.
     */
    fun failed(count: Int): Boolean {
        if (count <= 1) {
            index = 0
            failedInRound = 0
            return false
        }
        failedInRound++
        if (failedInRound < count) {
            index = (index + 1) % count
            return true
        }
        failedInRound = 0
        index = 0
        return false
    }

    /** Use the address at [to] (the main one is 0), as when the main one answers again. */
    fun switchTo(to: Int) {
        index = to
        failedInRound = 0
    }

    fun reset() = switchTo(0)

    companion object {
        /** The main address, then the fallback when it is a different one. Unusable ones are left out. */
        fun addresses(main: String?, fallback: String?): List<HttpUrl> {
            val first = main?.let(BridgeHttp::address)
            val second = fallback?.let(BridgeHttp::address)
            return listOfNotNull(first, second?.takeIf { it != first })
        }
    }
}
