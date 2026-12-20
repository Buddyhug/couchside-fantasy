package com.buddyhug.couchside.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceConfig
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.channels.ChannelList
import com.buddyhug.couchside.core.channels.EditedChannelList
import com.buddyhug.couchside.core.channels.EditedFolder
import com.buddyhug.couchside.core.channels.SourceFolder
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.GameStakes
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.GuideStakes
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.ChannelListContent
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

private const val LIVE_TV = 0
private const val MOVIES = 1
private const val SHOWS = 2
private const val FANTASY = 3
private const val SOURCES = 4
private const val TAB_LIVE = "tab:live"
private const val TAB_GUIDE = "tab:guide"
private const val TAB_MOVIES = "tab:movies"
private const val TAB_SHOWS = "tab:shows"
private const val TAB_FANTASY = "tab:fantasy"
private const val TAB_SEARCH = "tab:search"
private const val TAB_SOURCES = "tab:sources"
private const val ADD_XTREAM = "add:xtream"
private const val ADD_M3U = "add:m3u"

private fun sourceKey(source: SourceConfig) = "source:${source.id}"

/** Live TV, Sources and Fantasy, as tabs along the top. */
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
                else -> LIVE_TV
            },
        )
    }
    var settingsCategory by remember { mutableStateOf(SettingsCategory.FANTASY) }
    var startupGuideLaunched by rememberSaveable { mutableStateOf(false) }
    // Debounce tab switches when gliding Left/Right across the top bar so heavy
    // full-bleed screens (Movies/Shows/Fantasy) don't stall the UI thread mid-scroll.
    var pendingTab by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pendingTab) {
        val target = pendingTab ?: return@LaunchedEffect
        if (target == tab) return@LaunchedEffect
        delay(140)
        tab = target
    }
    fun focusTab(target: Int) {
        pendingTab = target
    }
    fun selectTabNow(target: Int) {
        pendingTab = null
        tab = target
    }
    val focus = rememberFocusMemory(TAB_LIVE)
    val liveTab = remember { FocusRequester() }
    val guideTab = remember { FocusRequester() }
    val moviesTab = remember { FocusRequester() }
    val showsTab = remember { FocusRequester() }
    val fantasyTab = remember { FocusRequester() }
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

    LaunchedEffect(initialStartup, startupGuideLaunched) {
        if (initialStartup == StartupDestination.TV_GUIDE && !startupGuideLaunched) {
            startupGuideLaunched = true
            openTopGuide()
        }
    }

    val isFullBleed = tab == MOVIES || tab == SHOWS || tab == FANTASY

    Box(
        Modifier
            .fillMaxSize()
            .background(
                if (isFullBleed) Brush.verticalGradient(listOf(Color(0xFF04060A), Color(0xFF04060A)))
                else Brush.verticalGradient(
                    listOf(Palette.panel.copy(alpha = 0.68f), Color(0xFF060910), Color(0xFF04060A)),
                ),
            ),
    ) {
        // Content layer: Movies, Shows, and Fantasy Hub bleed edge-to-edge behind the floating top bar.
        if (isFullBleed) {
            when (tab) {
                MOVIES -> MoviesTab(model, navigator)
                SHOWS -> ShowsTab(model, navigator)
                else -> FantasyHubScreen(
                    model,
                    fantasy,
                    focus,
                    TAB_FANTASY,
                    navigator,
                    onOpenFantasySettings = {
                        settingsCategory = SettingsCategory.FANTASY
                        tab = SOURCES
                    },
                )
            }
        } else {
            Box(Modifier.fillMaxSize().padding(start = 48.dp, end = 48.dp, top = 88.dp)) {
                when (tab) {
                    LIVE_TV -> LiveTvHub(
                        model,
                        fantasyState,
                        navigator,
                        http,
                        focus,
                        tabKeys = setOf(TAB_LIVE, TAB_GUIDE, TAB_MOVIES, TAB_SHOWS, TAB_FANTASY, TAB_SEARCH, TAB_SOURCES),
                        fallbackKey = TAB_LIVE,
                        onSearch = { openSearch(navigator, model) },
                    )
                    else -> SettingsScreen(
                        model = model,
                        fantasy = fantasy,
                        navigator = navigator,
                        initialCategory = settingsCategory,
                    )
                }
            }
        }

        // Subtle top gradient scrim on full-bleed tabs so the floating bar reads clearly over bright art.
        if (isFullBleed) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(Brush.verticalGradient(listOf(Color(0x9904060A), Color.Transparent))),
            )
        }

        // Floating Chillio-style top bar: COUCHSIDE wordmark, frosted glass tab capsule, Fantasy pill.
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 48.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                TopBrandMark()
            }
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0x661A202C))
                    .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .focusRestorer(
                        when (tab) {
                            LIVE_TV -> liveTab
                            MOVIES -> moviesTab
                            SHOWS -> showsTab
                            SOURCES -> sourcesTab
                            else -> fantasyTab
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TabChip(
                    "Live TV",
                    selected = tab == LIVE_TV,
                    onClick = { selectTabNow(LIVE_TV) },
                    onFocus = { focusTab(LIVE_TV) },
                    Modifier.focusRequester(liveTab).remembersFocus(focus, TAB_LIVE),
                )
                TabChip(
                    "TV Guide",
                    selected = false,
                    onClick = {
                        pendingTab = null
                        openTopGuide()
                    },
                    onFocus = { pendingTab = null },
                    Modifier.focusRequester(guideTab).remembersFocus(focus, TAB_GUIDE),
                )
                TabChip(
                    "Movies",
                    selected = tab == MOVIES,
                    onClick = { selectTabNow(MOVIES) },
                    onFocus = { focusTab(MOVIES) },
                    Modifier.focusRequester(moviesTab).remembersFocus(focus, TAB_MOVIES),
                )
                TabChip(
                    "Shows",
                    selected = tab == SHOWS,
                    onClick = { selectTabNow(SHOWS) },
                    onFocus = { focusTab(SHOWS) },
                    Modifier.focusRequester(showsTab).remembersFocus(focus, TAB_SHOWS),
                )
                TabChip(
                    "Fantasy",
                    selected = tab == FANTASY,
                    onClick = { selectTabNow(FANTASY) },
                    onFocus = { focusTab(FANTASY) },
                    Modifier.focusRequester(fantasyTab).remembersFocus(focus, TAB_FANTASY),
                )
                NavSearchButton(
                    onClick = {
                        pendingTab = null
                        openSearch(navigator, model)
                    },
                    modifier = Modifier.remembersFocus(focus, TAB_SEARCH),
                )
            }
            Row(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (liveMatchup != null) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x5A222B3A))
                            .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF3CF0A0)))
                        Text(
                            "${FantasyText.points(liveMatchup.me.points)} – ${FantasyText.points(liveMatchup.opp.points)} · ${liveMatchup.winChance}%",
                            color = Color(0xF2FFFFFF),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                NavSettingsButton(
                    selected = tab == SOURCES,
                    onClick = { selectTabNow(SOURCES) },
                    onFocus = { pendingTab = null },
                    modifier = Modifier.focusRequester(sourcesTab).remembersFocus(focus, TAB_SOURCES),
                )
            }
        }
    }
}

/** Uppercase COUCHSIDE brand mark with a soft glowing live dot. */
@Composable
private fun TopBrandMark() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color(0x403CF0A0)),
            )
            Box(
                Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF3CF0A0)),
            )
        }
        Spacer(Modifier.width(9.dp))
        Text(
            "COUCHSIDE",
            color = Color.White,
            fontSize = 16.5.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 2.4.sp,
        )
    }
}

/**
 * A tab inside the frosted glass navbar:
 * - Focused: instant solid white pill (handled natively by Surface so there is zero frame lag)
 * - Active (unfocused): soft frosted highlight so only the focused item is solid white
 */
@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(999.dp)
    val idleContainer = if (selected) Color(0x30FFFFFF) else Color.Transparent
    val idleContent = if (selected) Color.White else Color(0xD6FFFFFF)
    val idleBorder = if (selected) Border(BorderStroke(1.dp, Color(0x66FFFFFF)), shape = shape) else Border.None
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = idleContainer,
            contentColor = idleContent,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0A0D14),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0A0D14),
        ),
        scale = ClickableSurfaceDefaults.scale(
            scale = 1f,
            focusedScale = 1.03f,
            pressedScale = 0.99f,
        ),
        border = ClickableSurfaceDefaults.border(
            border = idleBorder,
            focusedBorder = Border(BorderStroke(2.dp, Color(0x993CF0A0)), shape = shape),
        ),
    ) {
        Text(
            label,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
        )
    }
}

/** Compact magnifying glass icon button at the right end of the nav capsule. */
@Composable
private fun NavSearchButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = CircleShape
    val container = if (focused) Color.White else Color.Transparent
    val iconColor = if (focused) Color(0xFF0A0D14) else Color(0xEBFFFFFF)
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = iconColor,
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0A0D14),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0A0D14),
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.08f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = Border.None,
            focusedBorder = Border(BorderStroke(2.dp, Color(0x993CF0A0)), shape = shape),
        ),
    ) {
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(15.dp)) {
                val stroke = 1.8.dp.toPx()
                val radius = size.minDimension * 0.34f
                val center = Offset(size.width * 0.42f, size.height * 0.42f)
                drawCircle(color = iconColor, radius = radius, center = center, style = Stroke(width = stroke))
                val handleStart = Offset(center.x + radius * 0.72f, center.y + radius * 0.72f)
                val handleEnd = Offset(size.width * 0.90f, size.height * 0.90f)
                drawLine(color = iconColor, start = handleStart, end = handleEnd, strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}

/** Chillio-style top-right circular settings/sources button. */
@Composable
private fun NavSettingsButton(
    selected: Boolean,
    onClick: () -> Unit,
    onFocus: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val shape = CircleShape
    val idleContainer = if (selected) Color(0x38FFFFFF) else Color(0x661A202C)
    val idleBorder = Border(
        BorderStroke(1.dp, if (selected) Palette.accent else Color(0x38FFFFFF)),
        shape = shape,
    )
    Surface(
        onClick = onClick,
        modifier = modifier.onFocusChanged { if (it.isFocused) onFocus() },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = idleContainer,
            contentColor = Color(0xEBFFFFFF),
            focusedContainerColor = Color.White,
            focusedContentColor = Color(0xFF0A0D14),
            pressedContainerColor = Color.White,
            pressedContentColor = Color(0xFF0A0D14),
        ),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.08f, pressedScale = 0.98f),
        border = ClickableSurfaceDefaults.border(
            border = idleBorder,
            focusedBorder = Border(BorderStroke(2.dp, Color(0x993CF0A0)), shape = shape),
        ),
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            Text(
                "⚙",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** The saved sources, with a way to add another or remove one. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun SourcesList(
    model: AppModel,
    focus: FocusMemory,
    onOpen: (SourceConfig) -> Unit,
    onAddXtream: () -> Unit,
    onAddM3U: () -> Unit,
) {
    val keys by remember {
        derivedStateOf {
            setOf(TAB_LIVE, TAB_MOVIES, TAB_SHOWS, TAB_SOURCES, TAB_FANTASY, TAB_SEARCH, ADD_XTREAM, ADD_M3U) +
                model.sources.map(::sourceKey)
        }
    }
    FocusFallback(focus, keys, TAB_SOURCES)

    LazyColumn(
        state = rememberLazyListState(),
        modifier = Modifier.widthIn(max = 760.dp).focusRestorer(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 27.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "header:sources") { SectionHeader("Your sources") }
        items(model.sources, key = ::sourceKey) { source ->
            ListRow(
                source.label,
                onClick = { onOpen(source) },
                subtitle = summary(source),
                modifier = Modifier.remembersFocus(focus, sourceKey(source)),
            )
        }
        item(key = "header:add") { SectionHeader("Add a source") }
        item(key = ADD_XTREAM) {
            ListRow("Add an Xtream login", onAddXtream, Modifier.remembersFocus(focus, ADD_XTREAM), trailing = "+")
        }
        item(key = ADD_M3U) {
            ListRow("Add an M3U playlist", onAddM3U, Modifier.remembersFocus(focus, ADD_M3U), trailing = "+")
        }
    }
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
