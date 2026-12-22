package com.buddyhug.couchside.core

/** How the video fills the screen, for a picture that isn't 16:9 or has bars drawn into it. */
enum class PictureSize(val key: String, val label: String) {
    /** The whole picture, with bars where its shape differs from the screen's. */
    FIT("fit", "Fit"),

    /** Fills the screen and keeps the shape, cutting off what hangs over. */
    ZOOM("zoom", "Zoom"),

    /** Fills the screen by stretching, with nothing cut off. */
    STRETCH("stretch", "Stretch"),
    ;

    fun next(): PictureSize = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromKey(key: String?): PictureSize = entries.firstOrNull { it.key == key } ?: FIT
    }
}
