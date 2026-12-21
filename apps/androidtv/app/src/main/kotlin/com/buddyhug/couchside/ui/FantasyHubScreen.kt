package com.buddyhug.couchside.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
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
import com.buddyhug.couchside.core.fantasy.AlertCenter
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyState
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.LiveRecap
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MondayRecap
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import java.time.Instant

private enum class HubSection(val label: String) {
    MATCHUP("Matchup & Stats"),
    STANDINGS("🏆 Standings"),
    GAMES("NFL Scoreboard"),
    FEED("📢 Commish & Feed"),
}

private enum class RosterViewMode(val label: String) {
    HEAD_TO_HEAD("You vs Opp"),
    MY_TEAM("My Lineup"),
    OPPONENT("Opponent"),
}

/**
 * Dedicated full-screen Chillio frosted-glass Fantasy Stats & Commissioner's Room page:
 * live matchup scoreboard, Quick-Tune NFL strip, Head-to-Head position breakdown,
 * pinned Commissioner's Room updates, League Standings, NFL Scoreboard, and Live Feed.
 * All setup/configuration lives cleanly in Settings -> Fantasy.
 */
@Composable
fun FantasyHubScreen(
    model: AppModel,
    fantasy: FantasyModel,
    focus: FocusMemory,
    tabKey: String,
    navigator: Navigator,
    onOpenFantasySettings: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val state by fantasy.store.state.collectAsState()
    var section by remember { mutableStateOf(HubSection.MATCHUP) }
    var rosterMode by remember { mutableStateOf(RosterViewMode.HEAD_TO_HEAD) }

    LaunchedEffect(fantasy.paired) {
        if (fantasy.paired) {
            fantasy.refreshCommissionerPosts()
            fantasy.refreshStandings()
        }
    }

    val matchup = state.matchup
    val activeTeam = NflTeamThemes.byCode(fantasy.settings.nflTeamTheme)
    val inactiveAlert = remember(matchup) { matchup?.let { AlertCenter.inactivesAlert(it, Instant.now()) } }
    val mondayRecap = remember(matchup) { matchup?.let { MondayRecap.of(it) } }
    val liveRecap = remember(matchup, state.changes) { matchup?.let { LiveRecap.of(it, state.changes) } }
    val quickGames = remember(state.games, matchup, state.matches) {
        state.games.values
            .filter { it.status != GameStatus.Final && state.matchesFor(it.id).isNotEmpty() }
            .sortedWith(
                compareByDescending<Game> { it.redZone }
                    .thenByDescending { matchup?.me?.startersIn(it.id)?.size ?: 0 }
                    .thenByDescending { it.status == GameStatus.Live },
            )
            .take(8)
    }

    fun tuneGame(gameId: String) {
        val match = state.matchesFor(gameId).firstOrNull() ?: return
        scope.launch {
            val (source, channel) = model.resolveMatch(match) ?: return@launch
            navigator.push(
                Screen.Player(
                    source.id,
                    listOf(channel),
                    0,
                    onChannel = {},
                ),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Palette.panel.copy(alpha = 0.78f),
                        Color(0xFF060910),
                        Color(0xFF04060A),
                    ),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(top = 86.dp),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item("hero") {
                FantasyHeroScoreboard(
                    matchup = matchup,
                    link = state.link,
                    paired = fantasy.paired,
                    activeTeam = activeTeam,
                    commishCount = fantasy.commissionerPosts.size,
                    onOpenCommish = { navigator.push(Screen.CommissionerRoom) },
                    onOpenThemes = { navigator.push(Screen.NflThemes) },
                    onOpenLeagues = { navigator.push(Screen.Leagues) },
                    onOpenPair = { onOpenFantasySettings() },
                )
            }

            // Quick-Tune NFL Games Strip: 1-click jump from Fantasy stats straight into live games with your starters.
            if (quickGames.isNotEmpty()) {
                item("quick-tune-strip") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "QUICK-TUNE LIVE GAMES",
                            color = Color(0xFF9AA8BE),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.2.sp,
                        )
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(quickGames, key = { "qt:${it.id}" }) { g ->
                                val yours = matchup?.me?.startersIn(g.id)?.size ?: 0
                                val shape = RoundedCornerShape(14.dp)
                                Surface(
                                    onClick = { tuneGame(g.id) },
                                    shape = ClickableSurfaceDefaults.shape(shape),
                                    scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.03f, pressedScale = 0.98f),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (g.redZone) Palette.hot.copy(alpha = 0.22f) else Color(0x99141B29),
                                        focusedContainerColor = Color.White,
                                        contentColor = Color.White,
                                        focusedContentColor = Color.Black,
                                    ),
                                    border = ClickableSurfaceDefaults.border(
                                        border = Border(BorderStroke(1.dp, if (g.redZone) Palette.hot else Color(0x28FFFFFF)), shape = shape),
                                        focusedBorder = Border(BorderStroke(2.dp, Palette.accent), shape = shape),
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            "${g.away.abbr} ${g.awayScore} @ ${g.home.abbr} ${g.homeScore}",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                        )
                                        if (g.redZone) {
                                            Text("🔴 RZ", color = Palette.hot, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                        if (yours > 0) {
                                            Text("$yours YOURS", color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        Text("▶ Watch", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item("section-pills") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(HubSection.entries, key = { it.name }) { item ->
                            val selected = section == item
                            Surface(
                                onClick = { section = item },
                                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.04f, pressedScale = 0.98f),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = if (selected) Palette.accent else Color(0x99121826),
                                    focusedContainerColor = Color.White,
                                    contentColor = if (selected) Color.Black else Color.White,
                                    focusedContentColor = Color.Black,
                                ),
                            ) {
                                Text(
                                    item.label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                                )
                            }
                        }
                    }
                    HubToggleChip(
                        label = "⚙ Fantasy Settings",
                        selected = false,
                        onClick = onOpenFantasySettings,
                    )
                }
            }

            when (section) {
                HubSection.MATCHUP -> {
                    if (matchup == null) {
                        item("no-matchup") {
                            HubGlassCard {
                                Text("No live matchup loaded yet", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    if (fantasy.paired) "Waiting for your bridge snapshot, or switch leagues above."
                                    else "Open Settings to connect and pair your Fantasy Bridge.",
                                    color = Palette.mute,
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    } else {
                        if (inactiveAlert != null) {
                            item("inactives-banner") {
                                HubGlassCard {
                                    Text("⚠️ ${inactiveAlert.title}", color = Palette.hot, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Text(inactiveAlert.subtitle, color = Color.White, fontSize = 14.sp)
                                }
                            }
                        }
                        if (mondayRecap != null) {
                            item("monday-recap") {
                                HubGlassCard {
                                    Text("📋 MONDAY RECAP · ${mondayRecap.headline}", color = Palette.gold, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                    val summaryParts = buildList {
                                        mondayRecap.mvp?.let { add("MVP: ${it.name} (${FantasyText.points(it.points)})") }
                                        mondayRecap.dud?.let { add("Dud: ${it.name} (${FantasyText.points(it.points)})") }
                                        mondayRecap.benchRegret?.let {
                                            add("Bench regret: ${it.benchPlayer.name} (+${FantasyText.points(it.extraPoints)} over ${it.starter.name})")
                                        }
                                    }
                                    if (summaryParts.isNotEmpty()) {
                                        Text(summaryParts.joinToString("  ·  "), color = Color(0xFFD8E1EE), fontSize = 13.sp)
                                    }
                                }
                            }
                        } else if (liveRecap != null) {
                            item("live-recap") {
                                HubGlassCard {
                                    Text("⚡ LIVE RECAP", color = Palette.accent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                                    val swingText = liveRecap.biggestSwing?.let {
                                        val sign = if (it.deltaPct > 0) "+" else ""
                                        "Biggest swing: ${it.reason} ($sign${it.deltaPct}% → ${it.toPct}%)"
                                    }
                                    val meta = listOfNotNull(
                                        if (liveRecap.leadChanges > 0) "${liveRecap.leadChanges} lead change${if (liveRecap.leadChanges == 1) "" else "s"}" else null,
                                        swingText,
                                    ).joinToString("  ·  ")
                                    if (meta.isNotEmpty()) Text(meta, color = Color(0xFFD8E1EE), fontSize = 13.sp)
                                }
                            }
                        }
                        if (fantasy.commissionerPosts.isNotEmpty()) {
                            item("commish-pinned-banner") {
                                val top = fantasy.commissionerPosts.first()
                                HubGlassCard {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            "📢 COMMISSIONER'S ROOM  ·  ${top.title}",
                                            color = Palette.gold,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        HubToggleChip(
                                            label = "All Updates (${fantasy.commissionerPosts.size}) →",
                                            selected = false,
                                            onClick = { navigator.push(Screen.CommissionerRoom) },
                                        )
                                    }
                                    Text(
                                        top.body,
                                        color = Color(0xFFD8E1EE),
                                        fontSize = 13.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        item("roster-toggle") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RosterViewMode.entries.forEach { mode ->
                                    val label = when (mode) {
                                        RosterViewMode.HEAD_TO_HEAD -> "⚔ You vs Opp"
                                        RosterViewMode.MY_TEAM -> "${matchup.me.teamName} (${FantasyText.points(matchup.me.points)})"
                                        RosterViewMode.OPPONENT -> "${matchup.opp.teamName} (${FantasyText.points(matchup.opp.points)})"
                                    }
                                    HubToggleChip(
                                        label = label,
                                        selected = rosterMode == mode,
                                        onClick = { rosterMode = mode },
                                    )
                                }
                            }
                        }
                        if (rosterMode == RosterViewMode.HEAD_TO_HEAD) {
                            val pairsCount = maxOf(matchup.me.starters.size, matchup.opp.starters.size)
                            item("h2h-header") {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(matchup.me.teamName.uppercase(), color = Palette.accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                    Text("POSITION MATCHUP", color = Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(matchup.opp.teamName.uppercase(), color = Palette.hot, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                            items(pairsCount, key = { "h2h:$it" }) { idx ->
                                val myP = matchup.me.starters.getOrNull(idx)
                                val oppP = matchup.opp.starters.getOrNull(idx)
                                val slot = myP?.slot ?: oppP?.slot ?: ""
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.weight(1f)) {
                                        if (myP != null) {
                                            HubPlayerRow(
                                                player = myP,
                                                game = state.game(myP.gameId),
                                                mine = true,
                                                canWatch = myP.gameId != null && state.matchesFor(myP.gameId!!).isNotEmpty(),
                                                onWatch = { myP.gameId?.let(::tuneGame) },
                                            )
                                        }
                                    }
                                    Text(
                                        slot,
                                        color = Palette.mute,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                    )
                                    Box(Modifier.weight(1f)) {
                                        if (oppP != null) {
                                            HubPlayerRow(
                                                player = oppP,
                                                game = state.game(oppP.gameId),
                                                mine = false,
                                                canWatch = oppP.gameId != null && state.matchesFor(oppP.gameId!!).isNotEmpty(),
                                                onWatch = { oppP.gameId?.let(::tuneGame) },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            val showOpp = rosterMode == RosterViewMode.OPPONENT
                            val team = if (showOpp) matchup.opp else matchup.me
                            item("starters-header") {
                                Text("Starters", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                            items(team.starters, key = { "st:${team.teamId}:${it.id}" }) { player ->
                                val game = state.game(player.gameId)
                                val canWatch = player.gameId != null && state.matchesFor(player.gameId!!).isNotEmpty()
                                HubPlayerRow(
                                    player = player,
                                    game = game,
                                    mine = !showOpp,
                                    canWatch = canWatch,
                                    onWatch = { player.gameId?.let(::tuneGame) },
                                )
                            }
                            if (team.bench.isNotEmpty()) {
                                item("bench-header") {
                                    Text("Bench & IR", color = Palette.mute, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                }
                                items(team.bench, key = { "bn:${team.teamId}:${it.id}" }) { player ->
                                    val game = state.game(player.gameId)
                                    val canWatch = player.gameId != null && state.matchesFor(player.gameId!!).isNotEmpty()
                                    HubPlayerRow(
                                        player = player,
                                        game = game,
                                        mine = !showOpp,
                                        canWatch = canWatch,
                                        onWatch = { player.gameId?.let(::tuneGame) },
                                    )
                                }
                            }
                        }
                    }
                }

                HubSection.STANDINGS -> {
                    val standingsData = fantasy.leagueStandings
                    if (standingsData == null || standingsData.standings.isEmpty()) {
                        item("no-standings") {
                            HubGlassCard {
                                Text("Loading league standings…", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text("Connect your Fantasy Bridge to view standings and weekly league matchups.", color = Palette.mute, fontSize = 14.sp)
                            }
                        }
                    } else {
                        item("standings-hdr") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "🏆 ${standingsData.leagueName.ifBlank { "League" }} Standings (Top ${standingsData.playoffTeams} make playoffs)",
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (standingsData.isDemo) {
                                    Text(
                                        "DEMO",
                                        color = Palette.gold,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(Palette.gold.copy(alpha = 0.16f))
                                            .padding(horizontal = 10.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        items(standingsData.standings, key = { "strow:${it.teamId}" }) { row ->
                            val isCutLine = row.rank == standingsData.playoffTeams
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Surface(
                                    onClick = {},
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
                                    scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.015f, pressedScale = 0.99f),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = Palette.panel.copy(alpha = 0.86f),
                                        focusedContainerColor = Palette.panelFocused,
                                        contentColor = Palette.text,
                                        focusedContentColor = Color.White,
                                    ),
                                    border = ClickableSurfaceDefaults.border(
                                        border = Border(
                                            BorderStroke(
                                                1.dp,
                                                if (row.playoffSeed) Palette.accent.copy(alpha = 0.4f) else Color(0x1EFFFFFF),
                                            ),
                                        ),
                                        focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
                                    ),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(CircleShape)
                                                .background(if (row.playoffSeed) Palette.accent else Color(0x2EFFFFFF)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "${row.rank}",
                                                color = if (row.playoffSeed) Color.Black else Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                            )
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(row.teamName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                "PF ${FantasyText.points(row.pointsFor)} · PA ${FantasyText.points(row.pointsAgainst)}",
                                                color = Palette.mute,
                                                fontSize = 12.sp,
                                            )
                                        }
                                        if (row.streak.isNotBlank()) {
                                            Text(
                                                row.streak,
                                                color = if (row.streak.startsWith("W")) Palette.accent else Palette.hot,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                        Text(
                                            if (row.ties > 0) "${row.wins}-${row.losses}-${row.ties}" else "${row.wins}-${row.losses}",
                                            color = Color.White,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                        )
                                    }
                                }
                                if (isCutLine && row.rank < standingsData.standings.size) {
                                    Text(
                                        "— PLAYOFF CUT LINE —",
                                        color = Palette.gold,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(start = 12.dp, top = 2.dp),
                                    )
                                }
                            }
                        }
                        if (standingsData.matchups.isNotEmpty()) {
                            item("league-matchups-hdr") {
                                Text("Week ${standingsData.week} Around the League", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                            val mRows = standingsData.matchups.chunked(2)
                            items(mRows.size, key = { "lm:$it" }) { idx ->
                                val chunk = mRows[idx]
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    for (m in chunk) {
                                        Box(Modifier.weight(1f)) {
                                            HubGlassCard {
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text(m.homeTeam, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(FantasyText.points(m.homePoints), color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                                }
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text(m.awayTeam, color = Color(0xFFC8D2E2), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(FantasyText.points(m.awayPoints), color = Palette.hot, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                                }
                                            }
                                        }
                                    }
                                    if (chunk.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                HubSection.GAMES -> {
                    val games = state.games.values.sortedWith(
                        compareBy<Game> {
                            when (it.status) {
                                GameStatus.Live -> 0
                                GameStatus.Half -> 1
                                GameStatus.Pre -> 2
                                else -> 3
                            }
                        }.thenBy { it.kickoff.orEmpty() },
                    )
                    if (games.isEmpty()) {
                        item("no-games") {
                            HubGlassCard {
                                Text("No NFL games in snapshot yet", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                Text("Games appear here automatically when your Fantasy Bridge connects.", color = Palette.mute, fontSize = 14.sp)
                            }
                        }
                    } else {
                        val rows = games.chunked(2)
                        items(rows.size, key = { "g-row:$it" }) { idx ->
                            val chunk = rows[idx]
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                for (g in chunk) {
                                    val canWatch = state.matchesFor(g.id).isNotEmpty()
                                    val myCount = matchup?.me?.startersIn(g.id)?.size ?: 0
                                    val oppCount = matchup?.opp?.startersIn(g.id)?.size ?: 0
                                    Box(Modifier.weight(1f)) {
                                        HubGameCard(
                                            game = g,
                                            myStarters = myCount,
                                            oppStarters = oppCount,
                                            canWatch = canWatch,
                                            onWatch = { tuneGame(g.id) },
                                        )
                                    }
                                }
                                if (chunk.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                HubSection.FEED -> {
                    item("commish-preview-header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("🏛️ Commissioner's Room", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            HubToggleChip(
                                label = "Open Full Room →",
                                selected = false,
                                onClick = { navigator.push(Screen.CommissionerRoom) },
                            )
                        }
                    }
                    val topPosts = fantasy.commissionerPosts.take(3)
                    if (topPosts.isEmpty()) {
                        item("commish-empty") {
                            HubGlassCard {
                                Text("No commissioner updates yet.", color = Palette.mute, fontSize = 14.sp)
                            }
                        }
                    } else {
                        items(topPosts, key = { "cp:${it.id}" }) { post ->
                            CommissionerPostCard(post)
                        }
                    }

                    item("live-feed-header") {
                        Text("⚡ Live Scoring & League Chat", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    }
                    val recentChanges = state.changes.take(8)
                    val recentChat = state.chat.takeLast(6).reversed()
                    if (recentChanges.isEmpty() && recentChat.isEmpty()) {
                        item("feed-empty") {
                            HubGlassCard {
                                Text("Scoring plays and league chat messages will stream here live.", color = Palette.mute, fontSize = 14.sp)
                            }
                        }
                    } else {
                        items(recentChanges, key = { "chg:${it.playerId}:${it.at.toEpochMilli()}" }) { chg ->
                            HubGlassCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "${chg.name} (${chg.pos} · ${chg.nflTeam})",
                                        color = Color.White,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    val sign = if (chg.delta >= 0) "+" else ""
                                    Text(
                                        "$sign${FantasyText.points(chg.delta)} pts  →  ${FantasyText.points(chg.points)}",
                                        color = if (chg.mine) Palette.accent else Palette.hot,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                        items(recentChat, key = { "chat:${it.id}" }) { msg ->
                            HubGlassCard {
                                Text(
                                    "💬 ${msg.userName}: ${msg.text}",
                                    color = Color(0xFFDCE5F2),
                                    fontSize = 14.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FantasyHeroScoreboard(
    matchup: Matchup?,
    link: BridgeLink,
    paired: Boolean,
    activeTeam: NflTeamTheme,
    commishCount: Int,
    onOpenCommish: () -> Unit,
    onOpenThemes: () -> Unit,
    onOpenLeagues: () -> Unit,
    onOpenPair: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(
                        Palette.accent.copy(alpha = 0.22f),
                        Color(0xD90E1420),
                        Palette.accent2.copy(alpha = 0.16f),
                    ),
                ),
            )
            .padding(24.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val liveColor = when (link) {
                        BridgeLink.Live -> Palette.accent
                        BridgeLink.Connecting -> Palette.gold
                        else -> Palette.mute
                    }
                    Box(Modifier.size(9.dp).clip(CircleShape).background(liveColor))
                    Text(
                        matchup?.let { "${it.leagueName.ifBlank { "Fantasy League" }} · Week ${it.week}" }
                            ?: "Couchside Fantasy Hub",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    "Theme: ${activeTeam.fullName}",
                    color = Palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (matchup != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(matchup.me.teamName, color = Palette.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(FantasyText.points(matchup.me.points), color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold)
                        Text(
                            "Proj ${FantasyText.points(matchup.me.projectedFinal)} · ${matchup.me.yetToPlay} left",
                            color = Palette.mute,
                            fontSize = 13.sp,
                        )
                    }
                    Text("VS", color = Palette.dim, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(horizontal = 20.dp))
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(matchup.opp.teamName, color = Palette.hot, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(FantasyText.points(matchup.opp.points), color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.ExtraBold)
                        Text(
                            "Proj ${FantasyText.points(matchup.opp.projectedFinal)} · ${matchup.opp.yetToPlay} left",
                            color = Palette.mute,
                            fontSize = 13.sp,
                        )
                    }
                }

                val myProj = matchup.me.projectedFinal.coerceAtLeast(matchup.me.points).coerceAtLeast(1.0)
                val oppProj = matchup.opp.projectedFinal.coerceAtLeast(matchup.opp.points).coerceAtLeast(1.0)
                val myShare = (myProj / (myProj + oppProj)).toFloat().coerceIn(0.08f, 0.92f)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x33FFFFFF)),
                ) {
                    Box(Modifier.fillMaxHeight().weight(myShare).background(Palette.accent))
                    Box(Modifier.fillMaxHeight().weight(1f - myShare).background(Palette.hot))
                }
            } else {
                Text(
                    if (paired) "Connected to your bridge — matchup will appear as soon as the snapshot arrives."
                    else "Pair your Fantasy Bridge to unlock live matchups, rosters, NFL scoreboards, and Commissioner updates.",
                    color = Color(0xFFD0DAE8),
                    fontSize = 15.sp,
                )
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item("qa-commish") {
                    HubToggleChip(
                        label = if (commishCount > 0) "🏛️ Commissioner's Room ($commishCount)" else "🏛️ Commissioner's Room",
                        selected = false,
                        onClick = onOpenCommish,
                    )
                }
                item("qa-themes") {
                    HubToggleChip(
                        label = "🎨 NFL Team Themes",
                        selected = false,
                        onClick = onOpenThemes,
                    )
                }
                if (paired) {
                    item("qa-leagues") {
                        HubToggleChip(label = "🏆 Switch League", selected = false, onClick = onOpenLeagues)
                    }
                } else {
                    item("qa-pair") {
                        HubToggleChip(label = "🔗 Pair TV", selected = true, onClick = onOpenPair)
                    }
                }
            }
        }
    }
}

@Composable
private fun HubToggleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.04f, pressedScale = 0.98f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) Palette.accent else Color(0xB3141B29),
            focusedContainerColor = Color.White,
            contentColor = if (selected) Color.Black else Color.White,
            focusedContentColor = Color.Black,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color(0x2EFFFFFF))),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
        ),
    ) {
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun HubGlassCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.panel.copy(alpha = 0.85f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        content()
    }
}

@Composable
private fun HubPlayerRow(
    player: FantasyPlayer,
    game: Game?,
    mine: Boolean,
    canWatch: Boolean,
    onWatch: () -> Unit,
) {
    val dotColor = when (player.state) {
        PlayerState.RedZone -> Palette.hot
        PlayerState.Live -> Palette.accent
        PlayerState.Pre -> Palette.accent2
        else -> Palette.dim
    }
    Surface(
        onClick = { if (canWatch) onWatch() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.015f, pressedScale = 0.99f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Palette.panel.copy(alpha = 0.86f),
            focusedContainerColor = Palette.panelFocused,
            contentColor = Palette.text,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(
                    1.dp,
                    if (player.state == PlayerState.RedZone) Palette.hot.copy(alpha = 0.6f) else Color(0x1EFFFFFF),
                ),
            ),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(46.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0x24FFFFFF))
                    .padding(vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(player.slot.ifBlank { player.pos }, color = Palette.mute, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(player.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(player.nflTeam, color = Palette.mute, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (player.state == PlayerState.RedZone) {
                        Text("RED ZONE", color = Palette.hot, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    if (!player.injuryStatus.isNullOrBlank()) {
                        Text(player.injuryStatus!!, color = Palette.gold, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                val sub = buildString {
                    if (!player.line.isNullOrBlank()) append(player.line)
                    if (game != null) {
                        if (isNotEmpty()) append(" · ")
                        append("${game.away.abbr} ${game.awayScore} @ ${game.home.abbr} ${game.homeScore}")
                        if (game.isOn && !game.clock.isNullOrBlank()) append(" (Q${game.quarter ?: 1} ${game.clock})")
                    }
                }
                if (sub.isNotEmpty()) {
                    Text(sub, color = Palette.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (canWatch) {
                Text(
                    "▶ Watch",
                    color = Palette.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Palette.accent.copy(alpha = 0.16f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            Text(
                FantasyText.points(player.points),
                color = if (mine) Palette.accent else Palette.hot,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

@Composable
private fun HubGameCard(
    game: Game,
    myStarters: Int,
    oppStarters: Int,
    canWatch: Boolean,
    onWatch: () -> Unit,
) {
    Surface(
        onClick = { if (canWatch) onWatch() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        scale = ClickableSurfaceDefaults.scale(scale = 1f, focusedScale = 1.02f, pressedScale = 0.99f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Palette.panel.copy(alpha = 0.88f),
            focusedContainerColor = Palette.panelFocused,
            contentColor = Palette.text,
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(
                BorderStroke(
                    1.dp,
                    if (game.redZone) Palette.hot.copy(alpha = 0.7f) else Color(0x20FFFFFF),
                ),
            ),
            focusedBorder = Border(BorderStroke(2.dp, Palette.accent)),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        game.redZone -> "🔴 RED ZONE · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                        game.status == GameStatus.Live -> "● LIVE · Q${game.quarter ?: 1} ${game.clock.orEmpty()}"
                        game.status == GameStatus.Half -> "HALFTIME"
                        game.status == GameStatus.Final -> "FINAL"
                        else -> "UPCOMING"
                    },
                    color = if (game.redZone) Palette.hot else if (game.isOn) Palette.accent else Palette.mute,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (canWatch) {
                    Text("▶ Watch", color = Palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${game.away.abbr}  ${game.awayScore}", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text("@", color = Palette.dim, fontSize = 14.sp)
                Text("${game.homeScore}  ${game.home.abbr}", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            if (myStarters > 0 || oppStarters > 0) {
                Text(
                    buildString {
                        if (myStarters > 0) append("$myStarters yours")
                        if (myStarters > 0 && oppStarters > 0) append(" · ")
                        if (oppStarters > 0) append("$oppStarters opp")
                    },
                    color = Palette.accent2,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
