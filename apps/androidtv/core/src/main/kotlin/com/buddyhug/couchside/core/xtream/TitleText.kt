package com.buddyhug.couchside.core.xtream

/**
 * Tidies the names sources give movies and shows. Every list goes through it, a whole library of tens
 * of thousands of names at a time, so a name is read by hand, letter by letter, and one that stays as
 * it is costs nothing: it comes back as the same text. Patterns ([Regex]) did the same work and made
 * about 2 KB of garbage for every name.
 *
 * A space here is any white space ([Char.isWhitespace]), such as the ones that don't break a line,
 * which some sources write.
 */
object TitleText {
    /** A title as a screen shows it: without the country in front (`EN - `) or the year at the end. */
    fun shown(name: String): String {
        var from = afterCountry(name)
        var to = name.length
        while (to > from && space(name[to - 1])) to--
        if (to - from >= 6 && name[to - 1] == ')' && name[to - 6] == '(' && isYear(name, to - 5)) {
            to -= 6
            while (to > from && space(name[to - 1])) to--
        }
        while (from < to && space(name[from])) from++
        // Nothing would be left, so the name stays as it is.
        return if (from < to) name.substring(from, to) else name.trim()
    }

    /** A title to look up somewhere else, such as TVmaze: without prefixes, years, brackets and quality tags. */
    fun plain(name: String): String = joined(withoutQuality(withoutBrackets(withoutYears(name.substring(afterMark(name))))))

    /** Where [name] goes on after two or three capitals and a dash, bar or colon (`EN - `, ` US | `), or 0. */
    private fun afterCountry(name: String): Int {
        var at = 0
        while (at < name.length && space(name[at])) at++
        var letters = 0
        while (letters < 4 && at + letters < name.length && name[at + letters] in 'A'..'Z') letters++
        return if (letters == 2 || letters == 3) afterSeparator(name, at + letters) else 0
    }

    /** Where [name] goes on after one of [MARKS] and a dash, colon or bar (`4K | `, `en: `), or 0. */
    private fun afterMark(name: String): Int {
        for (mark in MARKS) if (isAt(name, 0, mark)) return afterSeparator(name, mark.length)
        return 0
    }

    /** Past a dash, bar or colon at [at] and the spaces around it, or 0 when there's none. */
    private fun afterSeparator(name: String, at: Int): Int {
        var i = at
        while (i < name.length && space(name[i])) i++
        if (i == name.length || (name[i] != '-' && name[i] != '|' && name[i] != ':')) return 0
        i++
        while (i < name.length && space(name[i])) i++
        return i
    }

    /** [title] without every `(1999)`: four digits in round brackets. */
    private fun withoutYears(title: String): String {
        var out: StringBuilder? = null
        var kept = 0
        var at = title.indexOf('(')
        while (at >= 0 && at + 5 < title.length) {
            if (title[at + 5] == ')' && digit(title[at + 1]) && digit(title[at + 2]) && digit(title[at + 3]) && digit(title[at + 4])) {
                out = (out ?: StringBuilder(title.length)).append(title, kept, at)
                kept = at + 6
                at = title.indexOf('(', kept)
            } else {
                at = title.indexOf('(', at + 1)
            }
        }
        return out?.append(title, kept, title.length)?.toString() ?: title
    }

    /** [title] without what's in square brackets, brackets and all. */
    private fun withoutBrackets(title: String): String {
        var out: StringBuilder? = null
        var kept = 0
        var at = title.indexOf('[')
        while (at >= 0) {
            val close = title.indexOf(']', at + 1)
            if (close < 0) break
            out = (out ?: StringBuilder(title.length)).append(title, kept, at)
            kept = close + 1
            at = title.indexOf('[', kept)
        }
        return out?.append(title, kept, title.length)?.toString() ?: title
    }

    /** [title] without the [QUALITY] tags that stand as words of their own: "4K", but not the "new" in "Newhaven". */
    private fun withoutQuality(title: String): String {
        var out: StringBuilder? = null
        var kept = 0
        var at = 0
        while (at < title.length) {
            // A tag starts where a word does, and ends where one does.
            val tag = if (at == 0 || !inWord(title[at - 1])) QUALITY.firstOrNull { isAt(title, at, it) } else null
            if (tag != null && (at + tag.length == title.length || !inWord(title[at + tag.length]))) {
                out = (out ?: StringBuilder(title.length)).append(title, kept, at)
                kept = at + tag.length
                at = kept
            } else {
                at++
            }
        }
        return out?.append(title, kept, title.length)?.toString() ?: title
    }

    /** [title] with one plain space wherever it has spaces, and none at its ends. */
    private fun joined(title: String): String {
        if (!hasSpacesToJoin(title)) return title.trim()
        val out = StringBuilder(title.length)
        var gap = false
        for (c in title) {
            if (space(c)) {
                gap = true
            } else {
                if (gap && out.isNotEmpty()) out.append(' ')
                gap = false
                out.append(c)
            }
        }
        return out.toString()
    }

    /** True when [text] has two spaces in a row, or a tab or other space that isn't a plain one. */
    private fun hasSpacesToJoin(text: String): Boolean {
        var before = false
        for (c in text) {
            val space = space(c)
            if (space && (before || c != ' ')) return true
            before = space
        }
        return false
    }

    /** Whether [text] has [word], which is in capitals, at [at], in capitals or not. */
    private fun isAt(text: String, at: Int, word: String): Boolean {
        if (at + word.length > text.length) return false
        for (i in word.indices) {
            val c = text[at + i]
            val w = word[i]
            if (c != w && (w !in 'A'..'Z' || c != w + 32)) return false
        }
        return true
    }

    /** 19 or 20 and two more digits at [at]. */
    private fun isYear(text: String, at: Int): Boolean =
        ((text[at] == '1' && text[at + 1] == '9') || (text[at] == '2' && text[at + 1] == '0')) && digit(text[at + 2]) && digit(text[at + 3])

    private fun digit(c: Char) = c in '0'..'9'

    // Nearly every letter of a name is past the plain space in the table and before the ones with accents: only the rest is looked up.
    private fun space(c: Char) = c == ' ' || ((c < '!' || c > '~') && c.isWhitespace())

    private fun inWord(c: Char) = c == '_' || Character.isLetterOrDigit(c)

    /** What a source puts in front of a name to say what it's a copy of. */
    private val MARKS = arrayOf("EN", "US", "UK", "4K", "UHD", "FHD", "HD", "SD", "MULTI")

    private val QUALITY = arrayOf("2160P", "1080P", "720P", "4K", "UHD", "HDR", "HEVC", "NEW")
}
