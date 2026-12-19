package com.buddyhug.couchside.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.buddyhug.couchside.core.distinctTrackLabels
import java.util.Locale

/** One of a stream's audio or caption tracks, to pick from. */
class TrackChoice internal constructor(
    /** What to call it: its name or language, with more when that's what tells two apart. */
    val label: String,
    val isSelected: Boolean,
    internal val group: TrackGroup,
    internal val index: Int,
    /** Its language, or null when the stream doesn't say. */
    internal val language: String?,
)

/**
 * What the person picked last in the player, for the channels after, kept
 * while Couchside runs. Until they pick, captions follow the Shield's own
 * captions setting.
 */
class TrackPreferences {
    var audioLanguage: String? = null

    /** Whether captions are on, or null to follow the Shield's captions setting. */
    var captionsOn: Boolean? = null
    var captionsLanguage: String? = null

    /** Preferred Xtream live format: HLS (.m3u8) by default for smoother segment buffering, toggleable to MPEG-TS. */
    var preferHls: Boolean = true

    /** False uses Shield hardware decoders with FFmpeg software fallback; true prefers FFmpeg software decoders. */
    var preferSoftwareDecoders: Boolean = false
}

/** The tracks of [type] the Shield can play, labeled so no two read the same. */
@OptIn(UnstableApi::class)
internal fun trackChoices(tracks: Tracks, type: Int): List<TrackChoice> {
    class Found(val format: Format, val group: Tracks.Group, val index: Int)
    val found = ArrayList<Found>()
    for (group in tracks.groups) {
        if (group.type != type) continue
        for (index in 0 until group.length) {
            if (group.isTrackSupported(index)) found += Found(group.getTrackFormat(index), group, index)
        }
    }
    val labels = distinctTrackLabels(
        found.map { trackName(it.format, type) },
        found.map { if (type == C.TRACK_TYPE_AUDIO) audioDetails(it.format) else captionDetails(it.format) },
    )
    return found.mapIndexed { n, it ->
        val language = it.format.language?.takeUnless { tag -> tag.isBlank() || tag == C.LANGUAGE_UNDETERMINED }
        TrackChoice(labels[n], it.group.isTrackSelected(it.index), it.group.mediaTrackGroup, it.index, language)
    }
}

/** A track's own name, or its language, or what it is. */
private fun trackName(format: Format, type: Int): String =
    format.label?.trim()?.takeIf { it.isNotEmpty() }
        ?: format.language?.let(::languageName)
        ?: if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Captions"

/** What can tell two audio tracks apart: what it's for, its channels, its format. */
private fun audioDetails(format: Format): List<String?> = listOf(
    when {
        format.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 -> "Audio description"
        format.roleFlags and C.ROLE_FLAG_COMMENTARY != 0 -> "Commentary"
        else -> null
    },
    when (format.channelCount) {
        Format.NO_VALUE -> null
        1 -> "Mono"
        2 -> "Stereo"
        6 -> "5.1"
        8 -> "7.1"
        else -> "${format.channelCount} channels"
    },
    when (format.sampleMimeType) {
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_AC3 -> "Dolby Digital"
        MimeTypes.AUDIO_E_AC3 -> "Dolby Digital Plus"
        MimeTypes.AUDIO_E_AC3_JOC -> "Dolby Atmos"
        MimeTypes.AUDIO_AC4 -> "Dolby AC-4"
        MimeTypes.AUDIO_DTS -> "DTS"
        MimeTypes.AUDIO_DTS_HD -> "DTS-HD"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_MPEG_L2 -> "MP2"
        MimeTypes.AUDIO_OPUS -> "Opus"
        else -> null
    },
)

/** What can tell two caption tracks apart: the kind, then whether it's only for foreign speech. */
private fun captionDetails(format: Format): List<String?> = listOf(
    when (format.sampleMimeType) {
        MimeTypes.APPLICATION_CEA608, MimeTypes.APPLICATION_CEA708 -> "CC"
        else -> "Subtitles"
    },
    if (format.selectionFlags and C.SELECTION_FLAG_FORCED != 0) "Forced" else null,
)

/** A language's name in the Shield's language, such as English for en, or the tag itself when it's not known. */
private fun languageName(tag: String): String? {
    if (tag.isBlank() || tag == C.LANGUAGE_UNDETERMINED) return null
    val name = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.getDefault())
    return name.takeIf { it.isNotBlank() && it != tag }?.replaceFirstChar { it.titlecase(Locale.getDefault()) } ?: tag
}
