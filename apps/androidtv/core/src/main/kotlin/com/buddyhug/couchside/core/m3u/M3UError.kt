package com.buddyhug.couchside.core.m3u

/**
 * What can go wrong with an M3U source. The messages are written for the
 * person at the TV, and never include URLs: those can carry a login.
 */
sealed class M3UException(message: String) : Exception(message) {
    /** The playlist address can't be turned into an http(s) URL. */
    data object InvalidPlaylistAddress : M3UException(
        "That playlist address doesn't look right. Enter the whole address, such as http://192.168.1.50:8089/devices/ANY/channels.m3u.",
    )

    /** The guide address can't be turned into an http(s) URL. */
    data object InvalidGuideAddress : M3UException(
        "That guide address doesn't look right. Enter the whole address, or leave it empty.",
    )

    /** The playlist's server answered with an HTTP error. */
    data class PlaylistHttpStatus(val code: Int) : M3UException(
        "The playlist's server answered with an error (HTTP $code). Check the address.",
    )

    /** The guide's server answered with an HTTP error. */
    data class GuideHttpStatus(val code: Int) : M3UException(
        "The guide's server answered with an error (HTTP $code). Check the address.",
    )

    /** The answer wasn't an M3U playlist. */
    data object NotAPlaylist : M3UException("That address doesn't lead to an M3U playlist. Check it and try again.")

    /**
     * The playlist is bigger than Couchside holds in memory
     * ([com.buddyhug.couchside.core.MAX_RESPONSE_BYTES]), as a provider's
     * playlist that lists every movie and series too can be.
     */
    data class PlaylistTooBig(val limit: Long) : M3UException(
        "That playlist is too big for the Shield: more than ${limit / (1024 * 1024)} MB. A provider's playlist gets " +
            "that big when it lists every movie and series too, so add your provider's Xtream login instead.",
    )

    /** The playlist has no channel with an http(s) stream. */
    data object NoChannels : M3UException(
        "The playlist has no channels Couchside can play. It needs http or https streams.",
    )

    /** The source has no guide address. */
    data object NoGuide : M3UException("This source has no guide address.")

    /** The answer wasn't an XMLTV guide. */
    data object NotAGuide : M3UException("That guide address doesn't lead to an XMLTV guide.")

    /** The guide reads, but lists none of the playlist's channels. */
    data object GuideMatchesNoChannels : M3UException(
        "The guide doesn't list any of the playlist's channels. Check that both addresses are for the same source.",
    )
}
