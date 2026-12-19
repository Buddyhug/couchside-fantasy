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

    fun publish(context: Context, matchup: Matchup) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            val resolver = context.contentResolver
            val channelId = findOrCreateChannel(context) ?: return
            val launchUri = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .toUri(Intent.URI_INTENT_SCHEME)

            val values = ContentValues().apply {
                put("channel_id", channelId)
                put("type", 0) // TYPE_MOVIE / generic live card
                put("title", HomeChannelText.title(matchup))
                put("short_description", HomeChannelText.subtitle(matchup))
                put("intent_uri", launchUri)
                put("internal_provider_id", INTERNAL_PROGRAM_ID)
                put("browsable", 1)
                put("weight", 100)
            }

            val existing = findProgramId(context, channelId)
            if (existing != null) {
                resolver.update(ContentUris.withAppendedId(PREVIEW_PROGRAMS_URI, existing), values, null, null)
            } else {
                resolver.insert(PREVIEW_PROGRAMS_URI, values)
            }
        } catch (_: Exception) {
            // Device launcher doesn't support preview channels or denied permission.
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
