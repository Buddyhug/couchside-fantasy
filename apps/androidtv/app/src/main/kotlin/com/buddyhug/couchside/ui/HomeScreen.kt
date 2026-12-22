package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import okhttp3.OkHttpClient
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val LIVE_TV = 0
private const val MOVIES = 1
private const val SHOWS = 2
private const val FANTASY = 3
private const val SOURCES = 4
private const val SPORTS = 5
private const val HOME = 6
private const val TAB_HOME = "tab:home"
private const val TAB_LIVE = "tab:live"
private const val TAB_GUIDE = "tab:guide"
private const val TAB_MOVIES = "tab:movies"
private const val TAB_SHOWS = "tab:shows"
private const val TAB_FANTASY = "tab:fantasy"
private const val TAB_SPORTS = "tab:sports"
private const val TAB_SEARCH = "tab:search"
private const val TAB_SOURCES = "tab:sources"
private val TAB_KEYS = setOf(TAB_HOME, TAB_LIVE, TAB_GUIDE, TAB_MOVIES, TAB_SHOWS, TAB_SPORTS, TAB_FANTASY, TAB_SEARCH, TAB_SOURCES)

/** Home, Live TV, Movies, Shows, Sports, Fantasy and Settings, as tabs along the top. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun HomeScreen(model: AppModel, fantasy: FantasyModel, navigator: Navigator, http: OkHttpClient) {
    val context = LocalContext.current
    val initialStartup = remember { StartupDestination.load(context) }
    var tab by rememberSaveable {
        mutableIntStateOf(
            when (initialStartup) {
                StartupDestination.MOVIES -> MOVIES
                StartupDestination.FANTASY -> FANTASY
                StartupDestination.HOME -> HOME
                else -> LIVE_TV
            },
        )
    }
    var startupGuideLaunched by rememberSaveable { mutableStateOf(false) }
    /** A game picked on Home, for the Sports tab to open. */
    var openGame by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = rememberFocusMemory(
        when (tab) {
            HOME -> TAB_HOME
            MOVIES -> TAB_MOVIES
            FANTASY -> TAB_FANTASY
            else -> TAB_LIVE
        },
    )
    val homeTab = remember { FocusRequester() }
    val liveTab = remember { FocusRequester() }
    val guideTab = remember { FocusRequester() }
    val moviesTab = remember { FocusRequester() }
    val showsTab = remember { FocusRequester() }
    val fantasyTab = remember { FocusRequester() }
    val sportsTab = remember { FocusRequester() }
    val sourcesTab = remember { FocusRequester() }
    val fantasyState by fantasy.store.state.collectAsState()
    val liveMatchup = if (fantasy.paired) fantasyState.matchup else null

    fun openTopGuide() {
        val src = model.sources.firstOrNull { it.kind != SourceKind.APP } ?: model.sources.firstOrNull()
        if (src == null) {
            tab = SOURCES
            return
        }
        val firstFolder = model.cachedFolders(src)
            ?.let { EditedChannelList(ChannelList(it), model.edits(src)).shownFolders.firstOrNull() }
        val screen = when {
            model.edits(src).favorites.isNotEmpty() -> Screen.Guide(src.id, ChannelListContent.Favorites)
            firstFolder != null -> Screen.Guide(src.id, ChannelListContent.Folder(SourceFolder(firstFolder.id, firstFolder.sourceName)))
            else -> Screen.Guide(src.id, ChannelListContent.Favorites, startAll = true)
        }
        navigator.push(screen)
    }

    /** Opens a tab from a card on Home, with the remote on the tab. */
    fun goTo(to: Int, key: String) {
        tab = to
        focus.moveTo(key)
    }

    LaunchedEffect(initialStartup, startupGuideLaunched) {
        if (initialStartup == StartupDestination.TV_GUIDE && !startupGuideLaunched) {
            startupGuideLaunched = true
            openTopGuide()
        }
    }

    val isFullBleed = tab == HOME || tab == MOVIES || tab == SHOWS || tab == FANTASY || tab == SPORTS || tab == SOURCES

    Box(
        Modifier
            .fillMaxSize(),
    ) {
        // Content layer: Movies, Shows, and Fantasy Hub bleed edge-to-edge behind the floating top bar.
        if (isFullBleed) {
            when (tab) {
                HOME -> HomePage(
                    model,
                    fantasy,
                    navigator,
                    focus,
                    TAB_KEYS,
                    TAB_HOME,
                    onFantasy = { goTo(FANTASY, TAB_FANTASY) },
                    onGame = {
                        openGame = it
                        goTo(SPORTS, TAB_SPORTS)
                    },
                    onLiveTv = { goTo(LIVE_TV, TAB_LIVE) },
                    onMovies = { goTo(MOVIES, TAB_MOVIES) },
                )
                MOVIES -> VodTab(VodKind.MOVIES, model, navigator, focus, TAB_KEYS, TAB_MOVIES)
                SHOWS -> VodTab(VodKind.SHOWS, model, navigator, focus, TAB_KEYS, TAB_SHOWS)
                SPORTS -> SportsScreen(
                    model,
                    fantasy,
                    navigator,
                    focus,
                    TAB_SPORTS,
                    onOpenSettings = { navigator.push(Screen.Settings(SettingsCategory.FANTASY)) },
                    openGame = openGame,
                    onGameOpened = { openGame = null },
                )
                SOURCES -> SettingsScreen(fantasy, navigator, focus)
                else -> FantasyHubScreen(
                    model,
                    fantasy,
                    focus,
                    TAB_FANTASY,
                    navigator,
                    onOpenFantasySettings = { navigator.push(Screen.Settings(SettingsCategory.FANTASY)) },
                    onOpenSports = { tab = SPORTS },
                )
            }
        } else {
            Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp)) {
                if (tab == LIVE_TV) {
                    LiveTvHub(
                        model,
                        fantasyState,
                        navigator,
                        http,
                        focus,
                        tabKeys = TAB_KEYS,
                        fallbackKey = TAB_LIVE,
                    )
                }
            }
        }

        // Sports and Fantasy scroll behind the bar, so it gets a shade to read on.
        if (tab == SPORTS || tab == FANTASY) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(Brush.verticalGradient(listOf(Palette.background.copy(alpha = 0.85f), Palette.background.copy(alpha = 0f)))),
            )
        }

        // The top bar: who's watching, the tabs, and the time with the matchup's score.
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 48.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Greeting(model.viewerName, Modifier.weight(1f))
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(Color(0x73121419))
                    .padding(4.dp)
                    .focusRestorer(
                        when (tab) {
                            HOME -> homeTab
                            LIVE_TV -> liveTab
                            MOVIES -> moviesTab
                            SHOWS -> showsTab
                            SOURCES -> sourcesTab
                            SPORTS -> sportsTab
                            else -> fantasyTab
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TabIcon(SEARCH_ICON, selected = false, onClick = { openSearch(navigator, model) }, Modifier.remembersFocus(focus, TAB_SEARCH))
                TabChip("Home", tab == HOME, { tab = HOME }, Modifier.focusRequester(homeTab).remembersFocus(focus, TAB_HOME))
                TabChip("Live TV", tab == LIVE_TV, { tab = LIVE_TV }, Modifier.focusRequester(liveTab).remembersFocus(focus, TAB_LIVE))
                TabChip("Guide", false, { openTopGuide() }, Modifier.focusRequester(guideTab).remembersFocus(focus, TAB_GUIDE))
                TabChip("Movies", tab == MOVIES, { tab = MOVIES }, Modifier.focusRequester(moviesTab).remembersFocus(focus, TAB_MOVIES))
                TabChip("Shows", tab == SHOWS, { tab = SHOWS }, Modifier.focusRequester(showsTab).remembersFocus(focus, TAB_SHOWS))
                TabChip("Sports", tab == SPORTS, { tab = SPORTS }, Modifier.focusRequester(sportsTab).remembersFocus(focus, TAB_SPORTS))
                TabChip("Fantasy", tab == FANTASY, { tab = FANTASY }, Modifier.focusRequester(fantasyTab).remembersFocus(focus, TAB_FANTASY))
                TabIcon(SETTINGS_ICON, tab == SOURCES, { tab = SOURCES }, Modifier.focusRequester(sourcesTab).remembersFocus(focus, TAB_SOURCES))
            }
            TimeAndScore(liveMatchup, Modifier.weight(1f))
        }
    }
}

internal const val SEARCH_ICON = "M10.5 17a6.5 6.5 0 1 0 0-13 6.5 6.5 0 0 0 0 13zM15.5 15.5L20 20"
private const val TV_ICON = "M5 5h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM8 20.5h8"

/** Couchside's mark, a TV with the live dot, and a greeting to [name], or the app's name until there's one. */
@Composable
private fun Greeting(name: String, modifier: Modifier = Modifier) {
    val hour = rememberMinuteClock().value.atZone(ZoneId.systemDefault()).hour
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF11211C)),
            contentAlignment = Alignment.Center,
        ) {
            LineIcon(TV_ICON, 24.dp, Palette.text)
            // On the middle of the TV's screen, which sits above the icon's middle.
            Box(Modifier.offset(y = (-1).dp).size(6.dp).clip(CircleShape).background(Palette.accent))
        }
        Spacer(Modifier.width(9.dp))
        Column {
            Text(
                when (hour) {
                    in 5..11 -> "Good morning"
                    in 12..16 -> "Good afternoon"
                    else -> "Good evening"
                } + if (name.isEmpty()) "" else ",",
                color = Palette.mute,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                maxLines = 1,
            )
            Text(
                name.ifEmpty { "Couchside" },
                color = Palette.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The day and time, and under it this week's matchup once it's in. */
@Composable
private fun TimeAndScore(matchup: Matchup?, modifier: Modifier = Modifier) {
    val now = rememberMinuteClock().value
    val times = rememberTimeFormatter()
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(
            "${dayFormat.format(now.atZone(ZoneId.systemDefault()))} · ${times.format(now)}",
            color = Palette.text,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        if (matchup != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(Palette.accent))
                Spacer(Modifier.width(5.dp))
                Text(
                    "${FantasyText.points(matchup.me.points)} – ${FantasyText.points(matchup.opp.points)} · ${matchup.winChance}% to win",
                    color = Palette.mute,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/** A tab in the bar: cream with the remote on it, and a light pill while it's the one showing. */
@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TabSurface(selected, onClick, modifier) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

@Composable
private fun TabIcon(icon: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TabSurface(selected, onClick, modifier) {
        // The surface's content color turns dark with focus.
        LineIcon(icon, 17.dp, LocalContentColor.current, Modifier.padding(8.dp))
    }
}

@Composable
private fun TabSurface(selected: Boolean, onClick: () -> Unit, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Palette.selected else Color.Transparent,
            contentColor = Palette.text,
            focusedContainerColor = Palette.cream,
            focusedContentColor = Palette.ink,
            pressedContainerColor = Palette.cream,
            pressedContentColor = Palette.ink,
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.04f, pressedScale = 0.98f),
        content = content,
    )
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
