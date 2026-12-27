package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import android.os.SystemClock

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.buddyhug.couchside.core.channels.SourceChannel
import com.buddyhug.couchside.core.vod.FoundCollection
import com.buddyhug.couchside.core.xtream.XtreamSeries
import com.buddyhug.couchside.core.xtream.XtreamVodStream
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.AskFound
import com.buddyhug.couchside.model.PosterItem
import com.buddyhug.couchside.model.VodKind
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.LiveChannel
import java.time.Instant
import okhttp3.OkHttpClient

/** A place in the app. Back goes to the one before. */
sealed interface Screen {
    /** Live TV and Sources, or the welcome screen while there are no sources. */
    data object Home : Screen

    class AddXtream(val form: XtreamForm = XtreamForm()) : Screen

    class AddM3U(val form: M3UForm = M3UForm()) : Screen

    class SourceDetail(val sourceId: String) : Screen

    /** A folder's channels, or a source's favorites, to watch. */
    class Channels(val sourceId: String, val content: ChannelListContent) : Screen {
        /** The channel to focus when the list shows: the one played last, or the one that had focus. */
        val focusKey: MutableState<String?> = mutableStateOf(null)
    }

    /** The same channels in the guide grid, with what's on over the next hours. */
    class Guide(
        val sourceId: String,
        val content: ChannelListContent,
        val startAll: Boolean = false,
        /** Opened by sliding onto Guide in the top bar: focus stays on the bar until Down. */
        val barFirst: Boolean = false,
    ) : Screen {
        /** The focused channel: the one played last, or the one that had focus. */
        val focusKey: MutableState<String?> = mutableStateOf(null)

        /** The moment the focus is at. Null means now. */
        val focusTime: MutableState<Instant?> = mutableStateOf(null)

        /** Where the visible part of the timeline starts. Null means the grid's start. */
        val viewStart: MutableState<Instant?> = mutableStateOf(null)
    }

    /** A source's folders, to show, hide, rename and put in order. */
    class SourceEditor(val sourceId: String) : Screen

    /** A folder's channels, or a source's favorites, to show, hide and put in order. */
    class FolderEditor(val sourceId: String, val content: ChannelListContent) : Screen

    /** One channel's edits. */
    class ChannelEditor(val sourceId: String, val channel: SourceChannel) : Screen

    /** The folder a channel shows in. */
    class FolderPicker(val sourceId: String, val channel: SourceChannel) : Screen

    /** The guide shown for a channel. */
    class GuidePicker(val sourceId: String, val channel: SourceChannel) : Screen {
        /** What's typed to find a guide in a long list. */
        val search: MutableState<String> = mutableStateOf("")
    }

    /** Channels and folders found by name or number, in every source. */
    class Search : Screen {
        // Optional observation of the real guide search, without exporting titles or queries.
        internal var onPrograms: ((Int) -> Unit)? = null

        /** What was typed to find. */
        val query: MutableState<String> = mutableStateOf("")

        /** The row to focus when the results show: the channel played last, or the one that had focus. */
        val focusKey: MutableState<String?> = mutableStateOf(SEARCH_FIELD)

        /** The last results, to show at once when the screen shows again. */
        internal val results: MutableState<SearchResults?> = mutableStateOf(null)

        /** What AI search found last, so coming back to the screen doesn't ask again. */
        internal val asked: MutableState<AskFound?> = mutableStateOf(null)
    }

    /**
     * Plays [channels] from [index]. Up and down move through them; [onChannel] hears each one.
     * [multiview]: opens straight into the Live Multiview (two side by side, more in the grid) with the first channels as its tiles,
     * as the Sports tab does for the games picked on it.
     */
    class Player(
        val sourceId: String,
        val channels: List<LiveChannel>,
        val index: Int,
        val onChannel: (String) -> Unit,
        val multiview: Boolean = false,
    ) : Screen {
        internal var selectedAt = SystemClock.elapsedRealtime()
    }

    /** A channel's past shows, from its source's archive. */
    class Catchup(val sourceId: String, val channel: LiveChannel) : Screen

    class EnterText(val entry: TextEntry) : Screen

    /** Pairing this TV with the fantasy bridge. */
    data object Pair : Screen

    /** The leagues to follow. */
    data object Leagues : Screen

    /** One category of settings. */
    class Settings(val category: SettingsCategory) : Screen

    /** NFL 32-team color theme picker. */
    data object NflThemes : Screen

    /** Who's watching: the profiles to pick from, add, rename and delete. */
    data object Profiles : Screen

    /** Which tabs the profile watching now shows, and the pages it added. */
    data object TabsEditor : Screen

    /** Which sources a profile shows. */
    data class ProfileSources(val profileId: String) : Screen

    /** A headline from the Colombia page. */
    data class Story(val item: com.buddyhug.couchside.core.sports.TeamFeed.Item) : Screen

    /** The teams on the banners of the page in [slot]. */
    data class BannerTeams(val slot: Int) : Screen

    /** A league's teams, to put on those banners. */
    data class PickTeam(val slot: Int, val league: String, val name: String) : Screen

    /** The page for saving and restoring a backup. */
    data object Backup : Screen

    /** Commissioner's Room league updates. */
    data object CommissionerRoom : Screen

    /** The songs folder on the bridge's PC, to put a song in the karaoke queue. */
    class KaraokeSongs(
        /** A queued song a guest only typed: the song picked here takes its place, for [finderFor]. */
        val replaces: String? = null,
        val finderFor: String = "",
        query: String = "",
    ) : Screen {
        /** The search. Kept here because the box it's typed in covers the screen, which forgets its own state. */
        val query: MutableState<String> = mutableStateOf(query)

        /** The search was typed for YouTube, which is asked once the screen is back. */
        val forYouTube: MutableState<Boolean> = mutableStateOf(false)
    }

    /** The owner's Spotify playlists, to take a song's name from. [onPick] gets what to search for. */
    class KaraokeSpotify(val onPick: (String) -> Unit) : Screen

    /** One playlist's songs. [onPick] gets what to search for. */
    class KaraokeSpotifySongs(val id: String, val name: String, val onPick: (String) -> Unit) : Screen

    /** A songs-folder song playing full screen with its timed words. */
    class KaraokeStage(
        val songId: String,
        val title: String,
        val artist: String,
        val singerName: String,
        /** Who else sings, on the second mic. */
        val partner: String? = null,
        /** Just the lyrics: no notes and no score. */
        val casual: Boolean = false,
    ) : Screen

    /** Who sings a duet with [singer]. [names] are the people it could be; [onPick] gets the one picked. */
    class KaraokePartner(val singer: String, names: List<String>, val onPick: (String) -> Unit) : Screen {
        /** Grows with a name typed in, which covers the screen. */
        val names: MutableState<List<String>> = mutableStateOf(names)
    }

    /** The karaoke scoreboards: each profile's, and everyone's. */
    data object KaraokeScores : Screen

    /** Finds how far behind the TV's speakers are. */
    data object KaraokeDelay : Screen

    /** A karaoke video in YouTube's own player, with the singer and a party score beside it. */
    class KaraokeVideo(
        val videoId: String,
        val title: String,
        val channel: String,
        val singerName: String,
        val partner: String? = null,
        /** No score. */
        val casual: Boolean = false,
    ) : Screen

    /** Every movie or show in a category, as a grid of posters, with the other categories over it. */
    class Browse(val sourceId: String, val kind: VodKind, categoryId: String) : Screen {
        val categoryId: MutableState<String> = mutableStateOf(categoryId)
    }

    /** All of a row's titles, as a grid of posters: what See all opens for a row that isn't one category. */
    class Posters(
        val title: String,
        val posters: List<PosterItem>,
        /** A line beside the title, such as whose list it is. */
        val note: String? = null,
    ) : Screen

    /** Every movie series a source has, as a grid. */
    class Collections(val sourceId: String, val found: List<FoundCollection<PosterItem>>) : Screen

    /** A movie series: the source's movies of it in the order they came out, and what's missing. */
    class Collection(val sourceId: String, val found: FoundCollection<PosterItem>) : Screen

    /** A movie: what it's about, its cast, and Play. */
    class MovieDetail(val sourceId: String, val movie: XtreamVodStream) : Screen

    /** A show, with its seasons and episodes. */
    class SeriesDetail(val sourceId: String, val series: XtreamSeries) : Screen

    /** Actor profile & filmography screen. */
    class Actor(
        val name: String,
        val photoUrl: String? = null,
        val tvmazeId: Int? = null,
    ) : Screen

    /** An upcoming episode queued for Up-Next autoplay in [VodPlayer]. */
    data class VodEpisode(
        val id: String,
        val title: String,
        val url: String,
        val extension: String? = null,
    )

    /** VOD Movie / Episode player with seek, pause, and Continue Watching. */
    class VodPlayer(
        val sourceId: String,
        val progressKey: String,
        val kind: String,
        val itemId: String,
        val title: String,
        val subtitle: String? = null,
        val imageUrl: String? = null,
        val extension: String? = null,
        val streamUrl: String,
        val startPositionMs: Long = 0L,
        val nextEpisodeTitle: String? = null,
        val nextEpisodeUrl: String? = null,
        val nextEpisodeId: String? = null,
        val nextEpisodeExt: String? = null,
        val upNextQueue: List<VodEpisode> = emptyList(),
        val cast: String? = null,
        val director: String? = null,
        /** Set for an instant replay: how long to watch from [startPositionMs] before going back. */
        val replayClipMs: Long? = null,
        /** The live channel to keep in a corner window during a replay, when the viewer turned that on. */
        val replayLive: Tuned? = null,
        internal var selectedAt: Long = SystemClock.elapsedRealtime(),
    ) : Screen
}

/** The screens open now, the last one showing. Each keeps its saved state until it closes. */
class Navigator(private val states: SaveableStateHolder) {
    class Entry(val id: Int, val screen: Screen)

    private var nextId = 0
    private val entries = mutableStateListOf(Entry(nextId++, Screen.Home))

    val current: Entry get() = entries.last()
    val canGoBack: Boolean get() = entries.size > 1

    fun push(screen: Screen) {
        // Returning from a Guide opened by a player must not leave the old channel under it.
        if (screen is Screen.Player && current.screen is Screen.Guide && previous is Screen.Player) {
            states.removeState(entries.removeAt(entries.lastIndex - 1).id)
        }
        entries += Entry(nextId++, screen)
    }

    private val previous: Screen? get() = entries.getOrNull(entries.lastIndex - 1)?.screen

    fun guideFromPlayer(sourceId: String) {
        // Reuse the open grid and its position when alternating between it and the picture.
        if ((previous as? Screen.Guide)?.sourceId == sourceId) pop()
        else push(Screen.Guide(sourceId, ChannelListContent.Favorites, startAll = true))
    }

    fun pop() {
        if (canGoBack) states.removeState(entries.removeAt(entries.lastIndex).id)
    }

    /** Back to the tabs. */
    fun popToRoot() {
        while (canGoBack) pop()
    }

    /** The tab [openTab] asked for, until [takeTab]. The tabs watch it, since they may be on screen already. */
    var tabToOpen: HomeTab? by mutableStateOf(null)
        private set

    /** Back to the tabs, with [tab] open. */
    fun openTab(tab: HomeTab) {
        tabToOpen = tab
        popToRoot()
    }

    /** The tab [openTab] asked for, once. */
    fun takeTab(): HomeTab? = tabToOpen.also { tabToOpen = null }
}

@Composable
fun CouchsideApp(
    model: AppModel,
    fantasy: FantasyModel?,
    http: OkHttpClient,
    initialize: ((Navigator) -> Unit)? = null,
) {
    val states = rememberSaveableStateHolder()
    val navigator = remember(states) { Navigator(states).also { initialize?.invoke(it) } }
    val activity = LocalContext.current as? Activity
    var confirmExitApp by remember { mutableStateOf(false) }

    // TMDB's Spanish-language titles come through the bridge.
    if (!IPTV_ONLY && fantasy != null) {
        SideEffect {
            model.spanishSource = { tv -> fantasy.spanishTitles(tv) }
            model.collectionsSource = { fantasy.movieCollections() }
            model.askSource = { text -> fantasy.askTitles(text) }
            model.themes.source = { spanish -> fantasy.vodThemes(spanish) }
            model.spanishRealitySource = { fantasy.spanishTitles(tv = true, reality = true) }
            model.teamGamesSource = { team, kind, id -> fantasy.teamGames(team, kind, id) }
            model.teamFeedSource = { about -> fantasy.teamFeed(about) }
            model.teamListSource = { league -> fantasy.teamList(league) }
        }
    }
    LaunchedEffect(model.sources, model.wantsSpanish, model.profiles.active.spanishSourceId) { if (model.wantsSpanish) model.findSpanishHome() }
    val background = rememberBackgroundPlayer(model, http)
    val watching = remember { WatchingNow() }
    // Play goes back to what this viewer watched, not the one before: their movie would land in this one's Continue watching.
    // A source turned off or removed stops playing, in the small window too, and Play doesn't go back to it.
    LaunchedEffect(model.sources) {
        if (background.tuned?.let { model.source(it.source.id) == null } == true) background.stop()
        if (listOfNotNull(watching.live?.sourceId, watching.vod?.sourceId).any { model.source(it) == null }) watching.forget()
    }
    val profileId = model.profiles.activeId
    val lastProfile = remember { arrayOf(profileId) }
    LaunchedEffect(profileId) {
        if (lastProfile[0] != profileId) {
            lastProfile[0] = profileId
            background.stop()
            watching.forget()
        }
    }

    val voice = LocalVoiceInput.current
    voice.incoming?.let { words ->
        LaunchedEffect(words) {
            voice.incoming = null
            navigator.popToRoot()
            openSearchFor(navigator, model, words)
        }
    }

    BackHandler(enabled = navigator.canGoBack) { navigator.pop() }
    BackHandler(enabled = !navigator.canGoBack) { confirmExitApp = true }

    val entry = navigator.current
    // Play (or Play/Pause) goes back to what was being watched, from any screen but a player, a text box,
    // or "Who's watching?". The activity hands the key over before any screen sees it.
    val resumable = !isPlayerScreen(entry.screen) && entry.screen !is Screen.KaraokeStage && entry.screen !is Screen.KaraokeVideo && entry.screen != Screen.KaraokeDelay && entry.screen !is Screen.EnterText &&
        !(entry.screen == Screen.Home && !model.profileChosen) && !confirmExitApp
    val canReturn = resumable && entry.screen != Screen.Profiles && model.profileChosen
    val liveReturn: (() -> Unit)? = if (canReturn && watching.returnTarget(model, background.tuned) != null) {
        {
            if (navigator.current === entry && model.profiles.activeId == profileId) {
                watching.returnTarget(model, background.tuned)?.let { navigator.push(it.again()) }
            }
        }
    } else null
    val resume: (() -> Unit)? = if (liveReturn != null && (background.tuned != null || !watching.lastIsVod)) {
        liveReturn
    } else if (canReturn && watching.resume() is Screen.VodPlayer) {
        { if (navigator.current === entry) watching.resume()?.let { navigator.push(it.again()) } }
    } else {
        null
    }
    val playKey = LocalPlayKeyHook.current
    // A short Back still belongs to the current screen. Long Back never resumes VOD.
    SideEffect {
        playKey?.returnLive = liveReturn
        playKey?.resume = resume
        playKey?.background = background
    }
    DisposableEffect(playKey) {
        onDispose {
            playKey?.returnLive = null
            playKey?.resume = null
            playKey?.background = null
        }
    }
    // Black behind video, and the color wash behind everything else.
    val playing = entry.screen is Screen.Player || entry.screen is Screen.VodPlayer
    Box(
        Modifier
            .fillMaxSize()
            .then(if (playing) Modifier.background(Color.Black) else Modifier.colorWash()),
    ) {
        key(entry.id) {
            states.SaveableStateProvider(entry.id) {
                CompositionLocalProvider(
                    LocalPosterTitles provides model.posterTitles,
                    LocalBackground provides background,
                    LocalWatching provides watching,
                    LocalResumeWatching provides resume,
                    LocalReturnLive provides liveReturn,
                ) {
                    ScreenContent(entry.screen, model, fantasy, http, navigator)
                }
            }
        }
        BackgroundHost(model, background, watching, entry.screen, liveReturn)
        UpdateStatusPill(model, hidden = playing || entry.screen is Screen.KaraokeStage || entry.screen is Screen.KaraokeVideo)
        ReminderWatch(model) { source, channel ->
            navigator.popToRoot()
            navigator.push(Screen.Player(source.id, listOf(channel), 0, onChannel = {}))
        }
        if (!IPTV_ONLY && fantasy != null) {
            // Outside the player (it has its own toast) and not while typing or editing.
            val quiet = when (entry.screen) {
                is Screen.Player, is Screen.VodPlayer, is Screen.KaraokeStage, is Screen.KaraokeVideo, Screen.KaraokeDelay, is Screen.EnterText, is Screen.AddXtream, is Screen.AddM3U,
                is Screen.SourceEditor, is Screen.FolderEditor, is Screen.ChannelEditor, is Screen.FolderPicker,
                is Screen.GuidePicker, Screen.Pair, Screen.Profiles -> true
                // "Who's watching?" at start-up.
                Screen.Home -> !model.profileChosen
                else -> false
            }
            var scoreCardUp by remember { mutableStateOf(false) }
            var redZoneCardUp by remember { mutableStateOf(false) }
            RedZoneWatch(model, fantasy, active = !quiet && !confirmExitApp, giveWay = scoreCardUp, onShowing = { redZoneCardUp = it }) { source, channel ->
                navigator.popToRoot()
                navigator.push(Screen.Player(source.id, listOf(channel), 0, onChannel = {}))
            }
            PairRequestWatch(fantasy)
            ScoreReplayWatch(model, fantasy, active = !quiet && !confirmExitApp, onShowing = { scoreCardUp = it }) { navigator.push(it) }
            StarterOutCard(fantasy, active = !quiet && !confirmExitApp && !scoreCardUp && !redZoneCardUp) {
                navigator.openTab(HomeTab.FANTASY)
            }
        }
        SleepTimerWatch(model) {
            confirmExitApp = false
            navigator.popToRoot()
            // Nothing goes on in the small window or a preview either.
            watching.forget()
            background.dismissPip()
        }
        if (confirmExitApp) {
            ActionMenu(
                title = "Exit Couchside?",
                actions = listOf(
                    MenuAction("Stay in Couchside") { confirmExitApp = false },
                    MenuAction("Exit app") {
                        confirmExitApp = false
                        activity?.finish()
                    },
                ),
                onDismiss = { confirmExitApp = false },
                focused = 0,
            )
        }
    }
}

@Composable
private fun ScreenContent(screen: Screen, model: AppModel, fantasy: FantasyModel?, http: OkHttpClient, navigator: Navigator) {
    when (screen) {
        Screen.Home ->
            if (!model.profileChosen) {
                ProfilesScreen(model, navigator, onDone = {})
            } else if (model.savedSources.isEmpty()) {
                WelcomeScreen(
                    model,
                    onAddXtream = { navigator.push(Screen.AddXtream()) },
                    onAddM3U = { navigator.push(Screen.AddM3U()) },
                )
            } else {
                HomeScreen(model, fantasy, navigator, http)
            }
        is Screen.AddXtream -> AddXtreamScreen(
            screen.form,
            model,
            onEdit = { navigator.push(Screen.EnterText(it)) },
            onAdded = { navigator.popToRoot() },
        )
        is Screen.AddM3U -> AddM3UScreen(
            screen.form,
            model,
            onEdit = { navigator.push(Screen.EnterText(it)) },
            onAdded = { navigator.popToRoot() },
        )
        is Screen.SourceDetail -> SourceDetailScreen(
            screen.sourceId,
            model,
            onEdit = { navigator.push(Screen.SourceEditor(screen.sourceId)) },
            onClose = { navigator.pop() },
        )
        is Screen.Channels -> ChannelListScreen(
            screen,
            model,
            onPlay = { channels, index ->
                navigator.push(
                    Screen.Player(screen.sourceId, channels, index, onChannel = { screen.focusKey.value = it }),
                )
            },
            onEdit = { navigator.push(Screen.ChannelEditor(screen.sourceId, it)) },
            onGuide = { navigator.push(Screen.Guide(screen.sourceId, screen.content)) },
            onClose = { navigator.pop() },
            onCatchup = { navigator.push(Screen.Catchup(screen.sourceId, it)) },
        )
        is Screen.Guide -> GuideScreen(
            screen,
            model,
            fantasy,
            onPlay = navigator::push,
            onSearch = { openSearch(navigator, model) },
            onTab = navigator::openTab,
            onProfile = { navigator.push(Screen.Profiles) },
            onCatchup = { source, channel -> navigator.push(Screen.Catchup(source, channel)) },
            onClose = { navigator.pop() },
        )
        is Screen.Search -> SearchScreen(screen, model, fantasy, navigator)
        is Screen.Player -> PlayerScreen(
            screen,
            model,
            fantasy,
            http,
            onOpenActor = { actor -> navigator.push(Screen.Actor(actor.name, actor.photoUrl, actor.tvmazeId)) },
            onHome = { navigator.popToRoot() },
            onFullGuide = navigator::guideFromPlayer,
            onCatchup = { source, channel -> navigator.push(Screen.Catchup(source, channel)) },
            onReplay = { navigator.push(it) },
            onClose = { navigator.pop() },
        )
        is Screen.Catchup -> CatchupScreen(screen, model, navigator)
        is Screen.EnterText -> TextEntryScreen(screen.entry, onClose = { navigator.pop() })
        is Screen.SourceEditor -> SourceEditorScreen(screen.sourceId, model, navigator)
        is Screen.FolderEditor -> FolderEditorScreen(screen, model, navigator)
        is Screen.ChannelEditor -> ChannelEditorScreen(screen, model, navigator)
        is Screen.FolderPicker -> FolderPickerScreen(screen, model, onClose = { navigator.pop() })
        is Screen.GuidePicker -> GuidePickerScreen(screen, model, navigator)
        Screen.Pair -> if (!IPTV_ONLY && fantasy != null) PairScreen(fantasy, onClose = { navigator.pop() }) else UnavailableScreen(navigator)
        Screen.Leagues -> if (!IPTV_ONLY && fantasy != null) LeaguesScreen(fantasy, onClose = { navigator.pop() }) else UnavailableScreen(navigator)
        is Screen.Settings -> SettingsPageScreen(screen.category, model, fantasy, navigator)
        Screen.NflThemes -> if (!IPTV_ONLY && fantasy != null) NflThemePickerScreen(fantasy, onBack = { navigator.pop() }) else UnavailableScreen(navigator)
        Screen.Profiles -> ProfilesScreen(
            model,
            navigator,
            onDone = {
                navigator.pop()
                // A guide opened for whoever watched before may show a list this profile hasn't.
                if (navigator.current.screen is Screen.Guide) navigator.popToRoot()
            },
        )
        Screen.TabsEditor -> TabsEditorScreen(model, navigator)
        is Screen.Story -> if (!IPTV_ONLY && fantasy != null) StoryScreen(screen.item) else UnavailableScreen(navigator)
        is Screen.BannerTeams -> if (!IPTV_ONLY && fantasy != null) BannerTeamsScreen(screen.slot, model, navigator) else UnavailableScreen(navigator)
        is Screen.PickTeam -> if (!IPTV_ONLY && fantasy != null) PickTeamScreen(screen, model) else UnavailableScreen(navigator)
        is Screen.ProfileSources -> ProfileSourcesScreen(screen.profileId, model, onClose = { navigator.pop() })
        Screen.Backup -> BackupScreen(onClose = { navigator.pop() })
        Screen.CommissionerRoom -> if (!IPTV_ONLY && fantasy != null) CommissionerRoomScreen(fantasy, onBack = { navigator.pop() }) else UnavailableScreen(navigator)
        is Screen.KaraokeSongs -> if (!IPTV_ONLY && fantasy != null) KaraokeSongsScreen(screen, fantasy, model.profiles.active.name, navigator) else UnavailableScreen(navigator)
        is Screen.KaraokeStage -> if (!IPTV_ONLY && fantasy != null) KaraokeStageScreen(screen, model, fantasy, http, onClose = { navigator.pop() }) else UnavailableScreen(navigator)
        is Screen.KaraokePartner -> if (!IPTV_ONLY && fantasy != null) KaraokePartnerScreen(screen, navigator) else UnavailableScreen(navigator)
        Screen.KaraokeScores -> if (!IPTV_ONLY && fantasy != null) KaraokeScoresScreen(model) else UnavailableScreen(navigator)
        Screen.KaraokeDelay -> if (!IPTV_ONLY && fantasy != null) KaraokeDelayScreen(model) else UnavailableScreen(navigator)
        is Screen.KaraokeSpotify -> if (!IPTV_ONLY && fantasy != null) SpotifyPlaylistsScreen(screen, fantasy, navigator) else UnavailableScreen(navigator)
        is Screen.KaraokeSpotifySongs -> if (!IPTV_ONLY && fantasy != null) SpotifySongsScreen(screen, fantasy, navigator) else UnavailableScreen(navigator)
        is Screen.KaraokeVideo -> if (!IPTV_ONLY && fantasy != null) KaraokeVideoScreen(screen, model, fantasy, onClose = { navigator.pop() }) else UnavailableScreen(navigator)
        is Screen.Browse -> BrowseScreen(screen, model, navigator)
        is Screen.Posters -> PostersScreen(screen, navigator)
        is Screen.Collections -> CollectionsScreen(screen, navigator)
        is Screen.Collection -> CollectionScreen(screen, model, navigator)
        is Screen.MovieDetail -> MovieDetailScreen(screen, model, fantasy, navigator)
        is Screen.SeriesDetail -> SeriesDetailScreen(screen, model, fantasy, navigator)
        is Screen.Actor -> ActorScreen(screen, model, navigator)
        is Screen.VodPlayer -> VodPlayerScreen(screen, model, http, navigator, onClose = { navigator.pop() })
    }
}

/** A stale route should return to the last usable screen, never leave a blank TV. */
@Composable
internal fun UnavailableScreen(navigator: Navigator) {
    LaunchedEffect(navigator) { navigator.pop() }
}

/** A fresh copy of a player screen, to open again where it was left. */
private fun Screen.again(): Screen = when (this) {
    is Screen.Player -> Screen.Player(sourceId, channels, index, onChannel)
    is Screen.VodPlayer -> Screen.VodPlayer(
        sourceId, progressKey, kind, itemId, title, subtitle, imageUrl, extension, streamUrl, startPositionMs,
        nextEpisodeTitle, nextEpisodeUrl, nextEpisodeId, nextEpisodeExt, upNextQueue, cast, director, replayClipMs, replayLive,
    )
    else -> this
}
