package com.buddyhug.couchside.core.profile

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One person in the house: who the top bar greets, and whose favorites, watchlist and Continue watching show. */
@Serializable
data class ViewerProfile(
    val id: String,
    val name: String,
    /** Which of the avatar colors, counted from 0 (see [ViewerProfiles.COLORS]). */
    val color: Int = 0,
    /** The top-bar tabs this person hid, by [HomePages.TABS] name. */
    val hiddenTabs: List<String> = emptyList(),
    /** Pages this person added to the top bar, such as Colombia. */
    val pages: List<CustomPage> = emptyList(),
)

/**
 * A page of this person's own in the top bar. It shows the movies, shows and live folders whose category
 * names hold any of [words], in whichever source has them. [slot] says which of the bar's spare places
 * it takes (1 to [HomePages.MAX_PAGES]).
 */
@Serializable
data class CustomPage(
    val slot: Int,
    val title: String,
    val words: List<String>,
) {
    /** The tab name the app gives this page's place in the bar. */
    val tabName: String get() = HomePages.pageTab(slot)

    /** True when [category] (a category or folder name) belongs on this page. */
    fun matches(category: String): Boolean {
        val name = HomePages.normalize(category)
        val tokens = name.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        // The ready-made Colombia page saved before its word list grew gets the new words too.
        val all = if (HomePages.isColombiaList(words)) (words + HomePages.COLOMBIA_WORDS).distinct() else words
        return all.any { HomePages.hit(name, tokens, it) }
    }

    /** Rows of titles and channels picked by name, for the ready-made Colombia page. Other pages have none. */
    val topics: List<PageTopic> get() = if (HomePages.isColombiaList(words)) HomePages.COLOMBIA_TOPICS else emptyList()
}

/**
 * A row on a page: the titles (movies and shows) whose name holds any of [titleWords], and the live
 * channels whose name holds any of [channelWords].
 */
data class PageTopic(val title: String, val titleWords: List<String>, val channelWords: List<String> = emptyList()) {
    fun matchesTitle(name: String): Boolean = anyHit(name, titleWords)

    fun matchesChannel(name: String): Boolean = anyHit(name, channelWords)

    private fun anyHit(text: String, words: List<String>): Boolean {
        val name = HomePages.normalize(text)
        val tokens = name.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        return words.any { HomePages.hit(name, tokens, it) }
    }
}

/** What the top bar can hold, and the words that find a page's categories. */
object HomePages {
    const val MAX_PAGES = 3

    /** The tabs a person can hide. Settings stays, so there is always a way back. */
    val TABS = listOf("HOME", "LIVE_TV", "GUIDE", "MOVIES", "SHOWS", "SPORTS", "FANTASY")

    fun pageTab(slot: Int) = "CUSTOM_$slot"

    /** Words that mark Colombian and wider Latin content in provider category names. */
    val COLOMBIA_WORDS = listOf(
        "colombia", "colombiano", "colombiana", "latino", "latina", "latin", "latam", "hispan", "spanish",
        "espanol", "telenovela", "novela", "vallenato", "salsa", "reggaeton", "caracol", "rcn",
        "mexic", "telemundo", "univision", "cine", "peliculas", "tv colombia", "spain", "lat",
    )

    /** True when [raw] is in the normalized [name]. A short word ("cine", "rcn") must be a whole word, so "cine" doesn't find "cinema". */
    fun hit(name: String, tokens: List<String>, raw: String): Boolean {
        val word = normalize(raw).trim()
        return word.isNotEmpty() && if (word.length <= 4) word in tokens else name.contains(word)
    }

    /** The Colombia page's rows: what the household watches, found by name across every category. */
    val COLOMBIA_TOPICS = listOf(
        PageTopic(
            "Cooking shows",
            listOf("masterchef", "top chef", "hell's kitchen", "hells kitchen", "cocina", "cocineros", "chef", "bake off", "pasteleros", "kitchen"),
        ),
        PageTopic(
            "Singing and talent shows",
            listOf("la voz", "the voice", "yo me llamo", "factor x", "got talent", "american idol", "star academy", "idol", "cantando", "tu cara me suena"),
        ),
        PageTopic(
            "Competition and celebrity shows",
            listOf("desafio", "exatlon", "survivor", "casa de los famosos", "protagonistas", "reality", "famosos", "retos", "gran hermano", "calle 7"),
        ),
        PageTopic(
            "Seleccion Colombia and football",
            listOf("seleccion colombia", "richard rios", "james rodriguez", "luis diaz", "copa america", "eliminatorias", "palmeiras"),
            listOf("win sports", "gol caracol", "caracol", "rcn", "tudn", "fox deportes", "espn deportes", "directv sports", "bein"),
        ),
    )

    /** True for a word list that starts as the ready-made Colombia one does. */
    fun isColombiaList(words: List<String>): Boolean = words.take(3) == COLOMBIA_WORDS.take(3)

    /** Lower case, no accents, so "Español" finds "espanol". */
    fun normalize(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    /** Words typed with commas, as a list. */
    fun parseWords(text: String): List<String> =
        text.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(30)
}

/**
 * The people who watch on this Shield, and which of them is watching now. There is always at least one.
 * The first one's data stays where the app kept it before profiles ([ViewerProfiles.scoped]), so
 * nothing moves when profiles turn up.
 */
@Serializable
data class ViewerProfiles(
    val profiles: List<ViewerProfile>,
    val activeId: String,
) {
    val active: ViewerProfile get() = profiles.firstOrNull { it.id == activeId } ?: profiles.first()

    val canAdd: Boolean get() = profiles.size < MAX

    fun find(id: String): ViewerProfile? = profiles.firstOrNull { it.id == id }

    /** A new profile, not switched to. A blank name becomes "Viewer N". */
    fun adding(name: String): ViewerProfiles {
        if (!canAdd) return this
        var n = 2
        while (profiles.any { it.id == "p$n" }) n += 1
        val color = (0 until COLORS).firstOrNull { c -> profiles.none { it.color == c } } ?: (profiles.size % COLORS)
        val label = clean(name).ifEmpty { "Viewer ${profiles.size + 1}" }
        return copy(profiles = profiles + ViewerProfile("p$n", label, color))
    }

    /** Renames a profile. A blank name leaves it as it was. */
    fun renaming(id: String, name: String): ViewerProfiles {
        val label = clean(name)
        if (label.isEmpty()) return this
        return copy(profiles = profiles.map { if (it.id == id) it.copy(name = label) else it })
    }

    fun switchedTo(id: String): ViewerProfiles = if (find(id) == null) this else copy(activeId = id)

    /** Without [id]. The last profile can't be removed. When the active one goes, the first left is active. */
    fun removing(id: String): ViewerProfiles {
        if (profiles.size <= 1 || find(id) == null) return this
        val left = profiles.filterNot { it.id == id }
        return ViewerProfiles(left, if (activeId == id) left.first().id else activeId)
    }

    /** Shows or hides a top-bar tab (or a page's place) for [id]. Settings can't be hidden. */
    fun settingHidden(id: String, tab: String, hidden: Boolean): ViewerProfiles {
        if (tab == "SETTINGS" || find(id) == null) return this
        return changing(id) {
            val rest = it.hiddenTabs.filterNot { name -> name == tab }
            it.copy(hiddenTabs = if (hidden) rest + tab else rest)
        }
    }

    /** Adds a page for [id] in the first free place, or returns this when all places are used or [words] is empty. */
    fun addingPage(id: String, title: String, words: List<String>): ViewerProfiles {
        val me = find(id) ?: return this
        val slot = (1..HomePages.MAX_PAGES).firstOrNull { s -> me.pages.none { it.slot == s } } ?: return this
        val kept = words.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (kept.isEmpty()) return this
        val label = clean(title).ifEmpty { "My page" }
        return changing(id) { it.copy(pages = it.pages + CustomPage(slot, label, kept)) }
    }

    /** [id]'s Colombia page, ready made. */
    fun addingColombia(id: String): ViewerProfiles = addingPage(id, "Colombia", HomePages.COLOMBIA_WORDS)

    /** Replaces the words that find a page's categories. Empty words change nothing. */
    fun settingWords(id: String, slot: Int, words: List<String>): ViewerProfiles {
        val kept = words.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (kept.isEmpty()) return this
        return changing(id) { me -> me.copy(pages = me.pages.map { if (it.slot == slot) it.copy(words = kept) else it }) }
    }

    fun renamingPage(id: String, slot: Int, title: String): ViewerProfiles {
        val label = clean(title)
        if (label.isEmpty()) return this
        return changing(id) { me -> me.copy(pages = me.pages.map { if (it.slot == slot) it.copy(title = label) else it }) }
    }

    fun removingPage(id: String, slot: Int): ViewerProfiles = changing(id) {
        it.copy(pages = it.pages.filterNot { p -> p.slot == slot }, hiddenTabs = it.hiddenTabs - HomePages.pageTab(slot))
    }

    private fun changing(id: String, change: (ViewerProfile) -> ViewerProfile): ViewerProfiles =
        copy(profiles = profiles.map { if (it.id == id) change(it) else it })

    fun toJson(): String = Json.encodeToString(this)

    companion object {
        /** The profile made from what the app already kept, so nothing is lost. */
        const val FIRST_ID = "main"
        const val MAX = 6
        const val COLORS = 6

        /** The only profile, for an app that had none: named after the name typed in Settings, if one was. */
        fun starting(name: String): ViewerProfiles =
            ViewerProfiles(listOf(ViewerProfile(FIRST_ID, clean(name).ifEmpty { "Me" }, 0)), FIRST_ID)

        /** What [toJson] wrote, or null when it can't be read or holds no profile. */
        fun fromJson(text: String?): ViewerProfiles? {
            if (text.isNullOrBlank()) return null
            return try {
                Json { ignoreUnknownKeys = true }.decodeFromString<ViewerProfiles>(text).takeIf { it.profiles.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        /**
         * The name of a store's preferences file or folder for one profile. The first profile keeps [base]
         * itself, where the data already was.
         */
        fun scoped(base: String, profileId: String): String =
            if (profileId == FIRST_ID) base else "${base}_" + profileId.replace(Regex("[^A-Za-z0-9]"), "")

        private fun clean(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(20)
    }
}
