package com.buddyhug.couchside.core.channels

import java.util.Locale

/**
 * Which of a source's folders and channels Live TV leaves out, whatever the
 * person's own edits say: adult folders and channels, and folders marked for
 * a country outside [keepCountries]. Ported from SundayRoom's playlist rules.
 *
 * It works on names, since providers mark these only in names: "XXX Adults",
 * "FR | Cinéma", "[DE] Sport". A folder with no country mark always stays.
 */
data class ChannelFilter(
    /** Leaves out adult folders, and adult channels in any folder. */
    val hideAdult: Boolean = true,
    /**
     * The country and language marks whose folders stay, upper case, such as
     * US and UK. Null keeps every country.
     */
    val keepCountries: Set<String>? = null,
) {
    /** Whether it leaves nothing out. */
    val isOff: Boolean
        get() = !hideAdult && keepCountries == null

    /** Whether Live TV leaves out a folder with this name. */
    fun hidesFolder(name: String): Boolean {
        if (hideAdult && isAdult(name)) return true
        val keep = keepCountries ?: return false
        val mark = countryMark(name) ?: return false
        return mark !in keep
    }

    /** Whether Live TV leaves out a channel with this name, wherever it is. */
    fun hidesChannel(name: String): Boolean = hideAdult && isAdult(name)

    /**
     * The list without the folders this leaves out, the channels the source
     * puts in them, and adult channels anywhere. The same list when it
     * leaves nothing out.
     */
    fun apply(list: ChannelList): ChannelList {
        if (isOff) return list
        val hiddenFolders = list.folders.filter { hidesFolder(it.name) }.mapTo(HashSet()) { it.id }
        val channels = list.channels.filter { it.folderId !in hiddenFolders && !hidesChannel(it.name) }
        if (hiddenFolders.isEmpty() && channels.size == list.channels.size) return list
        return ChannelList(list.folders.filter { it.id !in hiddenFolders }, channels)
    }

    /** The folders this keeps, in order. */
    fun folders(folders: List<SourceFolder>): List<SourceFolder> =
        if (isOff) folders else folders.filter { !hidesFolder(it.name) }

    companion object {
        /** Leaves nothing out. */
        val OFF = ChannelFilter(hideAdult = false, keepCountries = null)

        /** English-language countries, for "English folders only". */
        val ENGLISH: Set<String> = setOf("US", "USA", "UK", "GB", "GBR", "CA", "CAN", "AU", "AUS", "NZ", "IE", "EN", "ENG")

        private val ADULT = Regex(
            """(?i)(?<![a-z])(xxx|porn\w*|adults?|for adults|18\s*\+|\+\s*18|erotic\w*|hustler|brazzers|playboy|redlight|private spice)(?![a-z])""",
        )
        private val NOT_ADULT = Regex("""(?i)adult\s*swim""")

        /** Two or three letters at the start, in brackets or before a separator: "US |", "[FR]", "|AR|", "UK: ". */
        private val MARK = Regex("""^\s*[\[(|]?\s*([A-Za-z]{2,3})\s*(?:[\])|:\-–—•★⚡▎┃]|\s\|)""")

        /** Codes that read as a country mark but aren't, such as TV, or BT for BT Sport. */
        private val NOT_COUNTRIES = setOf("TV", "PM", "AM", "HD", "SD", "BT")

        /** Country and language codes a provider may mark a folder with. */
        private val COUNTRIES: Set<String> = buildSet {
            addAll(Locale.getISOCountries())
            for (country in Locale.getISOCountries()) {
                runCatching { Locale("", country).isO3Country }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { add(it.uppercase()) }
            }
            addAll(
                listOf(
                    "UK", "EN", "ENG", "AR", "ARA", "ARB", "LAT", "EX", "EXYU", "GER", "NED", "POR", "SPA", "SWE",
                    "DAN", "NOR", "FIN", "GRE", "SUI", "ALB", "AFR", "KUR", "FAR", "HIN", "URD",
                ),
            )
            removeAll(NOT_COUNTRIES)
        }

        /** Whether a name marks adult content. "Adult Swim" isn't. */
        fun isAdult(name: String): Boolean = canBeAdult(name) && ADULT.containsMatchIn(NOT_ADULT.replace(name, " "))

        /**
         * Whether a word of [ADULT] is anywhere in the name. The patterns are slow over a source's
         * thousands of names, and this spares them nearly all of those.
         */
        private fun canBeAdult(name: String): Boolean {
            for (i in name.indices) {
                val words = ADULT_WORDS.getOrNull(name[i].code) ?: continue
                if (words.any { name.regionMatches(i, it, 0, it.length, ignoreCase = true) }) return true
            }
            return false
        }

        /** What the words of [ADULT] start with, by the code of their first letter. */
        private val ADULT_WORDS = arrayOfNulls<List<String>>(128).also { byLetter ->
            val words = listOf("xxx", "porn", "adult", "18", "erotic", "hustler", "brazzers", "playboy", "redlight", "private spice")
            for ((letter, starts) in words.groupBy { it[0] }) {
                byLetter[letter.code] = starts
                byLetter[letter.uppercaseChar().code] = starts
            }
        }

        /** The country or language a folder's name starts with, upper case, or null when it has none. */
        fun countryMark(name: String): String? {
            val code = MARK.find(name)?.groupValues?.get(1)?.uppercase() ?: return null
            return code.takeIf { it in COUNTRIES }
        }
    }
}
