package com.buddyhug.couchside.core.profile

import com.buddyhug.couchside.core.karaoke.KaraokeScore
import com.buddyhug.couchside.core.karaoke.KaraokeWords
import com.buddyhug.couchside.core.karaoke.VocalMix
import com.buddyhug.couchside.core.karaoke.VoiceMix
import com.buddyhug.couchside.core.karaoke.VoiceTune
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
    /** Movies and Shows show only categories with Spanish or Latin names ([HomePages.isSpanish]). */
    val spanishOnly: Boolean = false,
    /** Where Sing mode shows the words: [KaraokeWords] by name. */
    val karaokeWords: String = "BOTH",
    /** How loud the original singer is on a split karaoke song, in percent. */
    val karaokeVocals: Int = VocalMix.DEFAULT,
    /** How loud their mic is in the TV's speakers when singing without a score, in percent. */
    val karaokeMic: Int = 50,
    /** The same while being scored, where the mics may have a speaker of their own: off until asked for. */
    val karaokeSingMic: Int = 0,
    /** How much echo their voice gets in the TV's speakers, in percent. */
    val karaokeEcho: Int = 20,
    /** How far their voice is pulled into tune there: [VoiceTune] by name. */
    val karaokeTune: String = "OFF",
    /** This person's karaoke scoreboard, best first: their own songs, and those guests sang while they were watching. */
    val karaokeScores: List<KaraokeScore> = emptyList(),
    /** The source this person picked as the Spanish service. Null lets the app find it ([SpanishService]). */
    val spanishSourceId: String? = null,
    /** The sources this person turned off, by id. Off by choice only, so a source added later shows for everyone. */
    val hiddenSources: List<String> = emptyList(),
    /** Whether this person's searches look in [hiddenSources] too. */
    val searchesHidden: Boolean = false,
    /** Whether Search asks the bridge's AI for titles that fit a request in plain words. */
    val asksAi: Boolean = true,
    /** Folded provider sections in Live TV. These sources still play and appear in search and the guide. */
    val collapsedLiveSources: Set<String> = emptySet(),
) {
    /** Their voice in the TV's speakers, for a song with a score ([scored]) or without. */
    fun karaokeMix(scored: Boolean) = VoiceMix(if (scored) karaokeSingMic else karaokeMic, karaokeEcho, VoiceTune.of(karaokeTune))

    fun showsSource(id: String): Boolean = id !in hiddenSources
}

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
    /** The club of the player the Colombia page follows (Richard Ríos), for its second banner. */
    val club: String = HomePages.DEFAULT_CLUB,
    /** Whose games the banners at the top show, on a page that has them ([topics]). */
    val banners: List<BannerTeam> = BannerTeam.STARTING,
    /** [KIND_WORDS] (shelves found by words) or [KIND_KARAOKE] (the karaoke room). */
    val kind: String = KIND_WORDS,
) {
    /** The karaoke page: its room and queue, not category shelves. */
    val isKaraoke: Boolean get() = kind == KIND_KARAOKE

    /** The tab name the app gives this page's place in the bar. */
    val tabName: String get() = HomePages.pageTab(slot)

    // The ready-made Colombia page saved before its word list grew gets the new words too.
    private val finder by lazy { NameWords(if (HomePages.isColombiaList(words)) words + HomePages.COLOMBIA_WORDS else words) }

    /** True when [category] (a category or folder name) belongs on this page. */
    fun matches(category: String): Boolean = finder.areIn(NameWords.plain(category))

    /** Rows of titles and channels picked by name, for the ready-made Colombia page. Other pages have none. */
    val topics: List<PageTopic> get() = if (!isKaraoke && HomePages.isColombiaList(words)) HomePages.COLOMBIA_TOPICS else emptyList()

    companion object {
        const val KIND_WORDS = "words"
        const val KIND_KARAOKE = "karaoke"
    }
}

/**
 * A row on a page: the titles (movies and shows) whose name holds any of [titleWords], and the live
 * channels whose name holds any of [channelWords].
 */
data class PageTopic(
    val title: String,
    val titleWords: List<String>,
    val channelWords: List<String> = emptyList(),
    /** Names only Spanish-language shows have, so they're looked for in English libraries too. */
    val showNames: List<String> = emptyList(),
    /** Only shows, no movies. */
    val showsOnly: Boolean = false,
    /** TMDB's Spanish-language reality shows go in this row too. */
    val reality: Boolean = false,
) {
    val inShowNames = NameWords(showNames)
    val inTitles = NameWords(titleWords + showNames)
    val inChannels = NameWords(channelWords)

    fun matchesTitle(name: String): Boolean = inTitles.areIn(NameWords.plain(name))

    fun matchesChannel(name: String): Boolean = inChannels.areIn(NameWords.plain(name))
}

/** What the top bar can hold, and the words that find a page's categories. */
object HomePages {
    const val MAX_PAGES = 3

    /**
     * Richard Ríos's club when this was written (Al Ittihad, on loan from Benfica since September 2026): editable, since players move. A page that
     * was never given another club isn't saved with one, so it moves with this.
     */
    const val DEFAULT_CLUB = "Al Ittihad"

    /** The tabs a person can hide. Settings stays, so there is always a way back. */
    val TABS = listOf("HOME", "LIVE_TV", "GUIDE", "MOVIES", "SHOWS", "SPORTS", "FANTASY")

    /** Only provider-backed pages are available without the companion bridge. */
    fun playerTab(name: String, pages: List<CustomPage>): Boolean = when (name) {
        "HOME", "LIVE_TV", "GUIDE", "MOVIES", "SHOWS", "SETTINGS" -> true
        else -> pages.any { it.tabName == name && !it.isKaraoke }
    }

    fun pageTab(slot: Int) = "CUSTOM_$slot"

    /** Words that mark Colombian and wider Latin content in provider category names. */
    val COLOMBIA_WORDS = listOf(
        "colombia", "colombiano", "colombiana", "latino", "latina", "latin", "latam", "hispan", "spanish",
        "espanol", "telenovela", "novela", "vallenato", "salsa", "reggaeton", "caracol", "rcn",
        "mexic", "telemundo", "univision", "cine", "peliculas", "tv colombia", "spain", "lat", "es", "esp", "mx", "spa",
    )

    /** Cooking shows whose names only Spanish-language ones have. */
    private val COOKING_SHOWS = listOf(
        "masterchef celebrity mexico", "masterchef celebrity espana", "masterchef celebrity colombia", "masterchef colombia", "masterchef mexico",
        "masterchef latino", "masterchef espana", "masterchef argentina", "masterchef chile", "masterchef peru", "masterchef ecuador",
        "top chef vip", "top chef espana", "top chef mexico", "bake off espana", "bake off argentina", "bake off celebrity", "gran pastelero",
        "pesadilla en la cocina", "el discipulo del chef", "el gran chef", "cocineros", "reto al chef",
    )

    /** Singing and talent shows whose names only Spanish-language ones have. */
    private val SINGING_SHOWS = listOf(
        "la voz", "yo me llamo", "tu cara me suena", "a otro nivel", "la academia", "pequenos gigantes", "juego de voces", "quien es la mascara",
        "adivina quien canta", "factor x", "got talent espana", "got talent colombia", "colombia tiene talento", "operacion triunfo", "objetivo fama",
        "la descarga", "idol colombia", "mexico tiene talento", "cantando por un sueno",
    )

    /** Celebrity and competition shows from Colombia, Mexico, Spain and Spanish-language US television. */
    private val CELEBRITY_SHOWS = listOf(
        "casa de los famosos", "desafio the box", "desafio super humanos", "desafio superhumanos", "desafio siglo", "desafio colombia", "exatlon",
        "supervivientes", "survivor mexico", "gran hermano", "big brother vip", "la casa fuerte",
        "isla de las tentaciones", "la isla el reality", "la isla: el reality", "acapulco shore", "la venganza de los ex", "mira quien baila",
        "bailando con las estrellas", "bailando por un sueno", "asi se baila", 
        "protagonistas de nuestra tele", "protagonistas de novela", "batalla de modelos", "nuestra belleza latina", "guerreros 20", "esto es guerra",
        "reto 4 elementos", "reto cuatro elementos", "el conquistador del", "latinos dijeron", "mexicanos dijeron",
        "colombianos dijeron", "minuto para ganar", "me caigo de risa", "enamorandonos", "la granja vip", "rica famosa latina",
        "pasapalabra", "calle 7",
    )

    /** The Colombia page's rows: what the household watches, found by name across every category. */
    val COLOMBIA_TOPICS = listOf(
        PageTopic(
            "Cooking shows",
            listOf("masterchef", "top chef", "hell's kitchen", "hells kitchen", "cocina", "cocineros", "chef", "bake off", "pasteleros", "pastelero", "kitchen"),
            showNames = COOKING_SHOWS,
        ),
        PageTopic(
            "Singing and talent shows",
            listOf("la voz", "the voice", "yo me llamo", "factor x", "got talent", "american idol", "star academy", "idol", "cantando", "tu cara me suena"),
            showNames = SINGING_SHOWS,
            showsOnly = true,
        ),
        PageTopic(
            "Competition and celebrity shows",
            listOf("desafio", "exatlon", "survivor", "casa de los famosos", "protagonistas", "reality", "famosos", "retos", "gran hermano", "calle 7", "celebrity", "concurso", "vip"),
            channelWords = CELEBRITY_SHOWS,
            showNames = CELEBRITY_SHOWS,
            showsOnly = true,
            reality = true,
        ),
    )

    private val SPANISH_PAGE = CustomPage(1, "Spanish", COLOMBIA_WORDS)

    /** True when a movie or show category name looks Spanish or Latin, by [COLOMBIA_WORDS]. */
    fun isSpanish(category: String): Boolean = SPANISH_PAGE.matches(category)

    /** True for a word list that starts as the ready-made Colombia one does. */
    fun isColombiaList(words: List<String>): Boolean = words.take(3) == COLOMBIA_WORDS.take(3)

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

    /**
     * Shows or hides a source for [id]. [saved] is every source on the TV: the last one that shows can't
     * be hidden, since the profile would have nothing to watch.
     */
    fun settingSourceHidden(id: String, sourceId: String, hidden: Boolean, saved: List<String>): ViewerProfiles {
        val me = find(id) ?: return this
        if (hidden && saved.none { it != sourceId && me.showsSource(it) }) return this
        return changing(id) {
            val rest = it.hiddenSources - sourceId
            it.copy(hiddenSources = if (hidden) rest + sourceId else rest)
        }
    }

    /** Has [id]'s searches look in the sources it turned off too, or not. */
    fun settingSearchHidden(id: String, on: Boolean): ViewerProfiles = changing(id) { it.copy(searchesHidden = on) }

    /** Turns AI search on or off for [id]. */
    fun settingAsksAi(id: String, on: Boolean): ViewerProfiles = changing(id) { it.copy(asksAi = on) }

    fun togglingLiveSource(sourceId: String): ViewerProfiles = changing(activeId) {
        val folded = it.collapsedLiveSources
        it.copy(collapsedLiveSources = if (sourceId in folded) folded - sourceId else folded + sourceId)
    }

    /** Forgets a source that was removed from the TV, in every profile. */
    fun withoutSource(sourceId: String): ViewerProfiles = copy(profiles = profiles.map {
        it.copy(hiddenSources = it.hiddenSources - sourceId, collapsedLiveSources = it.collapsedLiveSources - sourceId)
    })

    /** Turns "Spanish only" for Movies and Shows on or off for [id]. */
    fun settingSpanish(id: String, on: Boolean): ViewerProfiles = changing(id) { it.copy(spanishOnly = on) }

    fun settingKaraokeWords(id: String, words: KaraokeWords): ViewerProfiles =
        changing(id) { it.copy(karaokeWords = words.name) }
    /** Picks the source [id]'s Spanish pages and tabs read, or null for the app to find it. */
    fun settingSpanishSource(id: String, sourceId: String?): ViewerProfiles = changing(id) { it.copy(spanishSourceId = sourceId) }

    fun settingKaraokeVocals(id: String, percent: Int): ViewerProfiles =
        changing(id) { it.copy(karaokeVocals = percent.coerceIn(0, 100)) }

    /** Keeps [mix] for this person. The mic's level is kept apart for songs with a score ([scored]) and without. */
    fun settingKaraokeMix(id: String, mix: VoiceMix, scored: Boolean): ViewerProfiles = changing(id) {
        val mic = mix.mic.coerceIn(0, 100)
        it.copy(
            karaokeMic = if (scored) it.karaokeMic else mic,
            karaokeSingMic = if (scored) mic else it.karaokeSingMic,
            karaokeEcho = mix.echo.coerceIn(0, 100),
            karaokeTune = mix.tune.name,
        )
    }

    /** Whose scoreboard [singer]'s songs go on: the profile with that name, else the one watching now. */
    fun boardFor(singer: String): ViewerProfile = profiles.firstOrNull { it.name.equals(singer.trim(), ignoreCase = true) } ?: active

    /** Puts a song on the singer's scoreboard. Returns this when they've already done better on it. */
    fun addingKaraokeScore(score: KaraokeScore): ViewerProfiles {
        val board = boardFor(score.singer)
        val scores = KaraokeScore.adding(board.karaokeScores, score)
        return if (scores == board.karaokeScores) this else changing(board.id) { it.copy(karaokeScores = scores) }
    }

    fun clearingKaraokeScores(id: String): ViewerProfiles = changing(id) { it.copy(karaokeScores = emptyList()) }

    /** Only what karaoke needs of each profile: who they are, their voice settings and their scores. */
    fun forKaraoke(): ViewerProfiles = copy(
        profiles = profiles.map {
            ViewerProfile(
                it.id, it.name, it.color,
                karaokeWords = it.karaokeWords, karaokeVocals = it.karaokeVocals, karaokeMic = it.karaokeMic, karaokeSingMic = it.karaokeSingMic,
                karaokeEcho = it.karaokeEcho, karaokeTune = it.karaokeTune, karaokeScores = it.karaokeScores,
            )
        },
    )

    /**
     * The same people as [theirs], under the names they have there, each with what this book kept of them. For the
     * karaoke app, whose profiles are Couchside's: one added there turns up here, and one deleted there goes.
     */
    fun following(theirs: ViewerProfiles): ViewerProfiles {
        val people = theirs.profiles.map { them -> find(them.id)?.copy(name = them.name, color = them.color) ?: them }
        return ViewerProfiles(people, if (people.any { it.id == activeId }) activeId else theirs.active.id)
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

    /** [id]'s karaoke page, unless it has one or every place is used. */
    fun addingKaraoke(id: String): ViewerProfiles {
        val me = find(id) ?: return this
        if (me.pages.any { it.isKaraoke }) return this
        val slot = (1..HomePages.MAX_PAGES).firstOrNull { s -> me.pages.none { it.slot == s } } ?: return this
        return changing(id) { it.copy(pages = it.pages + CustomPage(slot, "Karaoke", listOf("karaoke"), kind = CustomPage.KIND_KARAOKE)) }
    }

    /** [id]'s Colombia page, ready made. */
    fun addingColombia(id: String): ViewerProfiles = addingPage(id, "Colombia", HomePages.COLOMBIA_WORDS)

    /** Replaces the words that find a page's categories. Empty words change nothing. */
    fun settingWords(id: String, slot: Int, words: List<String>): ViewerProfiles {
        val kept = words.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (kept.isEmpty()) return this
        return changing(id) { me -> me.copy(pages = me.pages.map { if (it.slot == slot) it.copy(words = kept) else it }) }
    }

    /** Puts [team] on the banners of [id]'s page in [slot], or takes it off. Nothing changes when there's no room. */
    fun togglingBanner(id: String, slot: Int, team: BannerTeam): ViewerProfiles = changing(id) { me ->
        me.copy(
            pages = me.pages.map { page ->
                val left = page.banners.filterNot { it.isSameAs(team) }
                when {
                    page.slot != slot -> page
                    left.size < page.banners.size -> page.copy(banners = left)
                    left.size < BannerTeam.MOST -> page.copy(banners = left + team)
                    else -> page
                }
            },
        )
    }

    fun settingClub(id: String, slot: Int, club: String): ViewerProfiles {
        val name = clean(club)
        if (name.length < 3) return this
        return changing(id) { me -> me.copy(pages = me.pages.map { if (it.slot == slot) it.copy(club = name) else it }) }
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
