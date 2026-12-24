package com.buddyhug.couchside.core

/**
 * Pictures in the size they're shown at.
 *
 * Most providers' posters are on TMDB and come at 600 by 900, or as large as they were uploaded,
 * and ESPN's team logos are 500 across. A row shows a poster 220 wide and a logo 65. Both hosts have
 * the same picture in smaller sizes, which come in sooner and take less work to unpack.
 */
object Artwork {
    /** [url] in the smallest size that fills [width] by [height] pixels. Null when it's best as it is. */
    fun fitting(url: String, width: Int, height: Int): String? = fromTmdb(url, width, height) ?: teamLogo(url, width, height)

    /** Whether [host] is one of the two, which send many pictures at once down one connection. */
    fun isPictureHost(host: String): Boolean = host == TMDB_HOST || host == ESPN_HOST

    /** An address there is `https://image.tmdb.org/t/p/<size>/<file>`, and every file has every size. */
    private fun fromTmdb(url: String, width: Int, height: Int): String? {
        val start = url.indexOf(TMDB)
        if (start < 0 || url.substring(0, start) !in SCHEMES) return null
        val file = url.indexOf('/', start + TMDB.length)
        if (file < 0 || url.indexOf('/', file + 1) >= 0) return null
        val own = sizeOf(url.substring(start + TMDB.length, file)) ?: return null

        // It's cut to fill its place, so it has to be as wide as that, and as tall. A picture that
        // doesn't say what shape it is has the shape of its place.
        val tall = own.tall ?: (height >= width)
        val need = maxOf(width, if (tall) height * 2 / 3 else height * 16 / 9)
        val sizes = if (tall) POSTERS else WIDE
        val best = sizes.firstOrNull { it >= need } ?: sizes.last()
        // Its own size stays when that's enough and no larger, or when nothing better is on offer.
        if (own.width in need..best || best < need && own.width >= best) return null
        return url.substring(0, start + TMDB.length) + "w$best" + url.substring(file)
    }

    /** What a size's name says: how wide the picture is, and whether it's a poster. */
    private class Size(val width: Int, val tall: Boolean?)

    /** Reads names such as `w500`, `w600_and_h900_bestv2` and `original`. Posters and wide pictures come in sizes of their own, but for w780. */
    private fun sizeOf(name: String): Size? {
        if (name == "original") return Size(Int.MAX_VALUE, null)
        if (!name.startsWith("w")) return null
        val width = name.substring(1).number() ?: return null
        val height = name.substringAfter("_and_h", "").number()
        return Size(width, if (height != null) height > width else if (width == 780) null else width !in WIDE)
    }

    private fun String.number(): Int? = takeWhile { it in '0'..'9' }.toIntOrNull()

    /** ESPN's own pages ask for their logos this way. */
    private fun teamLogo(url: String, width: Int, height: Int): String? {
        if (!url.startsWith(LOGOS) || '?' in url) return null
        val size = LOGO_SIZES.firstOrNull { it >= maxOf(width, height) } ?: return null
        return "https://$ESPN_HOST/combiner/i?img=${url.substring(ESPN.length)}&cquality=80&h=$size&scale=crop&w=$size"
    }

    private const val TMDB_HOST = "image.tmdb.org"
    private const val TMDB = "$TMDB_HOST/t/p/"
    private const val ESPN_HOST = "a.espncdn.com"
    private const val ESPN = "https://$ESPN_HOST"
    private const val LOGOS = "$ESPN/i/teamlogos/"

    private val SCHEMES = setOf("https://", "http://")
    private val POSTERS = listOf(185, 342, 500, 780)
    private val WIDE = listOf(300, 780, 1280)
    private val LOGO_SIZES = listOf(80, 160, 320)
}
