package com.buddyhug.couchside.core.karaoke

import kotlinx.serialization.Serializable

/** Whether this TV can read Spotify playlists (docs/bridge-api.md, Spotify playlists): `off`, `signed_out` or `ready`. */
@Serializable
data class SpotifyStatus(val state: String = "off", val problem: String? = null) {
    val ready: Boolean get() = state == "ready"
    val off: Boolean get() = state == "off"

    companion object {
        fun decode(body: String): SpotifyStatus? = decodeKaraoke(serializer(), body)
    }
}

/** The link a phone opens to sign this TV in. */
@Serializable
data class SpotifyLink(val url: String) {
    companion object {
        fun decode(body: String): SpotifyLink? = decodeKaraoke(serializer(), body)
    }
}

@Serializable
data class SpotifyPlaylist(val id: String, val name: String, val owner: String = "", val songs: Int = 0) {
    /** "David · 42 songs" */
    val line: String get() = listOf(owner, if (songs == 1) "1 song" else "$songs songs").filter { it.isNotBlank() }.joinToString(" · ")
}

@Serializable
data class SpotifyPlaylists(val playlists: List<SpotifyPlaylist> = emptyList()) {
    companion object {
        fun decode(body: String): SpotifyPlaylists? = decodeKaraoke(serializer(), body)
    }
}

/** A song's name from a playlist. Nothing plays from Spotify: the name is looked for in the songs folder or on YouTube. */
@Serializable
data class SpotifySong(val title: String, val artist: String = "") {
    /**
     * What to search for: the title without the extras no karaoke song has ("- 2011 Remaster",
     * "(feat. Someone)"), and the first singer.
     */
    val search: String
        get() {
            val plain = title.replace(EXTRA_END, "").replace(EXTRA_BRACKETS, " ").replace(Regex("\\s+"), " ").trim().ifEmpty { title }
            return "$plain ${artist.substringBefore(',')}".trim()
        }

    private companion object {
        const val EXTRA = "remaster(?:ed)?|live|radio edit|single version|album version|mono|stereo|bonus track|deluxe|feat\\.?|ft\\.?"
        val EXTRA_END = Regex("\\s+-\\s+(?:[^-]*\\b)?(?:$EXTRA)(?:\\b|\\s).*$", RegexOption.IGNORE_CASE)
        val EXTRA_BRACKETS = Regex("\\s*[(\\[](?:with\\s|from\\s|(?:[^)\\]]*\\b)?(?:$EXTRA)(?:\\b|\\s))[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
    }
}

@Serializable
data class SpotifySongs(val songs: List<SpotifySong> = emptyList()) {
    companion object {
        fun decode(body: String): SpotifySongs? = decodeKaraoke(serializer(), body)
    }
}
