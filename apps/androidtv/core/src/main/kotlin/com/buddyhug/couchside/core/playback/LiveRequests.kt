package com.buddyhug.couchside.core.playback

import com.buddyhug.couchside.core.channels.ProviderCapacity
import com.buddyhug.couchside.core.xtream.XtreamAccount
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One per shared live player. All calls run on the owner's dispatcher. The only possible
 * destination is the selection itself. Guide IDs, names and game listings cannot establish
 * that a different provider carries the same regional, language and time-shift variant.
 * Keep neither addresses nor an account response here.
 */
class LiveRequests {
    data class Target(val viewer: String, val source: String, val channel: String)

    private class Request(val target: Target) {
        var pending = true
        var diagnosed = false
    }

    // Object identity distinguishes A -> B -> A, even when both A checks finish together.
    private var current: Request? = null

    fun clear() {
        current = null
    }

    /** OK expands this exact viewer's active channel, even if the picture is still loading.
     * A different source, a failed stream or a pending provider check needs a fresh selection.
     */
    fun canExpand(target: Target, carrying: Boolean): Boolean {
        val request = current ?: return false
        return carrying && !request.pending && request.target == target
    }

    /** A preview opens synchronously, superseding any suspended full-screen request. */
    fun preview(target: Target) {
        current = Request(target).apply { pending = false }
    }

    /**
     * Exactly one decision for a current command. A null usage allows the original feed,
     * including when capacity is unknown. Repeated Retry presses share the pending check.
     */
    suspend fun select(
        target: Target,
        retry: Boolean,
        alreadyOn: Boolean,
        eligible: () -> Boolean,
        account: (suspend () -> XtreamAccount?)?,
        decide: (fullUsage: String?) -> Unit,
    ): Boolean {
        if (!eligible()) return false
        val previous = current
        if (retry && (previous?.target != target || previous.pending)) return false
        val request = Request(target)
        current = request
        try {
            if (alreadyOn) return false
            val usage = account?.invoke()?.fullUsage()
            currentCoroutineContext().ensureActive()
            if (current !== request || !eligible()) return false
            request.diagnosed = usage != null
            decide(usage)
            return true
        } finally {
            request.pending = false
        }
    }

    /** Only one explanation per failed request. An old answer must never replace a new tune. */
    suspend fun diagnose(target: Target, account: suspend () -> XtreamAccount?): String? {
        val request = current ?: return null
        if (request.target != target || request.pending || request.diagnosed) return null
        request.diagnosed = true
        val usage = account()?.fullUsage()
        currentCoroutineContext().ensureActive()
        return usage.takeIf { current === request }
    }

    private fun XtreamAccount.fullUsage(): String? =
        if (ProviderCapacity.isFull(this)) ProviderCapacity.usage(this) else null
}
