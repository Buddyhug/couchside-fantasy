package com.buddyhug.couchside.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.buddyhug.couchside.R

/**
 * A view for [player]'s picture, with no controls of its own: the remote's keys go to the screen
 * around it. Give the AndroidView it's in `onRelease = { it.player = null }`, or the player holds
 * on to it for good. A player shows in the last view it was given to, so when one screen follows
 * another the picture moves over by itself.
 */
@SuppressLint("InflateParams") // The AndroidView it goes in gives it its size.
@OptIn(UnstableApi::class)
internal fun videoView(
    context: Context,
    player: Player,
    captions: Boolean = true,
    /** Over another video, as a small window on a big one is. That's settled when the view is made. */
    onTop: Boolean = false,
): PlayerView = (LayoutInflater.from(context).inflate(R.layout.video_view, null) as PlayerView).apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    isFocusable = false
    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
    if (!captions) subtitleView?.visibility = View.GONE
    if (onTop) (videoSurfaceView as? SurfaceView)?.setZOrderMediaOverlay(true)
    this.player = player
}
