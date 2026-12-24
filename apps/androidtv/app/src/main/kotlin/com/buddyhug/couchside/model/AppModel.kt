package com.buddyhug.couchside.model

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.buddyhug.couchside.core.BufferProfile
import com.buddyhug.couchside.core.CheckedSource
import com.buddyhug.couchside.core.FormatMemory
import com.buddyhug.couchside.core.FrameRateMatching
import com.buddyhug.couchside.core.PictureSize
import com.buddyhug.couchside.core.PinLock
import com.buddyhug.couchside.core.HttpGetting
import com.buddyhug.couchside.core.ReloadGate
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.TimeWindow
import com.buddyhug.couchside.core.TimedLoads
import com.buddyhug.couchside.core.UpdateStatus
import com.buddyhug.couchside.core.checkM3USource
import com.buddyhug.couchside.core.checkXtreamSource
import com.buddyhug.couchside.core.channels.ChannelEditException
import com.buddyhug.couchside.core.channels.ChannelFilter
import com.buddyhug.couchside.core.channels.ChannelEdits
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.GuideChoice
import com.buddyhug.couchside.core.channels.ProviderCapacity
import com.buddyhug.couchside.core.channels.RecentChannel
import com.buddyhug.couchside.core.channels.RecentChannels
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.ChannelMatch
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.InstantReplay
import com.buddyhug.couchside.core.guide.ChannelGuide
import com.buddyhug.couchside.core.guide.GuideCache
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.guide.Catchup
import com.buddyhug.couchside.core.guide.CatchupShow
import com.buddyhug.couchside.core.guide.ProgramReminder
import com.buddyhug.couchside.core.guide.ProgramReminders
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import com.buddyhug.couchside.core.guide.SharedValue
import com.buddyhug.couchside.core.m3u.M3UAddress
import com.buddyhug.couchside.core.m3u.M3UClient
import com.buddyhug.couchside.core.m3u.M3UException
import com.buddyhug.couchside.core.sports.SportsChannel
import com.buddyhug.couchside.core.sports.SportsChannelIndex
import com.buddyhug.couchside.core.sports.SportsChannels
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsListing
import com.buddyhug.couchside.core.sports.SportsSource
import com.buddyhug.couchside.core.xmltv.XMLTVGuide
import com.buddyhug.couchside.core.xtream.XtreamAccount
import com.buddyhug.couchside.core.xtream.RefreshEvery
import com.buddyhug.couchside.core.xtream.XtreamCategory
import com.buddyhug.couchside.core.xtream.XtreamClient
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.core.xtream.XtreamException
import com.buddyhug.couchside.core.xtream.XtreamFileKind
import com.buddyhug.couchside.core.xtream.XtreamFiles
import com.buddyhug.couchside.core.xtream.XtreamLiveStream
import com.buddyhug.couchside.core.xtream.XtreamStreamFormat
import com.buddyhug.couchside.core.profile.BannerTeam
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.core.profile.TeamList
import com.buddyhug.couchside.core.sports.TeamFeed
import com.buddyhug.couchside.core.profile.SpanishService
import com.buddyhug.couchside.fantasy.TeamGamesAnswer
import com.buddyhug.couchside.core.vod.AskedTitles
import com.buddyhug.couchside.core.vod.FoundCollection
import com.buddyhug.couchside.core.vod.MovieCollections
import com.buddyhug.couchside.core.vod.SpanishTitles
import com.buddyhug.couchside.core.profile.ViewerProfiles
import com.buddyhug.couchside.data.ChannelEditStore
import com.buddyhug.couchside.data.ProfileLibrary
import com.buddyhug.couchside.data.ProfileStores
import com.buddyhug.couchside.data.RecentChannelStore
import com.buddyhug.couchside.data.SourceStore
import com.buddyhug.couchside.data.ViewingPrefs
import com.buddyhug.couchside.data.WatchProgress
import com.buddyhug.couchside.data.WatchProgressStore
import com.buddyhug.couchside.data.WatchlistItem
import com.buddyhug.couchside.data.WatchlistStore
import com.buddyhug.couchside.playback.TrackPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.time.Duration
import java.time.Instant
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** A show found in a guide, and the channel it's on. */
class ProgramHit(val source: SourceConfig, val channel: LiveChannel, val program: GuideProgram)

private const val MOST_PROGRAM_HITS = 60

/**
 * The app's state: the saved sources, and the calls that load from them. Use
 * it from the main thread; the loads move their own work off it.
 */
class AppModel(
    private val store: SourceStore,
    /** The viewer profiles, and each one's own favorites (channel edits), Recent, watchlist and Continue watching. */
    private val library: ProfileLibrary,
    private val http: HttpGetting,
    /** Where shared loads run, so a screen that closes doesn't stop them for the next. */
    private val scope: CoroutineScope,
    /** Where what Xtream sources answered is kept for the next time Couchside opens. */
    files: XtreamFiles,
    /** What [store] and [library] had when Couchside opened. */
    saved: SavedState,
    /** What there was time to read of [files] before the first screen. */
    first: FirstLists? = null,
    private val viewingPrefs: ViewingPrefs? = null,
) {
    /** The people who watch on this Shield, and who is watching now. */
    var profiles: ViewerProfiles by mutableStateOf(saved.profiles)
        private set

    /** The stores of the profile watching now. */
    private var stores: ProfileStores = library.open(profiles.activeId)
    private val editStore: ChannelEditStore get() = stores.edits
    private val recentStore: RecentChannelStore get() = stores.recent
    private val watchProgressStore: WatchProgressStore get() = stores.watchProgress
    private val watchlistStore: WatchlistStore get() = stores.watchlist

    /** Every saved source, in priority order, whoever is watching: for Settings and the editors. */
    var savedSources: List<SourceConfig> by mutableStateOf(saved.sources.orEmpty())
        private set

    /** The saved sources that the profile watching now shows. Everything there is to watch comes from these. */
    val sources: List<SourceConfig> by derivedStateOf { savedSources.filter { profiles.active.showsSource(it.id) } }

    /** What a search looks through: [sources], and the ones the profile turned off when it asks for those too. */
    val searchSources: List<SourceConfig> by derivedStateOf { if (profiles.active.searchesHidden) savedSources else sources }

    /** Set when the saved sources couldn't be read or written. */
    var storeProblem: String? by mutableStateOf(if (saved.sources == null) "Couldn't read your saved sources. Add them again." else null)
        private set

    /** Each source's channel edits, by source id. */
    private var channelEdits: Map<String, ChannelEdits> by mutableStateOf(saved.contents.edits.edits)

    /** Set when channel edits couldn't be read or saved. */
    var editsProblem: String? by mutableStateOf(problemReading(saved.contents.edits))
        private set

    /** The audio and captions picked last in the player, for the channels after. */
    val trackPreferences = TrackPreferences()

    /**
     * Which folders and channels Live TV leaves out (adult, other countries).
     * Every list the model hands out has it applied.
     */
    var channelFilter: ChannelFilter by mutableStateOf(viewingPrefs?.channelFilter ?: ChannelFilter())
        private set

    fun changeChannelFilter(filter: ChannelFilter) {
        channelFilter = filter
        viewingPrefs?.channelFilter = filter
        synchronized(filteredLists) { filteredLists.clear() }
    }

    /** How much live video the player keeps ahead. Applies to the next channel opened. */
    var bufferProfile: BufferProfile by mutableStateOf(viewingPrefs?.bufferProfile ?: BufferProfile.BALANCED)
        private set

    fun changeBufferProfile(profile: BufferProfile) {
        bufferProfile = profile
        viewingPrefs?.bufferProfile = profile
    }

    /** How the video fills the screen, in every player. */
    var pictureSize: PictureSize by mutableStateOf(viewingPrefs?.pictureSize ?: PictureSize.FIT)
        private set

    fun changePictureSize(size: PictureSize) {
        pictureSize = size
        viewingPrefs?.pictureSize = size
    }

    var frameRateMatching: FrameRateMatching by mutableStateOf(viewingPrefs?.frameRateMatching ?: FrameRateMatching.MOVIES)
        private set

    fun changeFrameRateMatching(matching: FrameRateMatching) {
        frameRateMatching = matching
        viewingPrefs?.frameRateMatching = matching
    }

    private var sealedPin: String? by mutableStateOf(viewingPrefs?.pin)

    /** Whether a PIN guards showing adult channels. */
    val hasPin: Boolean get() = sealedPin != null

    fun checkPin(pin: String): Boolean = sealedPin?.let { PinLock.matches(pin, it) } ?: true

    /** Sets the PIN, or takes the lock off with null. The caller has already checked the old one. */
    fun changePin(pin: String?) {
        sealedPin = pin?.let { PinLock.seal(it) }
        viewingPrefs?.pin = sealedPin
    }

    /** The shows to be told about when they start, the soonest first. */
    var reminders: List<ProgramReminder> by mutableStateOf(
        ProgramReminders.prune(viewingPrefs?.reminders.orEmpty(), Instant.now()),
    )
        private set

    fun changeReminders(updated: List<ProgramReminder>) {
        reminders = updated
        viewingPrefs?.reminders = updated
    }

    /** The reminder for [program] on [channel], whether it's set or not. */
    fun reminderFor(source: SourceConfig, channel: LiveChannel, program: GuideProgram) = ProgramReminder(
        source.id,
        channel.id,
        channel.name,
        program.title,
        program.start.epochSecond,
        program.end.epochSecond,
    )

    fun hasReminder(reminder: ProgramReminder) = ProgramReminders.isSet(reminders, reminder)

    fun toggleReminder(reminder: ProgramReminder) = changeReminders(ProgramReminders.toggle(reminders, reminder))

    /** The channel a reminder or a search result is on, with its edits, if its source still has it. */
    suspend fun findChannel(sourceId: String, channelId: String): Pair<SourceConfig, LiveChannel>? {
        val source = searchSources.firstOrNull { it.id == sourceId } ?: return null
        val find = { list: LoadedChannels -> list.channel(channelId)?.let { playable(source, list, it) } }
        return find(wholeList(source)) ?: reloadedList(source)?.let(find)
    }

    /** The past shows the source still keeps for [channel], newest first. */
    suspend fun catchupShows(source: SourceConfig, channel: LiveChannel): List<CatchupShow> {
        val stream = (channel.origin as? LiveChannel.Origin.Xtream)?.stream ?: return emptyList()
        return Catchup.playable(xtreamClient(source).dayEpg(stream.id), Instant.now(), channel.archiveDays)
    }

    /** Where to play a past show from. It carries the login: don't log it. */
    suspend fun catchupUrl(source: SourceConfig, channel: LiveChannel, show: CatchupShow): String? {
        val stream = (channel.origin as? LiveChannel.Origin.Xtream)?.stream ?: return null
        val credentials = source.xtream ?: return null
        // Only needed for a server that doesn't write its own start times.
        val zone = if (show.serverStart != null) {
            ZoneId.systemDefault()
        } else {
            liveAccount(source)?.serverTimeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        }
        return credentials.timeshiftUrl(
            stream.id,
            Catchup.stamp(show, zone),
            Catchup.minutes(show.program),
            source.liveFormat ?: XtreamStreamFormat.MPEG_TS,
        )
    }

    /** An instant replay ready to play: [url] carries the login, so don't log it. */
    class ReplayClip(val url: String, val offsetMs: Long, val clipMs: Long)

    /**
     * The archive clip of a play at [playAt] on [channel]: opens ~20 s before the play and runs
     * ~45 s. Null when the channel has no archive; a play too recent for the archive is reported
     * through [onWait] with the seconds to wait.
     */
    suspend fun replayClip(source: SourceConfig, channel: LiveChannel, playAt: Instant, onWait: (Long) -> Unit): ReplayClip? {
        val plan = InstantReplay.plan(playAt, Instant.now(), channel.archiveDays)
        if (plan is InstantReplay.Plan.TooRecent) onWait(plan.seconds)
        if (plan !is InstantReplay.Plan.Clip) return null
        val url = catchupUrl(source, channel, plan.show) ?: return null
        return ReplayClip(url, plan.offsetMs, plan.clipMs)
    }

    /** Each source's guide file, kept a while so typing another search doesn't download it again. */
    private val guideFiles = HashMap<String, Pair<java.io.File, Instant>>()
    private val guideFileLock = Mutex()

    private suspend fun guideFile(source: SourceConfig): java.io.File? = guideFileLock.withLock {
        guideFiles[source.id]?.let { (file, at) ->
            if (file.exists() && Duration.between(at, Instant.now()) < Duration.ofHours(2)) return@withLock file
            file.delete()
            guideFiles.remove(source.id)
        }
        val file = when (source.kind) {
            SourceKind.XTREAM -> xtreamClient(source).downloadGuide()
            SourceKind.M3U -> source.m3u?.takeIf { it.guide != null }?.let { M3UClient(it, http.askingAs(source.player)).downloadGuide() }
            SourceKind.APP -> null
        } ?: return@withLock null
        guideFiles[source.id] = file to Instant.now()
        file
    }

    /**
     * Shows on [source]'s channels whose title has [text], on now or in the next two days,
     * soonest first. Reads the source's whole guide, which can take a while.
     */
    suspend fun searchPrograms(source: SourceConfig, text: String): List<ProgramHit> {
        val file = guideFile(source) ?: return emptyList()
        val loaded = wholeList(source)
        val edited = EditedChannelList(loaded.list, edits(source))
        return withContext(Dispatchers.Default) {
            val now = Instant.now()
            val guide = file.inputStream().use {
                XMLTVGuide.parse(it, TimeWindow.starting(now, 48.hours)) { title -> title.contains(text, ignoreCase = true) }
            }
            // Which guide id each shown channel reads: the one picked by hand, else its own.
            val channelsById = HashMap<String, MutableList<LiveChannel>>()
            val shown = edited.shownFolders.flatMap { edited.shownChannels(it.id) }.distinctBy { it.id }
            for (channel in loaded.live(shown)) {
                val id = when (val origin = channel.origin) {
                    is LiveChannel.Origin.Xtream -> origin.stream.epgChannelId?.lowercase()
                    is LiveChannel.Origin.M3U -> when (val choice = channel.guide) {
                        is GuideChoice.GuideChannel -> choice.id.lowercase()
                        else -> guide.channelId(origin.channel)?.lowercase()
                    }
                }
                if (channel.guide != GuideChoice.NoGuide && !id.isNullOrEmpty()) channelsById.getOrPut(id) { ArrayList(1) } += channel
            }
            val hits = ArrayList<ProgramHit>()
            for (id in guide.programIds) {
                val channels = channelsById[id.lowercase()] ?: continue
                for (program in guide.programs(id)) {
                    if (program.end > now) hits += ProgramHit(source, channels.first(), program)
                }
            }
            // Soonest first, and in the channel list's order at the same time.
            val order = shown.withIndex().associate { it.value.id to it.index }
            hits.sortedWith(compareBy<ProgramHit>({ it.program.start }, { order[it.channel.id] })).take(MOST_PROGRAM_HITS)
        }
    }

    /** When live TV or a movie stops by itself, if a sleep timer is set. */
    var sleepAt: Instant? by mutableStateOf(null)

    /** Who the top bar greets. Empty until it's typed in Settings. */
    var viewerName: String by mutableStateOf(profiles.active.name)
        private set

    /** Renames the profile watching now. */
    fun changeViewerName(name: String) {
        renameProfile(profiles.activeId, name)
    }

    private fun keepProfiles(book: ViewerProfiles) {
        profiles = book
        library.save(book)
        viewerName = book.active.name
        // The first profile's name is also the one the greeting used before profiles.
        if (book.find(ViewerProfiles.FIRST_ID) != null) viewingPrefs?.viewerName = book.find(ViewerProfiles.FIRST_ID)!!.name
    }

    /** False until someone picks who's watching, when there is more than one profile. */
    var profileChosen: Boolean by mutableStateOf(profiles.profiles.size < 2)
        private set

    /** Picks who's watching, as the start-up screen does. */
    fun chooseProfile(id: String) {
        switchProfile(id)
        profileChosen = true
    }

    fun addProfile(name: String) {
        keepProfiles(profiles.adding(name))
    }

    fun renameProfile(id: String, name: String) {
        keepProfiles(profiles.renaming(id, name))
    }

    /** Shows [id]'s favorites, Recent, watchlist and Continue watching, and no one else's. */
    fun switchProfile(id: String) {
        if (id == profiles.activeId || profiles.find(id) == null) return
        stores = library.open(id)
        keepProfiles(profiles.switchedTo(id))
        val contents = stores.load()
        watchProgress = contents.watchProgress
        watchlist = contents.watchlist
        channelEdits = contents.edits.edits
        editsProblem = problemReading(contents.edits)
        recent = ofSavedSources(contents.recent)
    }

    private fun problemReading(edits: ChannelEditStore.Loaded) =
        if (edits.unreadable > 0) "Couldn't read some of your channel changes. Make them again." else null

    private fun ofSavedSources(recent: RecentChannels) = recent.onlySources(savedSources.mapTo(HashSet()) { it.id })

    /** True unless the profile watching now hid the top-bar tab [name] ([com.buddyhug.couchside.ui.HomeTab] names). */
    fun tabShown(name: String): Boolean {
        if (name.startsWith("CUSTOM_")) {
            val page = profiles.active.pages.firstOrNull { it.tabName == name } ?: return false
            return page.tabName !in profiles.active.hiddenTabs
        }
        return name !in profiles.active.hiddenTabs
    }

    /** The page the watching profile has in the bar place [tabName], or null. */
    fun pageFor(tabName: String): CustomPage? = profiles.active.pages.firstOrNull { it.tabName == tabName }

    /** Shows or hides a tab for the profile watching now. */
    fun setTabHidden(name: String, hidden: Boolean) {
        keepProfiles(profiles.settingHidden(profiles.activeId, name, hidden))
    }

    /** Shows or hides a source for the profile [profileId]. False when it's the last one that shows there, which stays. */
    fun setSourceHidden(profileId: String, source: SourceConfig, hidden: Boolean): Boolean {
        val updated = profiles.settingSourceHidden(profileId, source.id, hidden, savedSources.map { it.id })
        if (updated == profiles) return false
        keepProfiles(updated)
        return true
    }

    /** Whether searches by the profile [profileId] look in the sources it turned off too. */
    fun setSearchesHidden(profileId: String, on: Boolean) {
        keepProfiles(profiles.settingSearchHidden(profileId, on))
    }

    /** Where TMDB's Spanish-language titles come from (the bridge); set by the app once it has one. */
    var spanishSource: (suspend (tv: Boolean) -> SpanishTitles?)? = null
    private val spanishKept = HashMap<Boolean, SpanishTitles>()

    /** TMDB's Spanish-language titles, kept after the first read. Null when it can't be had. */
    suspend fun spanishTitles(tv: Boolean): SpanishTitles? =
        spanishKept[tv] ?: spanishSource?.invoke(tv)?.also { spanishKept[tv] = it }

    /** Where TMDB's Spanish-language reality shows come from (the bridge); set by the app once it has one. */
    var spanishRealitySource: (suspend () -> SpanishTitles?)? = null
    private var spanishRealityKept: SpanishTitles? = null

    /** TMDB's Spanish-language reality shows by their Spanish names, kept after the first read. Null when they can't be had. */
    suspend fun spanishReality(): SpanishTitles? =
        spanishRealityKept ?: spanishRealitySource?.invoke()?.inSpanish()?.also { spanishRealityKept = it }

    /**
     * The movies or shows of [source] that TMDB lists as Spanish-language, most popular first, found by name in
     * the provider's whole library, whatever it calls its categories. Empty when TMDB isn't reachable.
     */
    suspend fun spanishPicks(source: SourceConfig, kind: VodKind, limit: Int): List<PosterItem> {
        val titles = spanishTitles(kind == VodKind.SHOWS) ?: return emptyList()
        val library = orNull { vod.posters(kind, source, null) } ?: return emptyList()
        // It's every title the source has to go through, for the same answer while the lists are the same.
        val key = Triple(source.id, kind, limit)
        picksKept[key]?.takeIf { it.titles === titles && it.library.get() === library }?.let { return it.picks }
        val picks = withContext(Dispatchers.Default) { titles.pick(library, limit) { it.title } }
        picksKept[key] = KeptPicks(titles, WeakReference(library), picks)
        return picks
    }

    /** What [spanishPicks] found, and the lists it found it in. */
    private class KeptPicks(val titles: SpanishTitles, val library: WeakReference<List<PosterItem>>, val picks: List<PosterItem>)

    private val picksKept = HashMap<Triple<String, VodKind, Int>, KeptPicks>()

    /** The themed collections under the search bar. */
    internal val themes = CollectionLibrary(this)

    /** Where TMDB's movie series come from (the bridge); set by the app once it has one. */
    var collectionsSource: (suspend () -> MovieCollections?)? = null

    /** The bridge's whole list, once it has one, and when it was read. */
    private var collectionsKept: Pair<MovieCollections, Instant>? = null

    /** TMDB's movie series, asked for once a day. While the bridge is still making its list, each call has what there is so far. */
    suspend fun movieCollections(): MovieCollections? {
        val kept = collectionsKept
        if (kept != null && Duration.between(kept.second, Instant.now()) < Duration.ofDays(1)) return kept.first
        val list = collectionsSource?.invoke() ?: return kept?.first
        if (!list.building) collectionsKept = list to Instant.now()
        return list
    }

    /**
     * The series in [list] that [source] has at least two movies of, best known first, found by name in its whole
     * library. The adult categories are left out, and a dubbed copy is only used when there's no other.
     */
    suspend fun collectionsIn(source: SourceConfig, list: MovieCollections): List<FoundCollection<PosterItem>> {
        val library = orNull { vod.posters(VodKind.MOVIES, source, null) } ?: return emptyList()
        collectionsFound[source.id]?.takeIf { it.list === list && it.library.get() === library }?.let { return it.found }
        val categories = orNull { vod.categories(VodKind.MOVIES, source) }.orEmpty()
        val found = withContext(Dispatchers.Default) {
            fun foreign(name: String) = ChannelFilter.countryMark(name)?.let { it !in ChannelFilter.ENGLISH } ?: false
            val adult = categories.filter { ChannelFilter.isAdult(it.name) }.mapTo(HashSet()) { it.id }
            val dubbed = categories.filter { foreign(it.name) }.mapTo(HashSet()) { it.id }
            val shown = if (adult.isEmpty()) library else library.filter { it.categoryId !in adult }
            list.find(shown, { it.categoryId in dubbed || foreign(it.name) }) { it.name }
        }
        collectionsFound[source.id] = KeptCollections(list, WeakReference(library), found)
        return found
    }

    /** What [collectionsIn] found, and the lists it found it in. */
    private class KeptCollections(val list: MovieCollections, val library: WeakReference<List<PosterItem>>, val found: List<FoundCollection<PosterItem>>)

    private val collectionsFound = HashMap<String, KeptCollections>()

    /** The series found last on [source], to show at once on the way back to Movies. */
    fun cachedCollections(source: SourceConfig): List<FoundCollection<PosterItem>> = collectionsFound[source.id]?.found.orEmpty()

    /** Turns AI search on or off for the profile [profileId]. */
    fun setAsksAi(profileId: String, on: Boolean) {
        keepProfiles(profiles.settingAsksAi(profileId, on))
    }

    /** Where the titles that fit a request in plain words come from (the bridge); set by the app once it has one. */
    var askSource: (suspend (text: String) -> AskAnswer)? = null

    /**
     * The movies and shows that fit [text], a request in plain words, among those of the sources that searches
     * look in: the bridge's AI names titles, and they're found by name in each whole library. A new request is
     * billed to the bridge's owner, so this is only for one the viewer made.
     */
    suspend fun ask(text: String): AskFound {
        val answer = askSource?.invoke(text) ?: AskAnswer(null, "AI search needs the bridge. Set it up in Settings.")
        val asked = answer.titles ?: return AskFound(text, problem = answer.problem)
        val from = searchSources.filter { it.kind == SourceKind.XTREAM }
        val missing = ArrayList<String>()
        val library = VodKind.entries.associateWith { kind ->
            from.flatMap { source -> orNull { vod.posters(kind, source, null) } ?: emptyList<PosterItem>().also { missing += source.label } }
        }
        val items = withContext(Dispatchers.Default) {
            asked.pick(library[VodKind.MOVIES].orEmpty(), library[VodKind.SHOWS].orEmpty()) { it.name }
        }
        return AskFound(
            text,
            items,
            asked.titles.map { it.title },
            problem = missing.distinct().takeIf { it.isNotEmpty() }?.let { "Couldn't read all of ${it.joinToString(" and ")}'s movies and shows." },
        )
    }

    /** Where a team's games come from (the bridge); set by the app once it has one. */
    var teamGamesSource: (suspend (team: String, kind: String, id: String?) -> TeamGamesAnswer)? = null

    /** Where headlines and clips about a banner's team come from (the bridge). */
    var teamFeedSource: (suspend (about: String) -> TeamFeed?)? = null

    suspend fun teamFeed(about: String): TeamFeed? = teamFeedSource?.invoke(about)

    /** Where the teams to pick for banners come from (the bridge): the leagues for null, else that league's teams. */
    var teamListSource: (suspend (league: String?) -> TeamList?)? = null

    suspend fun teamList(league: String?): TeamList? = teamListSource?.invoke(league)

    /** The games of a banner's team, on a page that follows [club] for Richard Ríos. */
    suspend fun teamGames(team: BannerTeam, club: String): TeamGamesAnswer =
        when (team.kind) {
            BannerTeam.RIOS -> teamGamesSource?.invoke(club, BannerTeam.CLUB, null)
            BannerTeam.LEAGUE -> teamGamesSource?.invoke(team.id ?: team.name, BannerTeam.LEAGUE, null)
            else -> teamGamesSource?.invoke(team.name, team.kind, team.id)
        } ?: TeamGamesAnswer(null, "Schedules are not available yet.")

    /** The source that is Spanish through and through, by its folder and category names. Null when none is. */
    private var spanishFoundId: String? by mutableStateOf(null)

    /** The Xtream source to take Spanish movies and shows from, when it isn't [spanishHome]. */
    private var spanishTitlesId: String? by mutableStateOf(null)

    /** The Xtream sources that answered and have no movies or shows. */
    private var liveOnlyIds: Set<String> by mutableStateOf(emptySet())

    /** The viewer's Spanish service: the one picked in Settings, else the one found. Null when every source is a general one. */
    val spanishHome: SourceConfig?
        get() {
            val playable = sources.filter { it.kind != SourceKind.APP }
            return playable.firstOrNull { it.id == profiles.active.spanishSourceId } ?: playable.firstOrNull { it.id == spanishFoundId }
        }

    /** The Xtream source for movies and shows: for the Spanish pages and tabs the Spanish one when it has any, else the first. */
    fun xtreamFor(spanish: Boolean): SourceConfig? {
        val xtream = sources.filter { it.kind == SourceKind.XTREAM }
        if (!spanish) return xtream.firstOrNull()
        val home = spanishHome
        return xtream.firstOrNull { it.id == home?.id && it.id !in liveOnlyIds }
            ?: xtream.firstOrNull { it.id == spanishTitlesId }
            ?: xtream.firstOrNull { it.id != home?.id }
            ?: xtream.firstOrNull()
    }

    /** Where the Colombia page's live channels come from: the Spanish service first, then the others. */
    val spanishLiveSources: List<SourceConfig>
        get() {
            val home = spanishHome
            return sources.filter { it.kind != SourceKind.APP }.sortedBy { it.id != home?.id }
        }

    /** Whether the profile watching now has anything that reads the Spanish service. */
    val wantsSpanish: Boolean
        get() = profiles.active.spanishOnly || profiles.active.pages.any { it.topics.isNotEmpty() }

    /**
     * Finds the Spanish service among the sources by what they call their folders and categories. When none
     * is mostly Spanish, or it has no movies or shows, those come from the source with most of TMDB's Spanish titles.
     */
    suspend fun findSpanishHome() {
        val playable = sources.filter { it.kind != SourceKind.APP }
        val liveOnly = HashSet<String>()
        val names = coroutineScope {
            playable.map { source ->
                async {
                    val folders = orNull { sourceFolders(source) }.orEmpty().map { it.name }
                    if (source.kind != SourceKind.XTREAM) return@async source.id to folders
                    val categories = VodKind.entries.map { kind -> orNull { vod.categories(kind, source) } }
                    if (categories.all { it != null && it.isEmpty() }) liveOnly += source.id
                    source.id to folders + categories.flatMap { it.orEmpty() }.map { it.name }
                }
            }.awaitAll()
        }
        liveOnlyIds = liveOnly
        spanishFoundId = withContext(Dispatchers.Default) { SpanishService.find(names) }

        val withTitles = playable.filter { it.kind == SourceKind.XTREAM && it.id !in liveOnly }
        val home = spanishHome
        spanishTitlesId = if (withTitles.size < 2 || withTitles.any { it.id == home?.id }) {
            null
        } else {
            withTitles.map { source -> source.id to VodKind.entries.sumOf { spanishPicks(source, it, SPANISH_SCAN).size } }
                .maxByOrNull { it.second }?.takeIf { it.second > 0 }?.first
        }
    }

    /** Picks the Spanish service for the profile watching now, or null to have it found. */
    fun setSpanishSource(sourceId: String?) {
        keepProfiles(profiles.settingSpanishSource(profiles.activeId, sourceId))
    }

    /** Keeps Movies and Shows to Spanish-language categories for the profile watching now, or lifts that. */
    fun setSpanishOnly(on: Boolean) {
        keepProfiles(profiles.settingSpanish(profiles.activeId, on))
    }

    /** Where Sing mode shows the words for the profile watching now. */
    fun setKaraokeWords(words: com.buddyhug.couchside.core.karaoke.KaraokeWords) {
        keepProfiles(profiles.settingKaraokeWords(profiles.activeId, words))
    }

    /** How loud the original singer is on split karaoke songs, for the profile watching now. */
    fun setKaraokeVocals(percent: Int) {
        keepProfiles(profiles.settingKaraokeVocals(profiles.activeId, percent))
    }

    /** How far behind this TV's speakers are, in ms: karaoke's words, notes and score wait that long. */
    var karaokeDelayMs: Int by mutableIntStateOf(viewingPrefs?.karaokeDelayMs ?: 0)
        private set

    fun setKaraokeDelay(ms: Int) {
        karaokeDelayMs = com.buddyhug.couchside.core.karaoke.BeatTest.clamp(ms)
        viewingPrefs?.karaokeDelayMs = karaokeDelayMs
    }

    /** How long the mic's sound takes to reach the TV, in ms: the score allows for it. */
    var karaokeMicDelayMs: Int by mutableIntStateOf(viewingPrefs?.karaokeMicDelayMs ?: 0)
        private set

    fun setKaraokeMicDelay(ms: Int) {
        karaokeMicDelayMs = com.buddyhug.couchside.core.karaoke.BeatTest.clamp(ms)
        viewingPrefs?.karaokeMicDelayMs = karaokeMicDelayMs
    }

    /** How much later than timed a YouTube video's words show, in ms, as last set beside it on this TV. */
    fun karaokeWordShift(videoId: String): Int = viewingPrefs?.karaokeWordShift(videoId) ?: 0

    fun setKaraokeWordShift(videoId: String, ms: Int) {
        viewingPrefs?.setKaraokeWordShift(videoId, ms)
    }

    /** How the mic sounds in the TV's speakers, for the profile watching now. */
    fun setKaraokeMix(mix: com.buddyhug.couchside.core.karaoke.VoiceMix, scored: Boolean) {
        keepProfiles(profiles.settingKaraokeMix(profiles.activeId, mix, scored))
    }

    /** Puts a song on the singer's scoreboard. True when it's their best at that song. */
    fun addKaraokeScore(score: com.buddyhug.couchside.core.karaoke.KaraokeScore): Boolean {
        val after = profiles.addingKaraokeScore(score)
        if (after === profiles) return false
        keepProfiles(after)
        return true
    }

    fun clearKaraokeScores(profileId: String) {
        keepProfiles(profiles.clearingKaraokeScores(profileId))
    }

    /** Adds the ready-made Colombia page to the profile watching now. */
    fun addColombiaPage() {
        keepProfiles(profiles.addingColombia(profiles.activeId))
    }

    fun addKaraokePage() {
        keepProfiles(profiles.addingKaraoke(profiles.activeId))
    }

    /** Adds a page of the watching profile's own: [title], and the category words found by [words]. */
    fun addPage(title: String, words: List<String>) {
        keepProfiles(profiles.addingPage(profiles.activeId, title, words))
    }

    fun setPageWords(slot: Int, words: List<String>) {
        keepProfiles(profiles.settingWords(profiles.activeId, slot, words))
    }

    fun renamePage(slot: Int, title: String) {
        keepProfiles(profiles.renamingPage(profiles.activeId, slot, title))
    }

    /** Puts a team on a page's banners, or takes it off. */
    fun toggleBanner(slot: Int, team: BannerTeam) {
        keepProfiles(profiles.togglingBanner(profiles.activeId, slot, team))
    }

    fun setPageClub(slot: Int, club: String) {
        keepProfiles(profiles.settingClub(profiles.activeId, slot, club))
    }

    fun removePage(slot: Int) {
        keepProfiles(profiles.removingPage(profiles.activeId, slot))
    }

    /** Removes a profile with everything it kept. The last one can't go. */
    fun removeProfile(id: String) {
        val left = profiles.removing(id)
        if (left == profiles) return
        val wasActive = id == profiles.activeId
        if (wasActive) switchProfile(left.activeId)
        keepProfiles(profiles.removing(id))
        library.erase(id)
    }

    /** Whether titles are written under posters. Off is artwork alone. */
    var posterTitles: Boolean by mutableStateOf(viewingPrefs?.posterTitles ?: true)
        private set

    fun changePosterTitles(on: Boolean) {
        posterTitles = on
        viewingPrefs?.posterTitles = on
    }

    /** Whether the live channel goes on in a small window over other screens. */
    var pipEnabled: Boolean by mutableStateOf(viewingPrefs?.pictureInPicture ?: true)
        private set

    /** Whether an instant replay keeps the live channel in a small corner window. Off unless the provider allows two streams. */
    var replayPip: Boolean by mutableStateOf(viewingPrefs?.replayPip ?: false)
        private set

    fun changeReplayPip(on: Boolean) {
        replayPip = on
        viewingPrefs?.replayPip = on
    }

    fun changePipEnabled(on: Boolean) {
        pipEnabled = on
        viewingPrefs?.pictureInPicture = on
    }

    /**
     * Each loaded list with the [channelFilter] applied, kept while the loaded list is. Null when
     * the filter leaves nothing out: holding the list itself here would keep it in memory for good.
     */
    private val filteredLists = java.util.WeakHashMap<LoadedChannels, Pair<ChannelFilter, LoadedChannels?>>()

    /** [filtered] off the main thread, for a list just loaded: it reads every channel's name. */
    private suspend fun filteredInBackground(loaded: LoadedChannels): LoadedChannels =
        withContext(Dispatchers.Default) { filtered(loaded) }

    /** A loaded list as Live TV shows it, with the [channelFilter] applied. */
    private fun filtered(loaded: LoadedChannels): LoadedChannels {
        val filter = channelFilter
        if (filter.isOff || loaded === LoadedChannels.EMPTY) return loaded
        synchronized(filteredLists) {
            filteredLists[loaded]?.takeIf { it.first == filter }?.let { return it.second ?: loaded }
        }
        return loaded.filtered(filter).also { keepFiltered(loaded, filter, it) }
    }

    private fun keepFiltered(loaded: LoadedChannels, filter: ChannelFilter, result: LoadedChannels) {
        synchronized(filteredLists) { filteredLists[loaded] = filter to result.takeIf { it !== loaded } }
    }

    /** Persists watch-progress and watchlist updates in order, off the main thread. */
    private val vodSaving = Dispatchers.IO.limitedParallelism(1)

    var watchProgress: List<WatchProgress> by mutableStateOf(saved.contents.watchProgress)
        private set

    fun saveWatchProgress(item: WatchProgress) {
        val store = watchProgressStore
        val updated = store.applySave(watchProgress, item)
        watchProgress = updated
        scope.launch(vodSaving) { store.write(updated) }
    }

    fun progressFor(key: String): WatchProgress? = watchProgress.firstOrNull { it.key == key }

    var watchlist: List<WatchlistItem> by mutableStateOf(saved.contents.watchlist)
        private set

    fun isInWatchlist(key: String): Boolean = watchlist.any { it.key == key }

    fun toggleWatchlist(item: WatchlistItem) {
        val store = watchlistStore
        val updated = store.applyToggle(watchlist, item)
        watchlist = updated
        scope.launch(vodSaving) { store.write(updated) }
    }

    /** The channels played lately, the latest first, for Recent in Live TV. */
    var recent: RecentChannels by mutableStateOf(ofSavedSources(saved.contents.recent))
        private set

    /** Xtream channels' guides, shared by all the channel lists. */
    private val guides = GuideCache<GuideKey>()

    /**
     * Counts the lists of folders and channels that newer ones took the place of. What was loaded
     * before is handed out at once, however old, and loaded again behind it, so a screen that shows
     * one reads this and looks again when it changes.
     */
    var channelChanges: Int by mutableIntStateOf(0)
        private set

    /** [channelChanges], of only the lists that have every channel of a source. */
    var wholeListChanges: Int by mutableIntStateOf(0)
        private set

    private val shelves = XtreamShelves(files, scope, ::savedSource)

    /** What's loading again in the background, for the small status text. */
    val updates = UpdateStatus()

    /** Whether that status text is shown (Settings → Appearance & App). */
    var updateStatusShown: Boolean by mutableStateOf(viewingPrefs?.updateStatus ?: true)
        private set

    fun changeUpdateStatusShown(on: Boolean) {
        updateStatusShown = on
        viewingPrefs?.updateStatus = on
    }

    /** Loading again what was kept waits until the app has opened, and doesn't crowd out what's asked for. */
    private val reloads = ReloadGate(scope, quiet = Duration.ofSeconds(4), atOnce = 2)

    /** Each Xtream source's folders. An M3U source's are in its playlist. */
    private val xtreamFolders = TimedLoads<String, List<SourceFolder>>(
        scope,
        KEEP_LISTS,
        shelf = shelves.shelf(
            place = { XtreamPlace(XtreamFileKind.CHANNEL_CATEGORIES, it, null) },
            rows = { folders -> folders.map { XtreamCategory(it.id, it.name) } },
            result = { _, rows -> rows.map { SourceFolder(it.id, it.name) } },
        ),
        gate = reloads,
        status = updates,
        label = "channels",
        onReplaced = { channelChanges += 1 },
    )

    /** Xtream channels by source and folder. Asking a folder at a time keeps big providers quick. */
    private val xtreamFolderLists = TimedLoads<Pair<String, String>, LoadedChannels>(
        scope,
        KEEP_LISTS,
        most = MOST_FOLDER_LISTS,
        shelf = shelves.shelf(
            place = { (sourceId, folderId) -> XtreamPlace(XtreamFileKind.CHANNELS, sourceId, folderId) },
            rows = LoadedChannels::streams,
            result = { (sourceId, folderId), streams -> xtreamList(sourceId, streams, folderId) },
            // A folder that hasn't been opened before is in the whole list too.
            standIn = { (sourceId, folderId) ->
                val whole = xtreamLists.cached(sourceId)
                val streams = withContext(Dispatchers.Default) {
                    whole?.streams(folderId)
                        ?: shelves.read(XtreamPlace(XtreamFileKind.CHANNELS, sourceId, null))?.value.orEmpty().filter { it.categoryId == folderId }
                }
                if (streams.isEmpty()) null else xtreamList(sourceId, streams, folderId)
            },
        ),
        gate = reloads,
        same = LoadedChannels::isSameAs,
        status = updates,
        label = "channels",
        onReplaced = { channelChanges += 1 },
    )

    /** Each Xtream source's whole list, for its favorites, its editor, and channels moved between its folders. */
    private val xtreamLists: TimedLoads<String, LoadedChannels> = TimedLoads(
        scope,
        KEEP_LISTS,
        shelf = shelves.shelf(
            place = { XtreamPlace(XtreamFileKind.CHANNELS, it, null) },
            rows = LoadedChannels::streams,
            result = { sourceId, streams -> xtreamList(sourceId, streams, null) },
        ),
        gate = reloads,
        same = LoadedChannels::isSameAs,
        status = updates,
        label = "channels",
        onReplaced = ::wholeListReplaced,
    )

    /** Each M3U source's playlist, so opening one group after another doesn't fetch it every time. */
    private val playlists = TimedLoads<String, LoadedChannels>(
        scope,
        KEEP_LISTS,
        gate = reloads,
        same = LoadedChannels::isSameAs,
        status = updates,
        label = "channels",
        onReplaced = ::wholeListReplaced,
    )

    /** Takes up what was asked for while Couchside was closed, when it's still in memory from before. */
    fun takeNewerLists() {
        scope.launch {
            xtreamFolders.takeNewer()
            xtreamLists.takeNewer()
            xtreamFolderLists.takeNewer()
            vod.takeNewer()
        }
    }

    /** How often the lists are asked for again while Couchside is closed (Settings → Sources & TV). */
    var refreshEvery: RefreshEvery by mutableStateOf(viewingPrefs?.refreshEvery ?: RefreshEvery.OFF)
        private set

    fun changeRefreshEvery(every: RefreshEvery) {
        refreshEvery = every
        viewingPrefs?.refreshEvery = every
    }

    private fun wholeListReplaced() {
        channelChanges += 1
        wholeListChanges += 1
    }

    /** The sources' movies and shows. */
    internal val vod = VodLibrary(scope, shelves, reloads, updates) { xtreamClient(it) }

    /** What's on the viewers' own pages. */
    internal val pages = PageLibrary(this)

    /** Each M3U source's whole XMLTV guide, loaded once for all its channels. */
    private val xmltvGuides = HashMap<String, SharedValue<XMLTVGuide>>()

    init {
        first?.let(::startWith)
        shelves.tidy { savedSources }
    }

    private fun startWith(first: FirstLists) {
        vod.startWith(first)
        for ((sourceId, folders) in first.folders) xtreamFolders.put(sourceId, folders)
        for (channels in first.channels) {
            xtreamFolderLists.put(channels.sourceId to channels.folderId, channels.list)
            keepFiltered(channels.list.value, first.filter, channels.filtered)
        }
    }

    /** A source the profile watching now shows. */
    fun source(id: String): SourceConfig? = sources.firstOrNull { it.id == id }

    /** Any saved source, shown or not. */
    fun savedSource(id: String): SourceConfig? = savedSources.firstOrNull { it.id == id }

    /**
     * Checks an Xtream login with its server, then saves it as a new source.
     * When the server turns Couchside away and answers another player, the
     * source keeps asking as that one. When the login was read out of the
     * provider's [link] and the server turns away the login check, the link
     * is tried as an M3U playlist, and saved as one when that works
     * ([checkXtreamSource]).
     */
    suspend fun addXtreamSource(server: String, username: String, password: String, link: String?) {
        val credentials = XtreamCredentials.create(server, username, password)
        save(savedSources + newSource(checkXtreamSource(credentials, link?.takeIf { it.isNotBlank() }, http), "", null))
    }

    /**
     * Checks an M3U playlist with its server, and the guide given with it or
     * one it finds, then saves it as a new source. When the server turns
     * Couchside away and answers another player, the source keeps asking as
     * that one. When the server turns away the playlist and its link carries
     * an Xtream login, the login is tried, and saved as an Xtream source when
     * that works ([checkM3USource]).
     */
    suspend fun addM3USource(name: String, playlist: String, guide: String, maxStreams: Int?) {
        save(savedSources + newSource(checkM3USource(M3UAddress.create(playlist, guide), http), name, maxStreams))
    }

    /** A source to save for one its server answered, named [name] unless that's empty. */
    private fun newSource(checked: CheckedSource, name: String, maxStreams: Int?): SourceConfig {
        val label = name.trim()
        return when (checked) {
            is CheckedSource.Xtream -> SourceConfig(
                kind = SourceKind.XTREAM,
                label = label.ifEmpty { checked.credentials.host },
                maxStreams = maxStreams ?: checked.account.maxConnections,
                priority = nextPriority,
                xtream = checked.credentials,
                liveFormat = checked.account.preferredFormat,
                player = checked.player,
            )
            is CheckedSource.M3U -> SourceConfig(
                kind = SourceKind.M3U,
                label = label.ifEmpty { checked.address.host },
                maxStreams = maxStreams,
                priority = nextPriority,
                m3u = checked.address,
                player = checked.player,
            )
        }
    }

    /** Forgets a source, with its login or addresses, and its channel edits. */
    suspend fun remove(source: SourceConfig) {
        save(savedSources.filter { it.id != source.id })
        keepProfiles(profiles.withoutSource(source.id))
        xtreamFolders.forget { it == source.id }
        xtreamFolderLists.forget { it.first == source.id }
        xtreamLists.forget { it == source.id }
        playlists.forget { it == source.id }
        xmltvGuides.remove(source.id)
        vod.forget(source.id)
        pages.forget(source.id)
        shelves.forget(source.id)
        watchProgressStore.let { store ->
            val cleaned = watchProgress.filterNot { it.sourceId == source.id }
            if (cleaned.size != watchProgress.size) {
                watchProgress = cleaned
                scope.launch(vodSaving) { store.write(cleaned) }
            }
        }
        watchlistStore.let { store ->
            val cleaned = watchlist.filterNot { it.sourceId == source.id }
            if (cleaned.size != watchlist.size) {
                watchlist = cleaned
                scope.launch(vodSaving) { store.write(cleaned) }
            }
        }
        if (channelEdits.containsKey(source.id)) {
            channelEdits = channelEdits - source.id
            editStore.save(source.id, null)
        }
        keepRecent(recent.withoutSource(source.id))
        // The other profiles' shelves and edits for this source go too.
        for (other in profiles.profiles) {
            if (other.id == profiles.activeId) continue
            val theirs = library.open(other.id)
            theirs.watchProgress.load().filterNot { it.sourceId == source.id }.let { theirs.watchProgress.write(it) }
            theirs.watchlist.load().filterNot { it.sourceId == source.id }.let { theirs.watchlist.write(it) }
            theirs.edits.save(source.id, null)
            theirs.recent.save(theirs.recent.load().withoutSource(source.id))
        }
    }

    /** Remembers that [channel] is playing, for Recent in Live TV. */
    fun played(source: SourceConfig, channel: LiveChannel) {
        keepRecent(recent.played(RecentChannel(source.id, channel.id, channel.sourceFolderId)))
    }

    /** Takes a channel off Recent. */
    fun forgetRecent(entry: RecentChannel) {
        keepRecent(recent.without(entry.sourceId, entry.channelId))
    }

    private fun keepRecent(updated: RecentChannels) {
        if (updated == recent) return
        recent = updated
        recentStore.save(updated)
    }

    /**
     * Channels a recent one is among, as the source gives them: the source's
     * whole list when it's loaded, or else the folder the source lists the
     * channel in, so a big provider doesn't send every channel for it.
     */
    suspend fun recentList(source: SourceConfig, entry: RecentChannel): LoadedChannels = filteredInBackground(
        cachedSourceWholeList(source)?.takeIf { it.channel(entry.channelId) != null } ?: when (source.kind) {
            SourceKind.XTREAM -> xtreamFolder(source, entry.folderId)
            SourceKind.M3U -> playlist(source)
            SourceKind.APP -> LoadedChannels.EMPTY
        },
    )

    /** What [recentList] gives, if it's here. */
    fun cachedRecentList(source: SourceConfig, entry: RecentChannel): LoadedChannels? =
        (
            cachedSourceWholeList(source)?.takeIf { it.channel(entry.channelId) != null } ?: when (source.kind) {
                SourceKind.XTREAM -> cachedXtreamFolder(source, entry.folderId)
                SourceKind.M3U -> playlists.cached(source.id)
                SourceKind.APP -> LoadedChannels.EMPTY
            }
            )?.let(::filtered)

    /** What the person changed about a source's channels. */
    fun edits(source: SourceConfig): ChannelEdits = channelEdits[source.id] ?: ChannelEdits.NONE

    /**
     * Changes a source's channel edits, shows them, and saves them on the
     * Shield. Throws [ChannelEditException] when the change can't be made,
     * such as a number that isn't one or more changes than are kept, and
     * changes nothing then.
     */
    fun edit(source: SourceConfig, change: (ChannelEdits) -> ChannelEdits) {
        val updated = change(edits(source))
        // Checks the size before anything changes.
        val bytes = if (updated.isEmpty) null else updated.toStorageBytes()
        channelEdits = if (updated.isEmpty) channelEdits - source.id else channelEdits + (source.id to updated)
        editStore.save(source.id, bytes) { saved ->
            editsProblem = if (saved) null else "Couldn't save your channel changes on this Shield. They'll be lost when Couchside closes."
        }
    }

    /** A source's folders, if they're here. */
    fun cachedFolders(source: SourceConfig): List<SourceFolder>? = when (source.kind) {
        SourceKind.XTREAM -> xtreamFolders.cached(source.id)
        SourceKind.M3U -> playlists.cached(source.id)?.list?.folders
        SourceKind.APP -> emptyList()
    }?.let(channelFilter::folders)

    /**
     * A source's folders as the source lists them, Xtream categories or the
     * playlist's groups, less the ones the [channelFilter] leaves out.
     */
    suspend fun folders(source: SourceConfig): List<SourceFolder> = channelFilter.folders(sourceFolders(source))

    /** A source's folders as the source lists them, all of them. */
    private suspend fun sourceFolders(source: SourceConfig): List<SourceFolder> = when (source.kind) {
        SourceKind.XTREAM -> xtreamFolders.get(source.id) { liveFolders(source) }
        SourceKind.M3U -> playlist(source).list.folders
        SourceKind.APP -> emptyList()
    }

    private suspend fun liveFolders(source: SourceConfig): List<SourceFolder> =
        xtreamClient(source).liveCategories().map { SourceFolder(it.id, it.name) }

    /**
     * Whether a list needs every channel the source has: favorites can be
     * in any folder, and channels can be moved into a folder from others.
     */
    fun needsWholeList(source: SourceConfig, content: ChannelListContent): Boolean = when (content) {
        ChannelListContent.Favorites -> true
        is ChannelListContent.Folder -> edits(source).channelFolders.containsValue(content.folder.id)
    }

    /** The channels a list needs, if they're here. */
    fun cachedChannels(source: SourceConfig, content: ChannelListContent): LoadedChannels? = cachedSourceChannels(source, content)?.let(::filtered)

    private fun cachedSourceChannels(source: SourceConfig, content: ChannelListContent): LoadedChannels? =
        if (source.kind == SourceKind.XTREAM && content is ChannelListContent.Folder && !needsWholeList(source, content)) {
            cachedXtreamFolder(source, content.folder.id)
        } else {
            cachedSourceWholeList(source)
        }

    /**
     * The channels a list needs, as the source gives them, for the person's
     * edits to apply to: a folder's own, or every channel the source has
     * when the list [needsWholeList].
     */
    suspend fun channels(source: SourceConfig, content: ChannelListContent): LoadedChannels = filteredInBackground(
        if (source.kind == SourceKind.XTREAM && content is ChannelListContent.Folder && !needsWholeList(source, content)) {
            xtreamFolder(source, content.folder.id)
        } else {
            sourceWholeList(source)
        },
    )

    /** The newest list here that has a folder's channels: the folder's own, or the source's whole one. */
    private fun cachedXtreamFolder(source: SourceConfig, folderId: String): LoadedChannels? {
        val key = source.id to folderId
        val own = xtreamFolderLists.cameAt(key)
        val whole = xtreamLists.cameAt(source.id)
        return if (whole != null && (own == null || whole > own)) xtreamLists.cached(source.id) else xtreamFolderLists.cached(key)
    }

    /** One Xtream folder's channels. It isn't asked for when the whole list just came. */
    private suspend fun xtreamFolder(source: SourceConfig, folderId: String): LoadedChannels {
        if (xtreamLists.isFresh(source.id)) cachedXtreamFolder(source, folderId)?.let { return it }
        val own = xtreamFolderLists.get(source.id to folderId) {
            coroutineScope {
                val folders = async { sourceFolders(source) }
                val streams = xtreamClient(source).liveStreams(folderId)
                loadedXtream(folders.await(), streams, folderId)
            }
        }
        return cachedXtreamFolder(source, folderId) ?: own
    }

    /**
     * Every channel a source has. An Xtream source gives them as one big
     * answer, so lists of one folder ask for that folder alone.
     */
    suspend fun wholeList(source: SourceConfig): LoadedChannels = filteredInBackground(sourceWholeList(source))

    private suspend fun sourceWholeList(source: SourceConfig): LoadedChannels = when (source.kind) {
        SourceKind.XTREAM -> xtreamLists.get(source.id) {
            coroutineScope {
                val folders = async {
                    // The folders from last time could leave out the ones that new channels are in.
                    sourceFolders(source).takeIf { xtreamFolders.isFresh(source.id) } ?: liveFolders(source)
                }
                val streams = xtreamClient(source).liveStreams()
                loadedXtream(folders.await(), streams, null)
            }
        }
        SourceKind.M3U -> playlist(source)
        SourceKind.APP -> LoadedChannels.EMPTY
    }

    /** Kept [streams] as the list they were: all of a source's, or a folder's. Null when the source is gone, or its folders can't be had. */
    private suspend fun xtreamList(sourceId: String, streams: List<XtreamLiveStream>, folderId: String?): LoadedChannels? {
        val source = savedSource(sourceId) ?: return null
        val folders = orNull { sourceFolders(source) } ?: return null
        return loadedXtream(folders, streams, folderId)
    }

    private suspend fun loadedXtream(folders: List<SourceFolder>, streams: List<XtreamLiveStream>, folderId: String?): LoadedChannels =
        withContext(Dispatchers.Default) { LoadedChannels.of(folders, streams, folderId).also(::filtered) }

    /** Every channel a source has, if they're here. */
    fun cachedWholeList(source: SourceConfig): LoadedChannels? = cachedSourceWholeList(source)?.let(::filtered)

    private fun cachedSourceWholeList(source: SourceConfig): LoadedChannels? = when (source.kind) {
        SourceKind.XTREAM -> xtreamLists.cached(source.id)
        SourceKind.M3U -> playlists.cached(source.id)
        SourceKind.APP -> LoadedChannels.EMPTY
    }

    /** What a source's whole list being loaded again right now turns out to be. Null when it isn't, or when nothing changed. */
    private suspend fun reloadedList(source: SourceConfig): LoadedChannels? = when (source.kind) {
        SourceKind.XTREAM -> xtreamLists.replacement(source.id)
        SourceKind.M3U -> playlists.replacement(source.id)
        SourceKind.APP -> null
    }?.let { filteredInBackground(it) }

    /**
     * The first thing [find] gives, looking through every channel of each source in priority order.
     * What's here can be from last time, so when that has nothing, the lists being loaded again are
     * looked through too. A source that can't be reached is passed over.
     */
    private suspend fun <T : Any> findInSources(among: List<SourceConfig>, find: suspend (SourceConfig, LoadedChannels) -> T?): T? {
        val inOrder = among.sortedBy { it.priority }
        return inOrder.firstNotNullOfOrNull { source -> orNull { wholeList(source) }?.let { find(source, it) } }
            ?: inOrder.firstNotNullOfOrNull { source -> reloadedList(source)?.let { find(source, it) } }
    }

    /** A channel out of [list] with the person's edits, to play. */
    private fun playable(source: SourceConfig, list: LoadedChannels, channel: LiveChannel): Pair<SourceConfig, LiveChannel> {
        val edited = EditedChannelList(list.list, edits(source)).channel(channel.id)
        return source to (edited?.let { channel.withEdits(it) } ?: channel)
    }

    /** Resolves a bridge [ChannelMatch] to a playable `(source, channel)` on this TV, loading matching sources if needed. */
    suspend fun resolveMatch(match: ChannelMatch): Pair<SourceConfig, LiveChannel>? = resolveFirst(listOf(match))

    /** The first of [matches] that this TV has a channel for ([resolveMatch]). */
    suspend fun resolveFirst(matches: List<ChannelMatch>): Pair<SourceConfig, LiveChannel>? = resolveMatches(matches, most = 1).firstOrNull()

    /**
     * The first [most] of [matches] that this TV has channels for ([resolveMatch]), in their order.
     * One that isn't in what's here doesn't hold up the others: the lists that are being loaded
     * again are only waited for when there's nothing to play without them.
     */
    suspend fun resolveMatches(matches: List<ChannelMatch>, most: Int = Int.MAX_VALUE): List<Pair<SourceConfig, LiveChannel>> {
        suspend fun findIn(listOf: suspend (SourceConfig) -> LoadedChannels?): List<Pair<SourceConfig, LiveChannel>> {
            val lists = HashMap<String, LoadedChannels?>()
            val found = ArrayList<Pair<SourceConfig, LiveChannel>>()
            for (match in matches) {
                if (found.size == most) break
                for (source in sources.filter { FantasyGuide.sourceMatches(match.sourceId, it.kind, it.id) }.sortedBy { it.priority }) {
                    if (source.id !in lists) lists[source.id] = listOf(source)
                    val list = lists[source.id] ?: continue
                    val channel = withContext(Dispatchers.Default) { list.findMatch(match) } ?: continue
                    found += playable(source, list, channel)
                    break
                }
            }
            return found
        }
        return findIn { orNull { wholeList(it) } }.ifEmpty { findIn(::reloadedList) }
    }

    /**
     * Each game's channels on this TV's own sources, by [com.buddyhug.couchside.core.sports.SportsRow.key],
     * for the Sports tab. Kept here so the tab has them at once when it opens again. A game found
     * only on sources the profile watching now hides isn't in it.
     */
    val sportsChannels: Map<String, List<ChannelMatch>> by derivedStateOf {
        val found = foundSportsChannels
        val shown = sources.mapTo(HashSet()) { it.id }
        if (found.values.all { matches -> matches.all { it.sourceId in shown } }) {
            found
        } else {
            found.mapValues { (_, matches) -> matches.filter { it.sourceId in shown } }.filterValues { it.isNotEmpty() }
        }
    }
    private var foundSportsChannels: Map<String, List<ChannelMatch>> by mutableStateOf(emptyMap())

    /** Each loaded list as [SportsChannels] reads it, kept while the list is. */
    private val sportsIndexes = java.util.WeakHashMap<LoadedChannels, SportsChannelIndex>()

    /**
     * Works out [games]' channels into [sportsChannels]: first from the channels' names, which is
     * quick, then with what the guide lists. An M3U source's whole guide is looked through; an
     * Xtream source is asked about the few channels most likely to have a game. A source that
     * doesn't load is left out until the next call: false when that happened.
     */
    suspend fun findSportsChannels(games: List<SportsGame>): Boolean {
        if (games.all { it.isDone }) return true
        val keys = games.map { "${it.league}:${it.id}" }.toSet()
        val playable = sources.filter { it.kind != SourceKind.APP }.sortedBy { it.priority }
        val loaded = playable.mapNotNull { source ->
            val list = orNull { wholeList(source) } ?: return@mapNotNull null
            Triple(source, list, sportsIndex(source, list))
        }
        suspend fun publish(from: List<SportsSource>) {
            val found = withContext(Dispatchers.Default) { SportsChannels.find(games, from) }
            foundSportsChannels = foundSportsChannels - keys + found
        }
        // A game that already has channels keeps them until the guide has been read too.
        if (keys.none { it in sportsChannels }) publish(loaded.map { SportsSource(it.third) })
        publish(loaded.map { (source, list, index) -> SportsSource(index, sportsListings(source, list, index, games)) })
        return loaded.size == playable.size
    }

    private suspend fun sportsIndex(source: SourceConfig, list: LoadedChannels): SportsChannelIndex {
        synchronized(sportsIndexes) { sportsIndexes[list] }?.let { return it }
        return withContext(Dispatchers.Default) {
            val folders = list.list.folders.associate { it.id to it.name }
            SportsChannelIndex(source.id, list.list.channels.map { SportsChannel(it.id, it.name, it.number, folders[it.folderId]) })
                .also { synchronized(sportsIndexes) { sportsIndexes[list] = it } }
        }
    }

    private suspend fun sportsListings(source: SourceConfig, list: LoadedChannels, index: SportsChannelIndex, games: List<SportsGame>): List<SportsListing> {
        if (source.kind == SourceKind.M3U) {
            val guide = fullGuide(source) ?: return emptyList()
            return withContext(Dispatchers.Default) {
                val byGuideId = HashMap<String, MutableList<String>>()
                for (c in list.list.channels) {
                    val m3u = (list.channel(c.id)?.origin as? LiveChannel.Origin.M3U)?.channel ?: continue
                    guide.channelId(m3u)?.let { byGuideId.getOrPut(it) { ArrayList(1) } += c.id }
                }
                byGuideId.map { (id, channels) -> SportsListing(channels, guide.programs(id)) }
            }
        }
        val worth = withContext(Dispatchers.Default) { SportsChannels.worthListing(games, index, Instant.now()) }
        return coroutineScope {
            worth.mapNotNull { list.channel(it) }.map { channel ->
                async {
                    try {
                        SportsListing(listOf(channel.id), guide(channel, source).programs)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** Finds the highest-priority NFL RedZone channel across this TV's playable sources. */
    suspend fun resolveRedZone(): Pair<SourceConfig, LiveChannel>? =
        findInSources(sources.filter { it.kind != SourceKind.APP }) { source, list ->
            list.findRedZone()?.let { playable(source, list, it) }
        }

    /**
     * An Xtream source's account as its server tells it now, for whether a
     * stream is free. Null for other sources, or when the server doesn't
     * answer within a couple of seconds: then nothing waits on it.
     */
    suspend fun liveAccount(source: SourceConfig): XtreamAccount? {
        if (source.kind != SourceKind.XTREAM || source.xtream == null) return null
        return try {
            withTimeoutOrNull(ACCOUNT_CHECK_MS) { xtreamClient(source).account() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Whether there's a source besides [current] that could carry its channels. */
    fun hasOtherSource(current: SourceConfig): Boolean = sources.any { it.id != current.id && it.kind != SourceKind.APP }

    /**
     * The same channel as [channel] on another of this TV's sources, in
     * priority order, skipping sources whose own streams are all in use: for
     * when [current]'s are. Matched by guide id, then by name without
     * country and quality tags (ProviderCapacity.nameKey).
     */
    suspend fun sameChannelElsewhere(current: SourceConfig, channel: LiveChannel): Pair<SourceConfig, LiveChannel>? {
        val guideId = (channel.origin as? LiveChannel.Origin.M3U)?.channel?.guideId
            ?: (channel.origin as? LiveChannel.Origin.Xtream)?.stream?.epgChannelId
        return findInSources(sources.filter { it.id != current.id && it.kind != SourceKind.APP }) { source, loaded ->
            // Tidies the name of every channel the source has, so not on the main thread.
            val found = withContext(Dispatchers.Default) {
                ProviderCapacity.sameChannel(
                    channel.sourceName,
                    guideId,
                    loaded.list.channels.asSequence().mapNotNull { loaded.channel(it.id) },
                    candidateName = { it.sourceName },
                    candidateGuideId = {
                        (it.origin as? LiveChannel.Origin.M3U)?.channel?.guideId
                            ?: (it.origin as? LiveChannel.Origin.Xtream)?.stream?.epgChannelId
                    },
                )
            } ?: return@findInSources null
            val account = liveAccount(source)
            if (account != null && ProviderCapacity.isFull(account)) null else playable(source, loaded, found)
        }
    }

    /**
     * Starts loading every source's whole list, such as while a search is
     * being typed, so it's there to look through. A load that fails is
     * tried again when it's asked for.
     */
    fun prefetchWholeLists() {
        for (source in searchSources) scope.launch { orNull { wholeList(source) } }
    }

    /**
     * An M3U source's whole XMLTV guide, for picking a channel's guide by
     * hand. Null when the source has none, or while it hasn't loaded.
     */
    suspend fun fullGuide(source: SourceConfig): XMLTVGuide? = xmltvGuide(source)?.value()

    /**
     * What's on a channel: from the guide picked for it by hand, if one
     * was, or else its own. Xtream guides are remembered while they're
     * fresh and fetched a few channels at a time; an M3U source's guide is
     * one download for all its channels. Throws when the caller is
     * cancelled, or when the source has no login or no guide.
     */
    suspend fun guide(channel: LiveChannel, source: SourceConfig): ChannelGuide {
        val origin = channel.origin
        when (val choice = channel.guide) {
            GuideChoice.NoGuide -> return ChannelGuide(emptyList(), Instant.now().plus(Duration.ofHours(1)))
            is GuideChoice.Channel -> if (origin is LiveChannel.Origin.Xtream) {
                choice.id.toIntOrNull()?.let { return xtreamGuide(source, it) }
            }
            is GuideChoice.GuideChannel -> if (origin is LiveChannel.Origin.M3U) {
                return m3uGuide(source) { it.programs(choice.id) }
            }
            null -> {}
        }
        return when (origin) {
            is LiveChannel.Origin.Xtream -> xtreamGuide(source, origin.stream.id)
            is LiveChannel.Origin.M3U -> m3uGuide(source) { it.programs(origin.channel) }
        }
    }

    /** An Xtream stream's guide, by its stream id. */
    private suspend fun xtreamGuide(source: SourceConfig, streamId: Int): ChannelGuide {
        val client = xtreamClient(source)
        // Twelve programs, not the four now and next need: the guide grid shows hours ahead.
        return guides.guide(GuideKey(source.id, streamId)) { client.shortEpg(streamId, limit = 12) }
    }

    /** Programs from an M3U source's shared guide. */
    private suspend fun m3uGuide(source: SourceConfig, programs: (XMLTVGuide) -> List<GuideProgram>): ChannelGuide {
        val shared = xmltvGuide(source) ?: throw M3UException.NoGuide
        val guide = shared.value()
        currentCoroutineContext().ensureActive()
        // The shared guide reloads by itself every two hours. Ask it again
        // in half an hour, or in five minutes if it hasn't loaded yet.
        val again = Instant.now().plus(Duration.ofMinutes(if (guide == null) 5 else 30))
        return ChannelGuide(guide?.let(programs) ?: emptyList(), again)
    }

    /**
     * A song is on: the sources' lists aren't asked for again until [stopSinging], and the biggest go from
     * memory. With a video and a mic the Shield has little to spare, and the pages read them back in a moment.
     */
    fun startSinging() {
        reloads.hold()
        vod.forgetWholes()
        pages.clear()
    }

    fun stopSinging() = reloads.release()

    /** Clears cached EPG, channel lists, and VOD/series metadata, here and on the Shield, so fresh data is loaded. */
    fun clearCaches() {
        vod.clear()
        pages.clear()
        xmltvGuides.clear()
        guideFiles.values.forEach { it.first.delete() }
        guideFiles.clear()
        xtreamFolders.forget { true }
        xtreamFolderLists.forget { true }
        xtreamLists.forget { true }
        playlists.forget { true }
        shelves.clear()
    }

    fun vodStreamUrl(source: SourceConfig, vodId: Int, extension: String?): String? =
        source.xtream?.vodStreamUrl(vodId, extension)

    fun seriesEpisodeUrl(source: SourceConfig, episodeId: String, extension: String?): String? =
        source.xtream?.seriesEpisodeUrl(episodeId, extension)

    /** Where a channel plays from: [url], or [fallback] (the other format) if that one won't play. They can carry a login: don't log them. */
    class LiveAddress(val url: String, val fallback: String?)

    /**
     * Where to play a channel from, in the format picked in Settings or in the player, unless its
     * source has only been playing in the other one. Null when no address can be made.
     */
    fun liveAddress(channel: LiveChannel, source: SourceConfig): LiveAddress? = when (val origin = channel.origin) {
        is LiveChannel.Origin.Xtream -> {
            val (first, other) = if (trackPreferences.preferHls != formats.isSwapped(source.id)) {
                XtreamStreamFormat.HLS to XtreamStreamFormat.MPEG_TS
            } else {
                XtreamStreamFormat.MPEG_TS to XtreamStreamFormat.HLS
            }
            source.xtream?.liveStreamUrl(origin.stream.id, first)?.let { LiveAddress(it, source.xtream?.liveStreamUrl(origin.stream.id, other)) }
        }
        is LiveChannel.Origin.M3U -> LiveAddress(origin.channel.url, null)
    }

    private val formats = FormatMemory()

    /** One of [source]'s channels started to play, [inFallback] when its address's first format failed. */
    fun formatPlayed(source: SourceConfig, inFallback: Boolean) = formats.played(source.id, inFallback)

    /** Someone picked which format live channels are asked for in first. */
    fun preferHls(on: Boolean) {
        trackPreferences.preferHls = on
        formats.clear()
    }

    /** Where to play a channel from. It can carry a login: don't log it. */
    fun streamUrl(channel: LiveChannel, source: SourceConfig): String? = when (val origin = channel.origin) {
        is LiveChannel.Origin.Xtream ->
            source.xtream?.liveStreamUrl(origin.stream.id, source.liveFormat ?: XtreamStreamFormat.MPEG_TS)
        is LiveChannel.Origin.M3U -> origin.channel.url
    }

    private val nextPriority: Int
        get() = (savedSources.maxOfOrNull { it.priority } ?: -1) + 1

    private fun xtreamClient(source: SourceConfig): XtreamClient =
        XtreamClient(source.xtream ?: throw XtreamException.MissingLogin, http.askingAs(source.player))

    private suspend fun playlist(source: SourceConfig): LoadedChannels = playlists.get(source.id) {
        val address = source.m3u ?: throw M3UException.InvalidPlaylistAddress
        val playlist = M3UClient(address, http.askingAs(source.player)).playlist()
        withContext(Dispatchers.Default) { LoadedChannels.of(playlist).also(::filtered) }
    }

    /** The source's shared guide, made the first time it's needed. Null when the source has no guide address. */
    private fun xmltvGuide(source: SourceConfig): SharedValue<XMLTVGuide>? {
        val address = source.m3u?.takeIf { it.guide != null } ?: return null
        return xmltvGuides.getOrPut(source.id) {
            val client = M3UClient(address, http.askingAs(source.player))
            // Twelve hours of programs from when it loads, reloaded every two hours.
            SharedValue(maxAge = 2.hours, retryAfter = 5.minutes, scope = scope) {
                client.guide(TimeWindow.starting(Instant.now(), 12.hours))
            }
        }
    }

    /**
     * Writes the sources, then shows them. It finishes even when the caller
     * gives up halfway, so the file and the screen never disagree.
     */
    private suspend fun save(updated: List<SourceConfig>) = withContext(NonCancellable) {
        try {
            withContext(Dispatchers.IO) { store.save(updated) }
        } catch (e: Exception) {
            val problem = "Couldn't save your sources on this Shield."
            storeProblem = problem
            throw StoreException(problem, e)
        }
        savedSources = updated
        storeProblem = null
    }

    private companion object {
        /** How long before a source is asked again for folders or channels someone looks at. */
        val KEEP_LISTS: Duration = Duration.ofMinutes(10)

        /** Folders' lists kept in memory, the ones opened last. */
        const val MOST_FOLDER_LISTS = 40

        /** How long the player waits for a provider to say how many streams are in use. */
        const val ACCOUNT_CHECK_MS = 2_500L
    }
}

/** Which Xtream channel, in which source, a guide belongs to. */
private data class GuideKey(val source: String, val stream: Int)

/** The saved sources couldn't be written. The message is for the person at the TV. */
class StoreException(message: String, cause: Throwable) : Exception(message, cause)

/** How many Spanish-language titles per kind are looked for in each source, to see which source is the Spanish one. */
private const val SPANISH_SCAN = 200

/** The bridge's answer to a request in plain words: the titles it suggests, or why there are none. */
class AskAnswer(val titles: AskedTitles?, val problem: String?)

/** What asking for [text] found in the library: [items], of the titles [suggested]. [problem] says what went wrong. */
class AskFound(val text: String, val items: List<PosterItem> = emptyList(), val suggested: List<String> = emptyList(), val problem: String? = null)
