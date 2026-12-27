package com.buddyhug.couchside.ui

import com.buddyhug.couchside.BuildConfig.IPTV_ONLY
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.VodKind
import com.buddyhug.couchside.model.ChannelListContent
import okhttp3.OkHttpClient

/** Home, Live TV, Movies, Shows, Sports, Fantasy and Settings, as tabs along the top. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(model: AppModel, fantasy: FantasyModel?, navigator: Navigator, http: OkHttpClient) {
    val context = LocalContext.current
    val initialStartup = remember { StartupDestination.load(context) }
    var tab by rememberSaveable {
        mutableStateOf(
            when (initialStartup) {
                StartupDestination.MOVIES -> HomeTab.MOVIES
                StartupDestination.FANTASY -> HomeTab.FANTASY
                StartupDestination.HOME -> HomeTab.HOME
                else -> HomeTab.LIVE_TV
            },
        )
    }
    var startupGuideLaunched by rememberSaveable { mutableStateOf(false) }
    /** A game picked on Home, for the Sports tab to open. */
    var openGame by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = rememberFocusMemory(tab.key)
    // The profile may hide the tab this opened on, or one that was showing when the profile changed.
    LaunchedEffect(model.profiles) {
        if (!model.tabShown(tab.name) && tab != HomeTab.SETTINGS) {
            tab = HomeTab.entries.firstOrNull { model.tabShown(it.name) && it != HomeTab.GUIDE } ?: HomeTab.SETTINGS
            focus.moveTo(tab.key)
        }
    }
    // A tab picked from the guide's top bar, or by the starter-out card.
    fun openAskedTab() {
        navigator.takeTab()?.takeIf { model.tabShown(it.name) }?.let {
            tab = it
            focus.moveTo(it.key)
        }
    }
    remember { openAskedTab() }
    LaunchedEffect(navigator.tabToOpen) { openAskedTab() }

    // Back from a page goes up to its pill in the top bar first; Back from the bar is the app's (exit question).
    // Real focus decides, not the focus memory: a page's first row can share the pill's key.
    val barRequesters = remember { HomeTab.entries.associateWith { FocusRequester() } }
    var contentFocused by remember { mutableStateOf(false) }
    BackHandler(enabled = contentFocused) {
        try {
            barRequesters.getValue(tab).requestFocus()
        } catch (_: IllegalStateException) {
            // The bar isn't laid out yet.
        }
    }

    fun openTopGuide(fromBar: Boolean = false) {
        val src = model.sources.firstOrNull { it.kind != SourceKind.APP } ?: model.sources.firstOrNull()
        if (src == null) {
            tab = HomeTab.SETTINGS
            return
        }
        val firstFolder = model.cachedFolders(src)
            ?.let { EditedChannelList(ChannelList(it), model.edits(src)).shownFolders.firstOrNull() }
        val screen = when {
            model.edits(src).favorites.isNotEmpty() -> Screen.Guide(src.id, ChannelListContent.Favorites, barFirst = fromBar)
            firstFolder != null -> Screen.Guide(src.id, ChannelListContent.Folder(SourceFolder(firstFolder.id, firstFolder.sourceName)), barFirst = fromBar)
            else -> Screen.Guide(src.id, ChannelListContent.Favorites, startAll = true, barFirst = fromBar)
        }
        // Back from the guide lands on the tab that was showing, not on Guide, which would open it again.
        if (fromBar) focus.moveTo(tab.key)
        navigator.push(screen)
    }

    /** Opens a tab from a card on Home, with the remote on the tab. */
    fun goTo(to: HomeTab) {
        tab = to
        focus.moveTo(to.key)
    }

    LaunchedEffect(initialStartup, startupGuideLaunched) {
        if (initialStartup == StartupDestination.TV_GUIDE && !startupGuideLaunched) {
            startupGuideLaunched = true
            openTopGuide()
        }
    }

    // Settings has controls where the small window would sit.
    val pipBackground = LocalBackground.current
    SideEffect { pipBackground?.pipHidden = tab == HomeTab.SETTINGS }
    androidx.compose.runtime.DisposableEffect(pipBackground) { onDispose { pipBackground?.pipHidden = false } }

    val isFullBleed = tab == HomeTab.HOME || tab == HomeTab.MOVIES || tab == HomeTab.SHOWS || tab == HomeTab.FANTASY || tab == HomeTab.SPORTS || tab == HomeTab.SETTINGS || tab.isPage

    Box(
        Modifier
            .fillMaxSize(),
    ) {
        // Content layer: Movies, Shows, and Fantasy Hub bleed edge-to-edge behind the floating top bar.
        Box(Modifier.fillMaxSize().onFocusChanged { contentFocused = it.hasFocus }) {
        if (isFullBleed) {
            when (tab) {
                HomeTab.HOME -> HomePage(
                    model,
                    fantasy,
                    navigator,
                    focus,
                    HomeTab.KEYS,
                    HomeTab.HOME.key,
                    onFantasy = { goTo(HomeTab.FANTASY) },
                    onGame = {
                        openGame = it
                        goTo(HomeTab.SPORTS)
                    },
                    onLiveTv = { goTo(HomeTab.LIVE_TV) },
                    onMovies = { goTo(HomeTab.MOVIES) },
                )
                HomeTab.MOVIES -> VodTab(VodKind.MOVIES, model, navigator, focus, HomeTab.KEYS, HomeTab.MOVIES.key)
                HomeTab.SHOWS -> VodTab(VodKind.SHOWS, model, navigator, focus, HomeTab.KEYS, HomeTab.SHOWS.key)
                HomeTab.SPORTS -> if (!IPTV_ONLY && fantasy != null) SportsScreen(
                    model,
                    fantasy,
                    navigator,
                    focus,
                    HomeTab.SPORTS.key,
                    onOpenSettings = { navigator.push(Screen.Settings(SettingsCategory.FANTASY)) },
                    openGame = openGame,
                    onGameOpened = { openGame = null },
                )
                HomeTab.LIVE_TV, HomeTab.GUIDE -> Unit
                HomeTab.SETTINGS -> SettingsScreen(fantasy, navigator, focus)
                HomeTab.CUSTOM_1, HomeTab.CUSTOM_2, HomeTab.CUSTOM_3 ->
                    model.pageFor(tab.name)?.let {
                        if (it.isKaraoke) {
                            if (IPTV_ONLY || fantasy == null) return@let
                            KaraokeTab(
                                it,
                                fantasy,
                                focus,
                                HomeTab.KEYS,
                                tab.key,
                                onAddSong = { navigator.push(Screen.KaraokeSongs()) },
                                onFind = { entry ->
                                    navigator.push(Screen.KaraokeSongs(replaces = entry.id, finderFor = entry.singerName, query = entry.song.search))
                                },
                                onSing = { entry, how, others ->
                                    val song = entry.song
                                    val sing = { partner: String? ->
                                        val casual = how == KaraokeHow.LYRICS
                                        navigator.push(
                                            if (song.source == "youtube") Screen.KaraokeVideo(song.ref ?: "", song.title, song.artist, entry.singerName, partner, casual)
                                            else Screen.KaraokeStage(song.ref ?: "", song.title, song.artist, entry.singerName, partner, casual),
                                        )
                                    }
                                    if (how == KaraokeHow.DUET) {
                                        val names = (model.profiles.profiles.map { it.name } + others).distinctBy { it.lowercase() }
                                        navigator.push(Screen.KaraokePartner(entry.singerName, names.filterNot { it.equals(entry.singerName, ignoreCase = true) }) { sing(it) })
                                    } else {
                                        sing(null)
                                    }
                                },
                                onScores = { navigator.push(Screen.KaraokeScores) },
                                onDelay = { navigator.push(Screen.KaraokeDelay) },
                            )
                        } else {
                            CustomPageTab(it, model, navigator, focus, HomeTab.KEYS, tab.key)
                        }
                    }
                HomeTab.FANTASY -> if (!IPTV_ONLY && fantasy != null) FantasyHubScreen(
                    model,
                    fantasy,
                    focus,
                    HomeTab.FANTASY.key,
                    navigator,
                    onOpenFantasySettings = { navigator.push(Screen.Settings(SettingsCategory.FANTASY)) },
                    onOpenSports = { tab = HomeTab.SPORTS },
                )
            }
        } else {
            Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp)) {
                if (tab == HomeTab.LIVE_TV) LiveTvTab(model, fantasy, navigator, http, focus)
            }
        }

        }

        // Sports and Fantasy scroll behind the bar, so it gets a shade to read on.
        if (tab == HomeTab.SPORTS || tab == HomeTab.FANTASY) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(Brush.verticalGradient(listOf(Palette.background.copy(alpha = 0.85f), Palette.background.copy(alpha = 0f)))),
            )
        }

        TopBar(
            tab,
            model,
            fantasy,
            focus,
            onSearch = { openSearch(navigator, model) },
            onTab = { if (it == HomeTab.GUIDE) openTopGuide(fromBar = true) else tab = it },
            onProfile = { navigator.push(Screen.Profiles) },
            requesters = barRequesters,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

/**
 * Live TV, whose channels say what the followed teams' games mean to them. It reads the scores
 * here, not at the top of [HomeScreen]: each one that arrives composes this tab while it's
 * showing, and nothing at all under another tab.
 */
@Composable
private fun LiveTvTab(model: AppModel, fantasy: FantasyModel?, navigator: Navigator, http: OkHttpClient, focus: FocusMemory) {
    val fantasyState = if (IPTV_ONLY) null else fantasy?.store?.state?.collectAsState()?.value
    LiveTvHub(model, fantasyState, navigator, http, focus, tabKeys = HomeTab.KEYS, fallbackKey = HomeTab.LIVE_TV.key)
}

/** What kind of source it is, how many streams it allows, and who its server is asked as when that isn't Couchside. */
internal fun summary(source: SourceConfig): String {
    val parts = mutableListOf(
        when (source.kind) {
            SourceKind.XTREAM -> "IPTV (Xtream)"
            SourceKind.M3U -> if (source.m3u?.guide == null) "M3U playlist, no guide" else "M3U playlist with a guide"
            SourceKind.APP -> "Streaming app"
        },
    )
    source.maxStreams?.let { parts += if (it == 1) "1 stream at a time" else "$it streams at a time" }
    source.player?.let { parts += "asks as ${it.label}" }
    return parts.joinToString(" · ")
}
