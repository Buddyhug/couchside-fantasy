package com.buddyhug.couchside.core.channels

import com.buddyhug.couchside.core.xtream.XtreamAccount

/**
 * Whether an Xtream account has a stream free, from its `active_cons` and
 * `max_connections`, and how to find the same channel on another source
 * when it doesn't. Ported from SundayRoom's source failover planner.
 */
object ProviderCapacity {
    /**
     * Whether one more stream would go over the account's limit. [ownStreams]
     * is how many of the active streams are this TV's own and stop when it
     * switches, such as the channel playing now on the same account. An
     * account that doesn't give both numbers is never full.
     */
    fun isFull(account: XtreamAccount, ownStreams: Int = 0): Boolean {
        val max = account.maxConnections?.takeIf { it > 0 } ?: return false
        val active = account.activeConnections ?: return false
        return active - ownStreams.coerceAtLeast(0) >= max
    }

    /** "2 of 2 streams in use", for telling the person why, or null when the account doesn't say. */
    fun usage(account: XtreamAccount): String? {
        val max = account.maxConnections?.takeIf { it > 0 } ?: return null
        val active = account.activeConnections ?: return null
        return "$active of $max ${if (max == 1) "stream" else "streams"} in use"
    }

    private val COUNTRY_MARK = Regex("""^\s*[\[(|]?\s*[A-Za-z]{2,4}\s*(?:[\])|:\-–—•★⚡▎┃]|\s\|)\s*""")
    private val QUALITY = Regex("""(?i)(?<![a-z0-9])(uhd|fhd|hd|sd|hq|4k|8k|hevc|h\.?265|h\.?264|1080[pi]?|720p?|2160p?|50\s*fps|60\s*fps|fps|raw|backup|alt|vip|\(?east\)?|\(?e\))(?![a-z0-9])""")
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")

    /**
     * A channel's name reduced to what's the same across providers: no
     * country mark, quality tags, or punctuation. "US | ESPN 2 FHD" and
     * "ESPN2 HD" both give "espn2". Empty when nothing is left.
     */
    fun nameKey(name: String): String {
        var text = COUNTRY_MARK.replace(name, "")
        text = text.replace("ᵁᴴᴰ", " ").replace("ᴴᴰ", " ")
        text = QUALITY.replace(text, " ")
        return NOT_WORD.replace(text, "").lowercase()
    }

    /**
     * For suggestions only. This deliberately loses regional and timing information.
     * The channel among [candidates] that is the same as one named [name]
     * with guide id [guideId]: the same guide id first, then the same
     * [nameKey]. Among several, the first in order.
     */
    fun <T> sameChannel(
        name: String,
        guideId: String?,
        candidates: Sequence<T>,
        candidateName: (T) -> String,
        candidateGuideId: (T) -> String?,
    ): T? {
        val id = guideId?.trim()?.takeIf { it.isNotEmpty() }
        val key = nameKey(name)
        var byName: T? = null
        for (candidate in candidates) {
            if (id != null && candidateGuideId(candidate)?.trim().equals(id, ignoreCase = true)) return candidate
            if (byName == null && key.isNotEmpty() && nameKey(candidateName(candidate)) == key) {
                byName = candidate
                if (id == null) return candidate
            }
        }
        return byName
    }
}
