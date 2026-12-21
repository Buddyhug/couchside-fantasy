package com.buddyhug.couchside.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.fantasy.Multiview
import com.buddyhug.couchside.core.sports.MatchableChannel
import com.buddyhug.couchside.core.sports.MatchedSportsChannel
import com.buddyhug.couchside.core.sports.SportFilter
import com.buddyhug.couchside.core.sports.SportGame
import com.buddyhug.couchside.core.sports.SportGameStatus
import com.buddyhug.couchside.core.sports.SportLeague
import com.buddyhug.couchside.core.sports.SportTeam
import com.buddyhug.couchside.core.sports.SportsCardModel
import com.buddyhug.couchside.core.sports.SportsRanking
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.SportsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

/**
 * Full-screen multi-sport Sports Hub for NVIDIA Shield:
 * league filter pills, featured spotlight, 3-column Live Now grid with NFL fantasy stakes,
 * 1-click IPTV channel tuning, custom 2-4 game Multiview builder, Upcoming & Finals shelves.
 */
@Composable
fun SportsScreen(
    model: AppModel,
    fantasy: FantasyModel,
    navigator: Navigator,
    http: OkHttpClient,
) {
    val scope = rememberCoroutineScope()
    val fantasyState by fantasy.store.state.collectAsState()

    var games by remember { mutableStateOf<List<SportGame>>(emptyList()) }
    var matchableChannels by remember { mutableStateOf<List<MatchableChannel>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var selectedFilter by remember { mutableStateOf(SportFilter.ALL_LIVE) }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    // Multiview Builder state
    var builderOpen by remember { mutableStateOf(false) }
    val pickedKeys = remember { mutableStateListOf<String>() }

    // Long-press quick action / alternate channel picker
    var menuCard by remember { mutableStateOf<SportsCardModel?>(null) }

    val streamCap = remember(model.sources) {
        Multiview.streamLimit(model.sources).coerceAtLeast(1)
    }

    // Prefetch IPTV channel lists on open and poll ESPN scoreboards every 30s while visible.
    LaunchedEffect(model.sources) {
        model.prefetchWholeLists()
        matchableChannels = SportsRepository.buildMatchableChannels(model)
        // Re-check once background prefetch settles
        delay(2_500)
        matchableChannels = SportsRepository.buildMatchableChannels(model)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val fetched = SportsRepository.fetchAllLeagues(http)
            if (fetched.isNotEmpty() || games.isEmpty()) {
                games = fetched
            }
            loading = false
            delay(30_000)
        }
    }

    val allCards = remember(games, matchableChannels, fantasyState) {
        SportsRepository.buildCards(games, matchableChannels, fantasyState)
    }
    val liveCounts = remember(allCards) { SportsRanking.liveCounts(allCards) }
    val sections = remember(allCards, selectedFilter) {
        SportsRanking.filterAndSection(allCards, selectedFilter)
    }
    val cardByKey = remember(allCards) { allCards.associateBy { it.game.key } }

    // Live NFL games with matched channels for 1-click Auto RedZone Multiview
    val autoRedZoneCandidates = remember(allCards, streamCap) {
        allCards
            .filter { it.game.league == SportLeague.NFL && it.game.isLive && it.bestMatch != null }
            .sortedWith(
                compareByDescending<SportsCardModel> { it.myRedZone }
                    .thenByDescending { it.game.redZone }
                    .thenByDescending { it.myStarters.size }
                    .thenByDescending { it.oppStarters.size },
            )
            .take(streamCap)
    }

    fun showNotice(msg: String) {
        statusNotice = msg
        scope.launch {
            delay(3_000)
            if (statusNotice == msg) statusNotice = null
        }
    }

    fun tuneChannel(match: MatchedSportsChannel) {
        scope.launch {
            val resolved = SportsRepository.resolveMatchedChannel(match, model)
            if (resolved == null) {
                showNotice("Couldn't open ${match.channelName} — check your TV sources")
                return@launch
            }
            navigator.push(
                Screen.Player(
                    sourceId = resolved.first.id,
                    channels = listOf(resolved.second),
                    index = 0,
                    onChannel = {},
                ),
            )
        }
    }

    fun toggleMultiviewPick(card: SportsCardModel) {
        val key = card.game.key
        if (key in pickedKeys) {
            pickedKeys.remove(key)
            return
        }
        if (card.bestMatch == null) {
            showNotice("No matched TV channel for ${card.game.away.abbr} @ ${card.game.home.abbr}")
            return
        }
        if (pickedKeys.size >= streamCap) {
            showNotice("Stream limit reached ($streamCap max across your sources)")
            return
        }
        pickedKeys.add(key)
    }

    fun launchMultiview(cards: List<SportsCardModel>) {
        scope.launch {
            val tiles = ArrayList<SportsMultiviewTile>()
            for (card in cards.take(streamCap)) {
                val match = card.bestMatch ?: continue
                val resolved = SportsRepository.resolveMatchedChannel(match, model) ?: continue
                tiles += SportsMultiviewTile(card, resolved.first, resolved.second)
            }
            if (tiles.size < 2) {
                showNotice("Need at least 2 matched games to launch Multiview")
                return@launch
            }
            builderOpen = false
            pickedKeys.clear()
            navigator.push(Screen.SportsMultiview(tiles, streamCap))
        }
    }

    fun handleCardClick(card: SportsCardModel) {
        if (builderOpen) {
            toggleMultiviewPick(card)
        } else {
            val best = card.bestMatch
            if (best != null) {
                tuneChannel(best)
            } else {
                showNotice("No IPTV channel matched yet for ${card.game.away.abbr} @ ${card.game.home.abbr}")
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Palette.panel.copy(alpha = 0.72f),
                        Color(0xFF060910),
                        Color(0xFF04060A),
                    ),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 48.dp, end = 48.dp, top = 86.dp),
            contentPadding = PaddingValues(
                top = 6.dp,
                bottom = if (builderOpen) 112.dp else 48.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // Row 1: League filter pills + Multiview controls
            item("league-bar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(SportFilter.entries, key = { it.id }) { filter ->
                            val count = liveCounts[filter] ?: 0
                            val selected = selectedFilter == filter
                            val label = if (count > 0) "${filter.label} ($count)" else filter.label
                            Surface(
                                onClick = { selectedFilter = filter },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = when {
                                        selected -> Palette.accent
                                        count > 0 -> Color(0x99151D2C)
                                        else -> Color(0x55101520)
                                    },
                                    focusedContainerColor = Color.White,
                                    contentColor = when {
                                        selected -> Color.Black
                                        count > 0 -> Color.White
                                        else -> Palette.mute
                                    },
                                    focusedContentColor = Color.Black,
                                ),
                                border = ClickableSurfaceDefaults.border(
                                    border = Border(
                                        border = BorderStroke(1.dp, if (selected) Palette.accent else Color(0x22FFFFFF)),
                                        shape = RoundedCornerShape(999.dp),
                                    ),
                                    focusedBorder = Border(
                                        border = BorderStroke(2.dp, Palette.accent),
                                        shape = RoundedCornerShape(999.dp),
                                    ),
                                ),
                            ) {
                                Text(
                                    label,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected || count > 0) FontWeight.Bold else FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.width(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (autoRedZoneCandidates.size >= 2) {
                            SportsActionPill(
                                label = "⚡ Auto RedZone (${autoRedZoneCandidates.size})",
                                accent = true,
                                onClick = { launchMultiview(autoRedZoneCandidates) },
                            )
                        }
                        SportsActionPill(
                            label = if (builderOpen) "⊞ Picking (${pickedKeys.size}/$streamCap)" else "⊞ Multiview",
                            accent = builderOpen,
                            onClick = {
                                builderOpen = !builderOpen
                                if (!builderOpen) pickedKeys.clear()
                            },
                        )
                    }
                }
            }

            // Transient notice banner
            if (statusNotice != null) {
                item("notice") {
                    Text(
                        statusNotice.orEmpty(),
                        color = Palette.gold,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x991E1A0E))
                            .border(1.dp, Palette.gold.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }

            // Loading / Empty state
            if (loading && allCards.isEmpty()) {
                item("loading") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0x88101622))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "Loading live scores across NFL, NBA, MLB, NHL, NCAA & Soccer…",
                            color = Palette.mute,
                            fontSize = 15.sp,
                        )
                    }
                }
            } else if (sections.featured == null && sections.live.isEmpty() && sections.upcoming.isEmpty() && sections.finals.isEmpty()) {
                item("empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0x88101622))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(18.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "No ${selectedFilter.label} games on the slate right now.",
                            color = Palette.mute,
                            fontSize = 15.sp,
                        )
                    }
                }
            }

            // Row 2: Featured Game Spotlight
            sections.featured?.let { featured ->
                item("featured") {
                    FeaturedGameSpotlight(
                        card = featured,
                        isPicked = featured.game.key in pickedKeys,
                        onWatch = { handleCardClick(featured) },
                        onToggleMultiview = {
                            if (!builderOpen) builderOpen = true
                            toggleMultiviewPick(featured)
                        },
                        onAlternates = { menuCard = featured },
                    )
                }
            }

            // Row 3: Live Now — 3-Column TV Grid
            if (sections.live.isNotEmpty()) {
                item("live-header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(Palette.hot))
                        Text(
                            "LIVE NOW (${sections.live.size})",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp,
                        )
                        if (builderOpen) {
                            Text(
                                "· Select 2–$streamCap games for Multiview",
                                color = Palette.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                val rows = sections.live.chunked(3)
                items(rows.size, key = { "live-row-$it-${selectedFilter.id}" }) { rowIdx ->
                    val rowCards = rows[rowIdx]
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        for (card in rowCards) {
                            val slotNumber = pickedKeys.indexOf(card.game.key).takeIf { it >= 0 }?.plus(1)
                            SportsGameCard(
                                card = card,
                                multiviewSlot = slotNumber,
                                builderOpen = builderOpen,
                                onClick = { handleCardClick(card) },
                                onLongClick = { menuCard = card },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(3 - rowCards.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            // Row 4: Upcoming Today
            if (sections.upcoming.isNotEmpty()) {
                item("upcoming-header") {
                    Text(
                        "UPCOMING TODAY (${sections.upcoming.size})",
                        color = Color(0xFF9AA8BE),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp,
                    )
                }
                item("upcoming-row") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(sections.upcoming, key = { "up:${it.game.key}" }) { card ->
                            UpcomingGameCard(
                                card = card,
                                onClick = { handleCardClick(card) },
                                onLongClick = { menuCard = card },
                            )
                        }
                    }
                }
            }

            // Row 5: Finals
            if (sections.finals.isNotEmpty()) {
                item("finals-header") {
                    Text(
                        "FINAL (${sections.finals.size})",
                        color = Color(0xFF7B879B),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.2.sp,
                    )
                }
                item("finals-row") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(sections.finals, key = { "fin:${it.game.key}" }) { card ->
                            FinalGameCard(card)
                        }
                    }
                }
            }
        }

        // Pinned bottom Multiview Builder tray
        if (builderOpen) {
            MultiviewBuilderTray(
                pickedCards = pickedKeys.mapNotNull { cardByKey[it] },
                streamCap = streamCap,
                onLaunch = { launchMultiview(pickedKeys.mapNotNull { cardByKey[it] }) },
                onClear = { pickedKeys.clear() },
                onCancel = {
                    builderOpen = false
                    pickedKeys.clear()
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 48.dp, vertical = 18.dp),
            )
        }

        // Long-press quick action / alternate channel sheet
        menuCard?.let { activeCard ->
            SportsCardActionOverlay(
                card = activeCard,
                isPicked = activeCard.game.key in pickedKeys,
                onTune = { match ->
                    menuCard = null
                    tuneChannel(match)
                },
                onToggleMultiview = {
                    menuCard = null
                    if (!builderOpen) builderOpen = true
                    toggleMultiviewPick(activeCard)
                },
                onDismiss = { menuCard = null },
            )
        }
    }
}

@Composable
private fun FeaturedGameSpotlight(
    card: SportsCardModel,
    isPicked: Boolean,
    onWatch: () -> Unit,
    onToggleMultiview: () -> Unit,
    onAlternates: () -> Unit,
) {
    val g = card.game
    val tintColor = parseTeamColor(g.home.colorHex) ?: Color(g.league.accentHex)
    val shape = RoundedCornerShape(20.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        tintColor.copy(alpha = 0.24f),
                        Color(0xCC0F1624),
                        Color(0xDD0B101A),
                    ),
                ),
            )
            .border(
                width = if (card.myRedZone || g.redZone) 2.dp else 1.dp,
                color = if (card.myRedZone || g.redZone) Palette.hot else Color(0x30FFFFFF),
                shape = shape,
            )
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        g.league.badge,
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(g.league.accentHex))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    if (card.myRedZone || g.redZone) {
                        Text(
                            "🔴 RED ZONE",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Palette.hot)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        if (g.isLive) "● ${g.statusDetail}" else formatStartTime(g.startTimeEpochMs),
                        color = if (g.isLive) Palette.accent else Palette.mute,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    g.situationText?.let { sit ->
                        Text("· $sit", color = Color(0xFFD0DAE8), fontSize = 13.sp)
                    }
                    g.primaryBroadcast?.let { net ->
                        Text(
                            net,
                            color = Palette.mute,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0x33FFFFFF))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }

                // Big matchup scoreline
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        "${g.away.name} ${if (g.status != SportGameStatus.PREGAME) g.away.score else ""}".trim(),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                    Text("@", color = Palette.mute, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${g.home.name} ${if (g.status != SportGameStatus.PREGAME) g.home.score else ""}".trim(),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                }

                // NFL Fantasy stakes row
                if (card.hasFantasyStakes) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (card.myStarters.isNotEmpty()) {
                            val names = card.myStarters.take(3).joinToString(", ") { FantasyGuide.shortName(it.name) }
                            Text(
                                "${card.myStarters.size} YOURS: $names",
                                color = Palette.accent,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Palette.accent.copy(alpha = 0.16f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        if (card.oppStarters.isNotEmpty()) {
                            Text(
                                "${card.oppStarters.size} OPP",
                                color = Palette.hot,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Palette.hot.copy(alpha = 0.16f))
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // Right CTA column
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SportsActionPill(
                        label = card.bestMatch?.let { "▶ Watch · ${it.channelName.take(18)}" } ?: "No Channel Match",
                        accent = card.bestMatch != null,
                        onClick = onWatch,
                    )
                    SportsActionPill(
                        label = if (isPicked) "✓ In Multiview" else "+ Multiview",
                        accent = false,
                        onClick = onToggleMultiview,
                    )
                }
                if (card.matches.size > 1) {
                    SportsActionPill(
                        label = "${card.matches.size} Feeds Available",
                        accent = false,
                        onClick = onAlternates,
                    )
                }
            }
        }
    }
}

@Composable
private fun SportsGameCard(
    card: SportsCardModel,
    multiviewSlot: Int?,
    builderOpen: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val g = card.game
    val shape = RoundedCornerShape(16.dp)
    val isRz = card.myRedZone || g.redZone
    val borderColor = when {
        multiviewSlot != null -> Palette.accent
        isRz -> Palette.hot
        else -> Color(0x26FFFFFF)
    }

    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isRz) Color(0xAA241019) else Color(0xAA111826),
            focusedContainerColor = Color(0xEE1D283D),
            contentColor = Color.White,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(if (multiviewSlot != null || isRz) 2.dp else 1.dp, borderColor), shape = shape),
            focusedBorder = Border(border = BorderStroke(2.5.dp, Color.White), shape = shape),
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Top bar: League + Clock/RedZone + Broadcast / Multiview slot
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        g.league.badge,
                        color = Color(g.league.accentHex),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    if (isRz) {
                        Text(
                            "🔴 RZ",
                            color = Palette.hot,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Text(
                        g.statusDetail,
                        color = Color(0xFFD6DFEE),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (multiviewSlot != null) {
                    Text(
                        "✓ $multiviewSlot",
                        color = Color.Black,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Palette.accent)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                } else {
                    g.primaryBroadcast?.let { net ->
                        Text(
                            net,
                            color = Palette.mute,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Away & Home score rows
            TeamScoreRow(
                team = g.away,
                hasPossession = g.possessionTeamId == g.away.id,
                leading = g.away.score > g.home.score,
            )
            TeamScoreRow(
                team = g.home,
                hasPossession = g.possessionTeamId == g.home.id,
                leading = g.home.score > g.away.score,
            )

            // NFL Fantasy stakes overlay
            if (card.hasFantasyStakes) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (card.myStarters.isNotEmpty()) {
                        val preview = card.myStarters.take(2).joinToString(", ") { FantasyGuide.shortName(it.name) }
                        Text(
                            "${card.myStarters.size} YOURS · $preview",
                            color = Palette.accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Palette.accent.copy(alpha = 0.15f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                    if (card.oppStarters.isNotEmpty()) {
                        Text(
                            "${card.oppStarters.size} OPP",
                            color = Palette.hot,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Palette.hot.copy(alpha = 0.15f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            // Footer: Matched IPTV channel pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val match = card.bestMatch
                Text(
                    if (match != null) "▶ ${match.channelName}" else "No channel match",
                    color = if (match != null) Color(0xFFBFD4F2) else Palette.dim,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (builderOpen && match != null && multiviewSlot == null) {
                    Text("+ Pick", color = Palette.accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                } else if (card.matches.size > 1) {
                    Text("+${card.matches.size - 1}", color = Palette.mute, fontSize = 10.5.sp)
                }
            }
        }
    }
}

@Composable
private fun TeamScoreRow(
    team: SportTeam,
    hasPossession: Boolean,
    leading: Boolean,
) {
    val dotColor = parseTeamColor(team.colorHex) ?: Palette.mute
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Text(
                team.abbr,
                color = if (leading) Color.White else Color(0xFFB9C4D6),
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                team.name,
                color = Palette.mute,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (hasPossession) {
                Text("🏈", fontSize = 10.sp)
            }
        }
        Text(
            team.score.toString(),
            color = if (leading) Color.White else Color(0xFF9AA8BE),
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}

@Composable
private fun UpcomingGameCard(
    card: SportsCardModel,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val g = card.game
    val shape = RoundedCornerShape(14.dp)
    Surface(
        onClick = onClick,
        onLongClick = onLongClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0x99101724),
            focusedContainerColor = Color(0xEE1E2A40),
            contentColor = Color.White,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(1.dp, Color(0x22FFFFFF)), shape = shape),
            focusedBorder = Border(border = BorderStroke(2.dp, Color.White), shape = shape),
        ),
    ) {
        Column(
            modifier = Modifier.width(230.dp).padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${g.league.badge} · ${formatStartTime(g.startTimeEpochMs)}",
                    color = Color(g.league.accentHex),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                g.primaryBroadcast?.let {
                    Text(it, color = Palette.mute, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                "${g.away.abbr} @ ${g.home.abbr}",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                "${g.away.name} at ${g.home.name}",
                color = Palette.mute,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.myStarters.isNotEmpty()) {
                Text(
                    "${card.myStarters.size} YOURS · ${card.oppStarters.size} OPP",
                    color = Palette.accent,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            } else if (card.bestMatch != null) {
                Text(
                    "▶ ${card.bestMatch!!.channelName}",
                    color = Color(0xFF9FB8DC),
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FinalGameCard(card: SportsCardModel) {
    val g = card.game
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .width(196.dp)
            .clip(shape)
            .background(Color(0x770E131D))
            .border(1.dp, Color(0x1AFFFFFF), shape)
            .padding(12.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${g.league.badge} · FINAL",
                color = Palette.dim,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                "${g.away.abbr} ${g.away.score}  –  ${g.home.abbr} ${g.home.score}",
                color = Color(0xFFD3DCEB),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun MultiviewBuilderTray(
    pickedCards: List<SportsCardModel>,
    streamCap: Int,
    onLaunch: () -> Unit,
    onClear: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color(0xF0101826))
            .border(1.5.dp, Palette.accent.copy(alpha = 0.65f), shape)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                "MULTIVIEW (${pickedCards.size}/$streamCap)",
                color = Palette.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            for (slot in 0 until streamCap.coerceAtMost(4)) {
                val picked = pickedCards.getOrNull(slot)
                Text(
                    if (picked != null) "${slot + 1}: ${picked.game.away.abbr}@${picked.game.home.abbr}"
                    else "${slot + 1}: Pick game",
                    color = if (picked != null) Color.White else Palette.dim,
                    fontSize = 12.sp,
                    fontWeight = if (picked != null) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (picked != null) Color(0x333CF0A0) else Color(0x22FFFFFF))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (pickedCards.size >= 2) {
                SportsActionPill(
                    label = "▶ Launch ${pickedCards.size}-Up",
                    accent = true,
                    onClick = onLaunch,
                )
            }
            if (pickedCards.isNotEmpty()) {
                SportsActionPill(label = "Clear", accent = false, onClick = onClear)
            }
            SportsActionPill(label = "Done", accent = false, onClick = onCancel)
        }
    }
}

@Composable
private fun SportsCardActionOverlay(
    card: SportsCardModel,
    isPicked: Boolean,
    onTune: (MatchedSportsChannel) -> Unit,
    onToggleMultiview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val g = card.game
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB3000000)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .clip(shape)
                .background(Color(0xF5111826))
                .border(1.dp, Color(0x38FFFFFF), shape)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "${g.league.badge} · ${g.away.name} @ ${g.home.name}",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            if (card.matches.isEmpty()) {
                Text("No matched IPTV channels found for this game.", color = Palette.mute, fontSize = 13.sp)
            } else {
                Text("SELECT CHANNEL FEED", color = Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                for (m in card.matches.take(4)) {
                    SportsActionPill(
                        label = "▶ ${m.channelName}",
                        accent = m == card.bestMatch,
                        onClick = { onTune(m) },
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (card.bestMatch != null) {
                    SportsActionPill(
                        label = if (isPicked) "Remove from Multiview" else "+ Add to Multiview",
                        accent = false,
                        onClick = onToggleMultiview,
                    )
                }
                SportsActionPill(label = "Close", accent = false, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun SportsActionPill(
    label: String,
    accent: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (accent) Palette.accent else Color(0x99182132),
            focusedContainerColor = Color.White,
            contentColor = if (accent) Color.Black else Color.White,
            focusedContentColor = Color.Black,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(border = BorderStroke(1.dp, if (accent) Palette.accent else Color(0x28FFFFFF)), shape = shape),
            focusedBorder = Border(border = BorderStroke(2.dp, Palette.accent), shape = shape),
        ),
    ) {
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

private fun parseTeamColor(hex: String?): Color? {
    if (hex == null || hex.length != 6) return null
    val rgb = hex.toLongOrNull(16) ?: return null
    return Color(0xFF000000L or rgb)
}

private fun formatStartTime(epochMs: Long): String =
    runCatching {
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(TIME_FMT)
    }.getOrDefault("Scheduled")
