package com.buddyhug.couchside.core.xtream

/**
 * Tidies the names sources give movies and shows. A category can have thousands of them, so the
 * patterns are made once, and one that starts over at every letter only runs when it can find
 * something.
 */
object TitleText {
    private val COUNTRY = Regex("""^\s*[A-Z]{2,3}\s*[-|:]\s*""")
    private val YEAR_AT_END = Regex("""\s*\((?:19|20)\d{2}\)\s*$""")

    private val MARK = Regex("""^(?:EN|US|UK|4K|UHD|FHD|HD|SD|MULTI)\s*[-:|]\s*""", RegexOption.IGNORE_CASE)
    private val YEAR = Regex("""\(\d{4}\)""")
    private val BRACKETS = Regex("""\[[^\]]*]""")
    private val QUALITY = Regex("""\b(2160p|1080p|720p|4K|UHD|HDR|HEVC|NEW)\b""", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("""\s+""")

    /** A title as a screen shows it: without the country in front (`EN - `) or the year at the end. */
    fun shown(name: String): String {
        var title = COUNTRY.replace(name, "")
        if (title.trimEnd().endsWith(')')) title = YEAR_AT_END.replace(title, "")
        return title.trim().ifBlank { name.trim() }
    }

    /** A title to look up somewhere else, such as TVmaze: without prefixes, years, brackets and quality tags. */
    fun plain(name: String): String {
        var title = MARK.replace(name, "")
        if ('(' in title) title = YEAR.replace(title, "")
        if ('[' in title) title = BRACKETS.replace(title, "")
        title = QUALITY.replace(title, "")
        return (if (hasSpacesToJoin(title)) SPACES.replace(title, " ") else title).trim()
    }

    /** True when [text] has anything [SPACES] would change: two spaces in a row, or a tab or other space that isn't a plain one. */
    private fun hasSpacesToJoin(text: String): Boolean {
        var before = false
        for (c in text) {
            val space = c.isWhitespace()
            if (space && (before || c != ' ')) return true
            before = space
        }
        return false
    }
}
