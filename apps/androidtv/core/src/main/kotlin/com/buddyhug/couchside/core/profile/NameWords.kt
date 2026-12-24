package com.buddyhug.couchside.core.profile

import java.text.Normalizer

/**
 * Words to find in names: the ones of categories and folders, and of every movie, show and channel a
 * source has, which can be 60,000. So the words are made ready once, and a name once for all the
 * lists it's looked for in: [areIn] takes one as [plain] leaves it.
 *
 * A word of up to four letters ("cine", "rcn") has to be a whole word of the name, so "cine" doesn't
 * find "cinema".
 */
class NameWords(words: List<String>) {
    private val anywhere: Array<String>
    private val whole: Array<String>

    init {
        val all = words.map { plain(it).trim() }.filter { it.isNotEmpty() }.distinct()
        anywhere = all.filter { it.length > SHORT }.toTypedArray()
        whole = all.filter { it.length <= SHORT && it.all(::isWordLetter) }.toTypedArray()
    }

    val isEmpty: Boolean get() = anywhere.isEmpty() && whole.isEmpty()

    /** Whether any of the words is in [plainName]. */
    fun areIn(plainName: String): Boolean {
        for (word in anywhere) if (word in plainName) return true
        for (word in whole) if (isWholeWord(word, plainName)) return true
        return false
    }

    private fun isWholeWord(word: String, name: String): Boolean {
        var at = name.indexOf(word)
        while (at >= 0) {
            val end = at + word.length
            if ((at == 0 || !isWordLetter(name[at - 1])) && (end == name.length || !isWordLetter(name[end]))) return true
            at = name.indexOf(word, at + 1)
        }
        return false
    }

    companion object {
        private const val SHORT = 4
        private val ACCENTS = Regex("\\p{M}+")

        private fun isWordLetter(letter: Char) = letter in 'a'..'z' || letter in '0'..'9'

        /** Lower case, no accents, so "Español" finds "espanol". */
        fun plain(text: String): String {
            val lower = text.lowercase()
            // Most names are plain ASCII, and have no accents to take off.
            return if (lower.all { it < '\u0080' }) lower else Normalizer.normalize(lower, Normalizer.Form.NFD).replace(ACCENTS, "")
        }

        /**
         * For each of [lists], the first [most] of [items] with any of its words in their [name]. It
         * goes through the items once, and stops when every list is full.
         */
        fun <T> pick(items: List<T>, lists: List<NameWords>, most: Int, name: (T) -> String): List<List<T>> {
            val found = lists.map { ArrayList<T>() }
            var open = lists.indices.filter { !lists[it].isEmpty }.toIntArray()
            for (item in items) {
                if (open.isEmpty()) break
                val plain = plain(name(item))
                var filled = false
                for (i in open) {
                    if (!lists[i].areIn(plain)) continue
                    found[i] += item
                    if (found[i].size >= most) filled = true
                }
                if (filled) open = open.filter { found[it].size < most }.toIntArray()
            }
            return found
        }
    }
}
