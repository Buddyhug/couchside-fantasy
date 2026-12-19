package com.buddyhug.couchside.core.channels

import java.text.Normalizer

/** How well a name matches a search, best first. */
enum class SearchMatch {
    /** The channel's number is what was typed, such as 206 or 2.1. */
    NUMBER,

    /** The whole name, such as ESPN for "espn". */
    NAME,

    /** The start of the name, such as ESPN 2 for "espn". */
    START,

    /** The start of a word in the name, such as US: ESPN HD for "espn". */
    WORD,

    /** Each word typed starts a word in the name, in any order, such as Fox News for "news fox". */
    WORDS,

    /** Anywhere in the name, spaces and punctuation left out, such as ESPN 2 for "espn2" or A&E for "ae". */
    PART,
}

/**
 * What someone typed to find a channel or a folder. Case, accents, spaces
 * and punctuation don't count, so "tele quebec" finds Télé-Québec, and the
 * start of any word in a name is a match.
 */
class SearchQuery(text: String) {
    private val key = searchKey(text)
    private val words = if (key.isEmpty()) emptyList() else key.split(' ')
    private val compact = key.replace(" ", "")

    /** What was typed, when it can be a channel number. */
    private val number = text.trim().takeIf { NUMBER_PATTERN.matches(it) }

    /** True when nothing that can match was typed, such as only spaces or punctuation. */
    val isEmpty: Boolean
        get() = compact.isEmpty()

    /** How well [name] matches, or null when it doesn't. */
    fun match(name: String): SearchMatch? {
        if (isEmpty) return null
        val name = searchKey(name)
        return when {
            name == key -> SearchMatch.NAME
            name.startsWith(key) -> SearchMatch.START
            name.contains(" $key") -> SearchMatch.WORD
            words.size > 1 && words.all { name.startsWith(it) || name.contains(" $it") } -> SearchMatch.WORDS
            name.replace(" ", "").contains(compact) -> SearchMatch.PART
            else -> null
        }
    }

    /** How well a channel matches: by its [number] when that's what was typed, or else by its [name]. */
    fun match(name: String, number: String?): SearchMatch? =
        if (this.number != null && number?.trim() == this.number) SearchMatch.NUMBER else match(name)

    private companion object {
        val NUMBER_PATTERN = Regex("[0-9]+(\\.[0-9]+)?")
    }
}

/**
 * Text cut down for searching: its letters and digits in lowercase, without
 * accents, with one space between words. "US| ESPN-2 (HD)" gives
 * "us espn 2 hd", and "ＥＳＰＮᴴᴰ" gives "espnhd".
 */
fun searchKey(text: String): String {
    // Most names are plain ASCII, and need no decomposing.
    val plain = if (text.all { it < '\u0080' }) text else Normalizer.normalize(text, Normalizer.Form.NFKD)
    val key = StringBuilder(plain.length)
    var gap = false
    var index = 0
    while (index < plain.length) {
        val point = plain.codePointAt(index)
        index += Character.charCount(point)
        when {
            // Accents, once decomposed: dropped, so é is e.
            Character.getType(point) in MARKS -> {}
            Character.isLetterOrDigit(point) -> {
                if (gap && key.isNotEmpty()) key.append(' ')
                gap = false
                key.appendCodePoint(Character.toLowerCase(point))
            }
            else -> gap = true
        }
    }
    return key.toString()
}

private val MARKS = setOf(
    Character.NON_SPACING_MARK.toInt(),
    Character.COMBINING_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(),
)

/** A channel a search found. */
data class ChannelSearchResult(
    val channel: EditedChannel,
    /** The folder it's in. It can be hidden when the channel is a favorite. */
    val folder: EditedFolder?,
    val match: SearchMatch,
)

/** A folder a search found. */
data class FolderSearchResult(val folder: EditedFolder, val match: SearchMatch)

/**
 * The channels Live TV shows that match [query], best matches first: the
 * channels in folders that aren't hidden, and the favorites, wherever they
 * are, but no hidden channel. A channel is found by the name shown, the
 * name its source gives it, or its number. Among equal matches, favorites
 * come first, in their order, then the rest in Live TV's order.
 */
fun EditedChannelList.search(query: SearchQuery): List<ChannelSearchResult> {
    if (query.isEmpty) return emptyList()
    val ordered = folders
    val folderRanks = HashMap<String, Int>(ordered.size)
    ordered.forEachIndexed { index, folder -> folderRanks[folder.id] = index }
    val shown = ordered.filter { !it.isHidden }.mapTo(HashSet()) { it.id }
    val favoriteRanks = HashMap<String, Int>()
    edits.favorites.forEachIndexed { index, id -> favoriteRanks.putIfAbsent(id, index) }

    val found = ArrayList<ChannelSearchResult>()
    for (source in list.channels) {
        // Matched before anything else is worked out: most channels don't match.
        val renamed = edits.channelNames[source.id]
        val byShown = query.match(renamed ?: source.name, edits.channelNumbers[source.id] ?: source.number)
        val match = best(byShown, renamed?.let { query.match(source.name) }) ?: continue
        val channel = channel(source.id) ?: continue
        if (channel.isHidden || !(channel.isFavorite || channel.folderId in shown)) continue
        found += ChannelSearchResult(channel, folder(channel.folderId), match)
    }

    // Each folder's order, worked out only for the folders with a match.
    val places = HashMap<String, Map<String, Int>>()
    fun place(channel: EditedChannel): Int = places.getOrPut(channel.folderId) {
        channels(channel.folderId).withIndex().associate { it.value.id to it.index }
    }[channel.id] ?: Int.MAX_VALUE

    return found.sortedWith(
        compareBy<ChannelSearchResult>(
            { it.match },
            { favoriteRanks[it.channel.id] ?: Int.MAX_VALUE },
            { folderRanks[it.channel.folderId] ?: Int.MAX_VALUE },
            { place(it.channel) },
        ),
    )
}

/**
 * The folders Live TV shows that match [query], best matches first, then
 * in Live TV's order. A folder is found by the name shown or the name its
 * source gives it.
 */
fun EditedChannelList.searchFolders(query: SearchQuery): List<FolderSearchResult> {
    if (query.isEmpty) return emptyList()
    return shownFolders
        .mapNotNull { folder ->
            val renamed = folder.name != folder.sourceName
            best(query.match(folder.name), if (renamed) query.match(folder.sourceName) else null)
                ?.let { FolderSearchResult(folder, it) }
        }
        .sortedBy { it.match }
}

private fun best(a: SearchMatch?, b: SearchMatch?): SearchMatch? = when {
    a == null -> b
    b == null -> a
    else -> minOf(a, b)
}
