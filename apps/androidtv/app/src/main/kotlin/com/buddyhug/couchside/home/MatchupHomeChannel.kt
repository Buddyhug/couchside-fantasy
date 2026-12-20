package com.buddyhug.couchside.home

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import com.buddyhug.couchside.MainActivity
import com.buddyhug.couchside.core.fantasy.HomeChannelText
import com.buddyhug.couchside.core.fantasy.Matchup

/**
 * Publishes the current fantasy matchup to the NVIDIA Shield / Android TV Home Screen
 * ("Top Shelf", HANDOFF §7 Phase 5) as a preview channel using standard `TvContract`.
 * Failures (e.g. emulator without the TV launcher provider) are ignored quietly.
 */
object MatchupHomeChannel {
    private const val INTERNAL_CHANNEL_ID = "couchside_fantasy_matchup"
    private const val INTERNAL_PROGRAM_ID = "couchside_current_matchup"
    private val CHANNELS_URI: Uri = TvContract.Channels.CONTENT_URI
    private val PREVIEW_PROGRAMS_URI: Uri = Uri.parse("content://android.media.tv/preview_program")

    // What was last written, so a matchup that changed in ways the card doesn't show (a
    // player's state, a projection) writes nothing. The ids save two queries of the TV
    // provider on each write; they're looked up again after a write fails.
    private var channelId: Long? = null
    private var programId: Long? = null
    private var written: Pair<String, String>? = null

    /**
     * Shows [matchup] on the card. During games the matchup changes every few seconds, so
     * this writes to the TV provider only when the card's title or subtitle would change:
     * each write is calls into another process and wakes the launcher, over the video.
     */
    @Synchronized
    fun publish(context: Context, matchup: Matchup) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val text = HomeChannelText.title(matchup) to HomeChannelText.subtitle(matchup)
        if (text == written) return
        try {
            val resolver = context.contentResolver
            val channel = channelId ?: findOrCreateChannel(context)?.also { channelId = it } ?: return
            val launchUri = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .toUri(Intent.URI_INTENT_SCHEME)

            val values = ContentValues().apply {
                put("channel_id", channel)
                put("type", 0) // TYPE_MOVIE / generic live card
                put("title", text.first)
                put("short_description", text.second)
                put("intent_uri", launchUri)
                put("internal_provider_id", INTERNAL_PROGRAM_ID)
                put("browsable", 1)
                put("weight", 100)
            }

            val existing = programId ?: findProgramId(context, channel)
            val updated = existing != null &&
                resolver.update(ContentUris.withAppendedId(PREVIEW_PROGRAMS_URI, existing), values, null, null) > 0
            programId = if (updated) existing else resolver.insert(PREVIEW_PROGRAMS_URI, values)?.let(ContentUris::parseId)
            if (programId != null) written = text else channelId = null
        } catch (_: Exception) {
            // Device launcher doesn't support preview channels or denied permission, or the
            // channel was removed: look it up again next time.
            channelId = null
            programId = null
        }
    }

    private fun findOrCreateChannel(context: Context): Long? {
        val resolver = context.contentResolver
        resolver.query(
            CHANNELS_URI,
            arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID),
            null,
            null,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == INTERNAL_CHANNEL_ID) return cursor.getLong(0)
            }
        }

        val launchUri = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .toUri(Intent.URI_INTENT_SCHEME)
        val values = ContentValues().apply {
            put(TvContract.Channels.COLUMN_TYPE, TvContract.Channels.TYPE_PREVIEW)
            put(TvContract.Channels.COLUMN_DISPLAY_NAME, "Couchside Fantasy")
            put(TvContract.Channels.COLUMN_DESCRIPTION, "Your live fantasy football matchup")
            put(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI, launchUri)
            put(TvContract.Channels.COLUMN_INTERNAL_PROVIDER_ID, INTERNAL_CHANNEL_ID)
        }
        val inserted = resolver.insert(CHANNELS_URI, values) ?: return null
        val id = ContentUris.parseId(inserted)
        TvContract.requestChannelBrowsable(context, id)
        return id
    }

    private fun findProgramId(context: Context, channelId: Long): Long? {
        context.contentResolver.query(
            PREVIEW_PROGRAMS_URI,
            arrayOf("_id", "channel_id", "internal_provider_id"),
            null,
            null,
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getLong(1) == channelId && cursor.getString(2) == INTERNAL_PROGRAM_ID) {
                    return cursor.getLong(0)
                }
            }
        }
        return null
    }
}
