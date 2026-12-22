package com.buddyhug.couchside.ui

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import com.buddyhug.couchside.core.PictureSize

/** A [PictureSize] as Media3's PlayerView takes it. */
@get:OptIn(UnstableApi::class)
internal val PictureSize.resizeMode: Int
    get() = when (this) {
        PictureSize.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PictureSize.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        PictureSize.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }
