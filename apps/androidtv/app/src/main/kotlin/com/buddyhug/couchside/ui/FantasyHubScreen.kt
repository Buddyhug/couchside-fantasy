package com.buddyhug.couchside.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.fantasy.BridgeLink
import com.buddyhug.couchside.core.fantasy.FantasyGuideCard
import com.buddyhug.couchside.core.fantasy.FantasyPage
import com.buddyhug.couchside.core.fantasy.FantasyPlayer
import com.buddyhug.couchside.core.fantasy.FantasyTeam
import com.buddyhug.couchside.core.fantasy.FantasyText
import com.buddyhug.couchside.core.fantasy.Game
import com.buddyhug.couchside.core.fantasy.GameStatus
import com.buddyhug.couchside.core.fantasy.LeagueMoneyText
import com.buddyhug.couchside.core.fantasy.LiveRecap
import com.buddyhug.couchside.core.fantasy.MoneyRule
import com.buddyhug.couchside.core.fantasy.Matchup
import com.buddyhug.couchside.core.fantasy.MondayRecap
import com.buddyhug.couchside.core.fantasy.PlayerState
import com.buddyhug.couchside.core.fantasy.StandingRow
import com.buddyhug.couchside.core.fantasy.StarterLine
import com.buddyhug.couchside.core.fantasy.StarterTag
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.AppModel
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

/** The League row's tiles (mockup's Fantasy page): each opens its section under the row. */
private enum class LeagueTile { STANDINGS, AROUND, MONEY, RECAPS, CHAT, ROSTERS, SCOREBOARD }

/** The page's rows, as [FocusMemory] keeps them, so Back from a game or a tile's screen comes back to it. */
private const val HUB = "hub:"
private const val HERO = "${HUB}matchup"
private val TILE_KEYS = listOf("standings", "around", "money", "recaps", "chat", "rosters", "scores", "commish", "leagues", "themes", "settings").map { "${HUB}tile:$it" }

private fun gameKey(id: String) = "${HUB}game:$id"

private fun starterKey(id: String) = "${HUB}starter:$id"

private enum class RosterViewMode(val label: String) {
    HEAD_TO_HEAD("You vs Opp"),
    MY_TEAM("My Lineup"),
    OPPONENT("Opponent"),
}

/**
 * The Fantasy page, laid out like the Dec 21 mockup: the matchup on top, then the games that
 * matter now (with Watch and Multiview), your starters, heads-up alerts and what's still to
 * play. Standings, recaps, chat, rosters with bench and IR, the scoreboard and the
 * Commissioner's Room sit in one League row lower down; a tile opens its section under it.
 * All setup lives in Settings -> Fantasy.
 */
@Composable
fun FantasyHubScreen(
    model: AppModel,
    fantasy: FantasyModel,
    focus: FocusMemory,
    tabKey: String,
    navigator: Navigator,
    onOpenFantasySettings: () -> Unit = {},
    onOpenSports: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val state by fantasy.store.state.collectAsState()
    var section by rememberSaveable { mutableStateOf<LeagueTile?>(null) }
    var rosterMode by remember { mutableStateOf(RosterViewMode.HEAD_TO_HEAD) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(fantasy.paired) {
        if (fantasy.paired) {
            fantasy.refreshCommissionerPosts()
            fantasy.refreshStandings()
        }
    }

    val matchup = state.matchup
    val activeTeam = NflTeamThemes.byCode(fantasy.settings.nflTeamTheme)
    val zone = remember { ZoneId.systemDefault() }
    val minute by rememberMinuteClock()
    val page = remember(state, minute) { FantasyPage.view(state, minute, zone) }
    val mondayRecap = remember(matchup) { matchup?.let { MondayRecap.of(it) } }
    val liveRecap = remember(matchup, state.changes) { matchup?.let { LiveRecap.of(it, state.changes) } }
    val standingsData = fantasy.leagueStandings
    val myStanding = remember(standingsData, matchup) {
        val me = matchup?.me
        standingsData?.standings?.firstOrNull { me != null && (it.teamId == me.teamId || it.teamName == me.teamName) }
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

    /** Opens the existing 2×2 Live Multiview on the games that matter now, as the Sports tab does. */
    fun multiview(cards: List<FantasyGuideCard>) {
        scope.launch {
            val found = cards.mapNotNull { card -> card.matches.firstNotNullOfOrNull { model.resolveMatch(it) } }
            if (found.isEmpty()) {
                notice = "Couldn't find these games' channels on your sources."
                return@launch
            }
            val sourceId = found.groupingBy { it.first.id }.eachCount().maxBy { it.value }.key
            val channels = found.filter { it.first.id == sourceId }.map { it.second }.distinctBy { it.id }
            val left = cards.size - channels.size
            notice = if (left > 0) "$left game${if (left == 1) " is" else "s are"} on another source and left out of Multiview." else null
            navigator.push(Screen.Player(sourceId, channels, 0, onChannel = {}, multiview = channels.size >= 2))
        }
    }

    val list = rememberLazyListState()
    // What's gone since, such as a game that ended, sends focus to the tab.
    val keys = remember(matchup, page) {
        buildSet {
            addAll(TILE_KEYS)
            if (matchup != null) add(HERO)
            page.focus.forEach { add(gameKey(it.game.id)) }
            page.starters.forEach { add(starterKey(it.player.id)) }
        }
    }
    FocusFallback(focus, keys + setOfNotNull(focus.key?.takeUnless { it.startsWith(HUB) }), tabKey, settled = matchup != null || !fantasy.paired)
    // A section opens under the League row, which is often at the bottom of the screen: bring the row to the top.
    LaunchedEffect(section) {
        if (section != null) list.animateScrollToItem(1 + (if (notice != null) 1 else 0) + (if (matchup != null) 1 else 0))
    }

    fun toggle(tile: LeagueTile) {
        section = if (section == tile) null else tile
    }

    // League money: read from the bridge (and so Yahoo) when its tile opens, never kept.
    var editingRule by remember { mutableStateOf<MoneyRule?>(null) }
    var rulesChanged by remember { mutableStateOf(false) }
    LaunchedEffect(section, fantasy.paired) {
        if (section == LeagueTile.MONEY && fantasy.paired) fantasy.refreshMoney()
    }
    // After editing rules, work the numbers out again once the editor closes.
    LaunchedEffect(editingRule, rulesChanged) {
        if (editingRule == null && rulesChanged) {
            rulesChanged = false
            fantasy.refreshMoney()
        }
    }
    editingRule?.let { rule ->
        val money = fantasy.leagueMoney
        if (money != null) {
            fun change(up: Boolean) {
                val next = rule.stepped(money.rules, up)
                scope.launch {
                    if (fantasy.saveMoneyRule(rule, next)) {
                        fantasy.leagueMoney = fantasy.leagueMoney?.let { it.copy(rules = rule.withValue(it.rules, next)) }
                        rulesChanged = true
                    } else {
                        notice = "Couldn't save that rule. Check the bridge."
                    }
                    editingRule = rule
                }
            }
            val unit = if (rule.isWeek) "1 week" else LeagueMoneyText.usd(rule.step)
            ActionMenu(
                "${rule.label}: ${rule.show(money.rules)}",
                listOf(
                    MenuAction("More (+$unit)") { change(true) },
                    MenuAction("Less (−$unit)") { change(false) },
                    MenuAction("Done") {},
                ),
                onDismiss = { editingRule = null },
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize(),
    ) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().padding(top = 86.dp),
            contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 12.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (matchup != null) {
                item("hero") { MatchupHero(matchup, page.margin, state.link, Modifier.remembersFocus(focus, HERO), onClick = { navigator.push(Screen.Leagues) }) }
            } else {
                item("no-matchup") {
                    HubGlassCard {
                        Text(if (fantasy.paired) "Waiting for your matchup" else "Pair this TV with your league", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(
                            if (fantasy.paired) "It shows up here as soon as your bridge sends it. If it doesn't, try switching leagues, or check that the bridge is running."
                            else "Once it's paired, your score, the games that matter now, your starters and what's still to play show up here.",
                            color = Palette.mute,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        )
                        Box(Modifier.padding(top = 8.dp)) {
                            if (fantasy.paired) {
                                PillButton("Switch leagues", { navigator.push(Screen.Leagues) }, primary = true)
                            } else {
                                PillButton("Pair this TV", onOpenFantasySettings, primary = true)
                            }
                        }
                    }
                }
            }

            notice?.let { text ->
                item("notice") {
                    Text(text, color = Palette.gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (matchup != null) {
                item("matchup-now") {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        // Games that matter now
                        HubColumn(
                            title = "Games that matter now",
                            modifier = Modifier.weight(1.1f),
                            action = page.focus.count { it.matches.isNotEmpty() }.takeIf { it >= 2 }?.let { n ->
                                "Multiview these $n" to { multiview(page.focus.filter { it.matches.isNotEmpty() }) }
                            },
                        ) {
                            if (page.focus.isEmpty()) {
                                HubGlassCard {
                                    Text("None of this matchup's players are on the field right now.", color = Palette.mute, fontSize = 13.sp, lineHeight = 18.sp)
                                }
                            }
                            page.focus.forEach { card ->
                                FocusGameCard(card, Modifier.remembersFocus(focus, gameKey(card.game.id)), onWatch = { tuneGame(card.game.id) })
                            }
                            PillButton("All games", onOpenSports)
                        }
                        // Your starters
                        HubColumn(title = "Your starters", modifier = Modifier.weight(1f)) {
                            page.starters.forEach { line ->
                                val gameId = line.player.gameId
                                StarterRow(
                                    line = line,
                                    canWatch = gameId != null && state.matchesFor(gameId).isNotEmpty() && state.game(gameId)?.isOn == true,
                                    modifier = Modifier.remembersFocus(focus, starterKey(line.player.id)),
                                    onWatch = { gameId?.let(::tuneGame) },
                                )
                            }
                        }
                        // Heads up + Still to play
                        Column(Modifier.weight(0.95f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (page.headsUp.isNotEmpty()) {
                                HubColumn(title = "Heads up") {
                                    page.headsUp.forEach { alert ->
                                        HubGlassCard {
                                            Text(alert.title, color = Palette.text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
                                            Text(alert.body, color = Palette.mute, fontSize = 12.sp, lineHeight = 16.sp)
                                        }
                                    }
                                }
                            }
                            HubColumn(title = "Still to play") {
                                HubGlassCard {
                                    if (page.stillToPlay.isEmpty()) {
                                        Text("Every game with this matchup's players has started.", color = Palette.mute, fontSize = 13.sp, lineHeight = 18.sp)
                                    }
                                    page.stillToPlay.forEach { row ->
                                        Text(
                                            "${row.time} · ${row.card.game.away.abbr} at ${row.card.game.home.abbr}",
                                            color = Palette.text,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(row.who, color = Palette.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item("league-row") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionHeader("League")
                    LazyRow(
                        contentPadding = PaddingValues(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item("t-standings") {
                            LeagueTileCard(
                                Modifier.remembersFocus(focus, "${HUB}tile:standings"),
                                "Standings",
                                myStanding?.let {
                                    val record = if (it.ties > 0) "${it.wins}–${it.losses}–${it.ties}" else "${it.wins}–${it.losses}"
                                    "You are ${FantasyText.ordinal(it.rank)} · $record"
                                } ?: "Playoff picture",
                                selected = section == LeagueTile.STANDINGS,
                            ) { toggle(LeagueTile.STANDINGS) }
                        }
                        item("t-around") {
                            val n = standingsData?.matchups?.size ?: 0
                            LeagueTileCard(
                                Modifier.remembersFocus(focus, "${HUB}tile:around"),
                                "Around the league",
                                if (n > 0) "$n matchup${if (n == 1) "" else "s"} this week" else "Other matchups",
                                selected = section == LeagueTile.AROUND,
                            ) { toggle(LeagueTile.AROUND) }
                        }
                        item("t-money") {
                            LeagueTileCard(
                                Modifier.remembersFocus(focus, "${HUB}tile:money"),
                                "League money",
                                LeagueMoneyText.tileLine(fantasy.leagueMoney),
                                selected = section == LeagueTile.MONEY,
                            ) { toggle(LeagueTile.MONEY) }
                        }
                        item("t-recaps") {
                            LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:recaps"), "Recaps", "Live and Monday", selected = section == LeagueTile.RECAPS) { toggle(LeagueTile.RECAPS) }
                        }
                        item("t-chat") {
                            LeagueTileCard(
                                Modifier.remembersFocus(focus, "${HUB}tile:chat"),
                                "League chat",
                                if (state.unreadChat > 0) "${state.unreadChat} new" else "Chat and scoring plays",
                                selected = section == LeagueTile.CHAT,
                            ) { toggle(LeagueTile.CHAT) }
                        }
                        item("t-rosters") {
                            LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:rosters"), "Rosters, bench & IR", "You vs opponent", selected = section == LeagueTile.ROSTERS) { toggle(LeagueTile.ROSTERS) }
                        }
                        item("t-scores") {
                            LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:scores"), "NFL scoreboard", "Every game this week", selected = section == LeagueTile.SCOREBOARD) { toggle(LeagueTile.SCOREBOARD) }
                        }
                        item("t-commish") {
                            val n = fantasy.commissionerPosts.size
                            LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:commish"), "Commissioner", if (n > 0) "$n update${if (n == 1) "" else "s"}" else "Commissioner's Room", selected = false) {
                                navigator.push(Screen.CommissionerRoom)
                            }
                        }
                        if (fantasy.paired) {
                            item("t-leagues") {
                                LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:leagues"), "Switch leagues", "Pick the team to follow", selected = false) { navigator.push(Screen.Leagues) }
                            }
                        }
                        item("t-themes") {
                            LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:themes"), "Team colors", activeTeam.fullName, selected = false) { navigator.push(Screen.NflThemes) }
                        }
                        item("t-settings") {
                            LeagueTileCard(Modifier.remembersFocus(focus, "${HUB}tile:settings"), "Fantasy settings", "Overlay, alerts, chat", selected = false, onClick = onOpenFantasySettings)
                        }
                    }
                }
            }

            when (section) {
                null -> Unit

                LeagueTile.RECAPS -> {
                    if (matchup == null || (mondayRecap == null && liveRecap == null)) {
                        item("no-recap") {
                            HubGlassCard {
                                Text("Recaps show up once games are on.", color = Palette.mute, fontSize = 14.sp)
                            }
                        }
                    }
                        if (mondayRecap != null) {
                            item("monday-recap") {
                                HubGlassCard {
                                    Text(mondayRecap.headline, color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    val summaryParts = buildList {
                                        mondayRecap.mvp?.let { add("MVP: ${it.name} (${FantasyText.points(it.points)})") }
                                        mondayRecap.dud?.let { add("Dud: ${it.name} (${FantasyText.points(it.points)})") }
                                        mondayRecap.benchRegret?.let {
                                            add("Bench regret: ${it.benchPlayer.name} (+${FantasyText.points(it.extraPoints)} over ${it.starter.name})")
                                        }
                                    }
                                    if (summaryParts.isNotEmpty()) {
                                        Text(summaryParts.joinToString("  ·  "), color = Palette.mute, fontSize = 13.sp)
                                    }
                                }
                            }
                        } else if (liveRecap != null) {
                            item("live-recap") {
                                HubGlassCard {
                                    Text("So far", color = Palette.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    val swingText = liveRecap.biggestSwing?.let {
                                        val sign = if (it.deltaPct > 0) "+" else ""
                                        "Biggest swing: ${it.reason} ($sign${it.deltaPct}%, to ${it.toPct}%)"
                                    }
                                    val meta = listOfNotNull(
                                        if (liveRecap.leadChanges > 0) "${liveRecap.leadChanges} lead change${if (liveRecap.leadChanges == 1) "" else "s"}" else null,
                                        swingText,
                                    ).joinToString("  ·  ")
                                    if (meta.isNotEmpty()) Text(meta, color = Palette.mute, fontSize = 13.sp)
                                }
                            }
                        }
                }

                LeagueTile.ROSTERS -> {
                    if (matchup == null) {
                        item("no-rosters") {
                            HubGlassCard { Text("Rosters show up once your matchup loads.", color = Palette.mute, fontSize = 14.sp) }
                        }
                    } else {
                        item("roster-toggle") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RosterViewMode.entries.forEach { mode ->
                                    val label = when (mode) {
                                        RosterViewMode.HEAD_TO_HEAD -> "Side by side"
                                        RosterViewMode.MY_TEAM -> "${matchup.me.teamName} (${FantasyText.points(matchup.me.points)})"
                                        RosterViewMode.OPPONENT -> "${matchup.opp.teamName} (${FantasyText.points(matchup.opp.points)})"
                                    }
                                    PillButton(label, { rosterMode = mode }, selected = rosterMode == mode)
                                }
                            }
                        }
                        if (rosterMode == RosterViewMode.HEAD_TO_HEAD) {
                            val pairsCount = maxOf(matchup.me.starters.size, matchup.opp.starters.size)
                            item("h2h-header") {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    SectionHeader(matchup.me.teamName)
                                    SectionHeader(matchup.opp.teamName)
                                }
                            }
                            items(pairsCount, key = { "h2h:$it" }) { idx ->
                                val myP = matchup.me.starters.getOrNull(idx)
                                val oppP = matchup.opp.starters.getOrNull(idx)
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
                                SectionHeader("Starters")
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
                                    SectionHeader("Bench and IR")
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

                LeagueTile.STANDINGS -> {
                    if (standingsData == null || standingsData.standings.isEmpty()) {
                        item("no-standings") {
                            HubGlassCard {
                                Text("Loading league standings…", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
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
                                SectionHeader("${standingsData.leagueName.ifBlank { "League" }} standings · top ${standingsData.playoffTeams} make the playoffs")
                                if (standingsData.isDemo) {
                                    Text(
                                        "DEMO",
                                        color = Palette.gold,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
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
                                StandingLine(row, mine = row == myStanding)
                                if (isCutLine && row.rank < standingsData.standings.size) {
                                    SectionHeader("Below here misses the playoffs")
                                }
                            }
                        }
                    }
                }

                LeagueTile.MONEY -> leagueMoneyItems(
                    money = fantasy.leagueMoney,
                    note = fantasy.moneyNote,
                    loading = fantasy.moneyLoading,
                    onRefresh = { scope.launch { fantasy.refreshMoney() } },
                    onEditRule = { editingRule = it },
                )

                LeagueTile.AROUND -> {
                    if (standingsData == null || standingsData.matchups.isEmpty()) {
                        item("no-around") {
                            HubGlassCard { Text("Other matchups in your league show up here once standings load.", color = Palette.mute, fontSize = 14.sp) }
                        }
                    } else {
                            item("league-matchups-hdr") {
                                SectionHeader("Around the league · week ${standingsData.week}")
                            }
                            val mRows = standingsData.matchups.chunked(2)
                            items(mRows.size, key = { "lm:$it" }) { idx ->
                                val chunk = mRows[idx]
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    for (m in chunk) {
                                        Box(Modifier.weight(1f)) {
                                            HubGlassCard {
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text(m.homeTeam, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(FantasyText.points(m.homePoints), color = if (m.homePoints >= m.awayPoints) Palette.text else Palette.dim, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                                }
                                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                    Text(m.awayTeam, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(FantasyText.points(m.awayPoints), color = if (m.awayPoints >= m.homePoints) Palette.text else Palette.dim, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                    if (chunk.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                    }
                }

                LeagueTile.SCOREBOARD -> {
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
                                Text("No NFL games in snapshot yet", color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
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
                                            showLines = fantasy.settings.showLines,
                                            onWatch = { tuneGame(g.id) },
                                        )
                                    }
                                }
                                if (chunk.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                LeagueTile.CHAT -> {
                    item("commish-preview-header") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            SectionHeader("Commissioner's Room")
                            PillButton("Open the room", { navigator.push(Screen.CommissionerRoom) })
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
                        SectionHeader("Scoring and league chat")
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
                                        color = Palette.text,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    val sign = if (chg.delta >= 0) "+" else ""
                                    Text(
                                        "$sign${FantasyText.points(chg.delta)} to ${FantasyText.points(chg.points)}",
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
                                    "${msg.userName}: ${msg.text}",
                                    color = Palette.text,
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


/** The matchup on top of the page. OK switches leagues; being a button also lets the remote come back up to it. */
@Composable
private fun MatchupHero(matchup: Matchup, margin: String?, link: BridgeLink, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, shape = RoundedCornerShape(18.dp), modifier = modifier.fillMaxWidth(), grow = 1.01f) { focused ->
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    listOfNotNull(
                        matchup.leagueName.ifBlank { "Your league" },
                        "Week ${matchup.week}",
                        "Not connected to the bridge".takeIf { link != BridgeLink.Live },
                        "OK to switch leagues".takeIf { focused },
                    ).joinToString(" · "),
                    color = RowInk.mute,
                    fontSize = 12.sp,
                )
                Text(listOfNotNull(margin, "${matchup.winChance}% to win").joinToString(" · "), color = RowInk.mute, fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                HeroSide(matchup.me, RowInk.accent, Alignment.Start, Modifier.weight(1f))
                HeroFact("Projected", "${FantasyText.points(matchup.me.projectedFinal)} – ${FantasyText.points(matchup.opp.projectedFinal)}")
                Spacer(Modifier.width(28.dp))
                HeroFact("Left to play", "${matchup.me.yetToPlay} – ${matchup.opp.yetToPlay}")
                HeroSide(matchup.opp, RowInk.text, Alignment.End, Modifier.weight(1f))
            }
            ProgressBar(matchup.winChance / 100f, Modifier.fillMaxWidth().padding(top = 6.dp))
        }
    }
}

@Composable
private fun HeroSide(team: FantasyTeam, color: Color, side: Alignment.Horizontal, modifier: Modifier) {
    Column(modifier, horizontalAlignment = side) {
        Text(team.teamName, color = RowInk.text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(FantasyText.points(team.points), color = color, fontSize = 38.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HeroFact(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = RowInk.mute, fontSize = 12.sp, lineHeight = 16.sp)
        Text(value, color = RowInk.text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/** A team in the standings. OK does nothing, but the remote can move down the list. */
@Composable
private fun StandingLine(row: StandingRow, mine: Boolean) {
    FocusSurface(onClick = {}, modifier = Modifier.fillMaxWidth(), color = if (mine) Palette.selected else Palette.card) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("${row.rank}", color = if (row.playoffSeed) RowInk.accent else RowInk.dim, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(24.dp))
            Column(Modifier.weight(1f)) {
                Text(row.teamName, color = RowInk.text, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${FantasyText.points(row.pointsFor)} for, ${FantasyText.points(row.pointsAgainst)} against", color = RowInk.mute, fontSize = 12.sp, lineHeight = 16.sp)
            }
            if (row.streak.isNotBlank()) Text(row.streak, color = RowInk.mute, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(
                if (row.ties > 0) "${row.wins}–${row.losses}–${row.ties}" else "${row.wins}–${row.losses}",
                color = RowInk.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun HubGlassCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.card)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
    val note = listOfNotNull(
        "Red zone".takeIf { player.state == PlayerState.RedZone },
        player.injuryStatus?.ifBlank { null },
        player.line?.ifBlank { null },
        game?.let {
            "${it.away.abbr} ${it.awayScoreText} at ${it.home.abbr} ${it.homeScoreText}" +
                if (it.isOn && !it.clock.isNullOrBlank()) ", Q${it.quarter ?: 1} ${it.clock}" else ""
        },
        "OK to watch".takeIf { canWatch },
    ).joinToString(" · ")
    PlayerLine(
        slot = player.slot.ifBlank { player.pos },
        name = player.name,
        note = note,
        points = FantasyText.points(player.points),
        hot = player.state == PlayerState.RedZone,
        mine = mine,
        onClick = { if (canWatch) onWatch() },
    )
}

/** A player as a row: their slot, name, how it's going, and points. The note is red in the red zone. */
@Composable
private fun PlayerLine(slot: String, name: String, note: String, points: String, hot: Boolean, mine: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(9.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(slot, color = RowInk.mute, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.width(32.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = RowInk.text, fontSize = 13.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (note.isNotEmpty()) {
                    Text(note, color = if (hot) RowInk.hot else RowInk.mute, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(points, color = if (mine) RowInk.text else RowInk.mute, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HubGameCard(
    game: Game,
    myStarters: Int,
    oppStarters: Int,
    canWatch: Boolean,
    showLines: Boolean,
    onWatch: () -> Unit,
) {
    FocusSurface(onClick = { if (canWatch) onWatch() }, modifier = Modifier.fillMaxWidth()) {
        GameLine(
            game,
            note = listOfNotNull(
                stakes(myStarters, oppStarters),
                FantasyText.lineText(game).takeIf { showLines },
                "OK to watch".takeIf { canWatch },
            ).joinToString(" · "),
        )
    }
}

private fun stakes(mine: Int, theirs: Int): String? =
    listOfNotNull("$mine yours".takeIf { mine > 0 }, "$theirs theirs".takeIf { theirs > 0 }).joinToString(", ").ifEmpty { null }

/** A game as a row: a badge for each team, the score, and the clock with [note] under it. */
@Composable
private fun GameLine(game: Game, note: String) {
    val zone = remember { ZoneId.systemDefault() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        TeamBadge(game.away.abbr)
        Column(Modifier.weight(1f)) {
            Text(
                if (game.status == GameStatus.Pre) "${game.away.abbr} at ${game.home.abbr}" else "${game.away.abbr} ${game.awayScoreText}, ${game.home.abbr} ${game.homeScoreText}",
                color = RowInk.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                listOfNotNull("Red zone".takeIf { game.redZone }, FantasyText.clock(game, Instant.now(), zone).ifBlank { null }, note.ifEmpty { null }).joinToString(" · "),
                color = if (game.redZone) RowInk.hot else RowInk.mute,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TeamBadge(game.home.abbr)
    }
}

/** An NFL team's letters on its color. */
@Composable
private fun TeamBadge(abbr: String) {
    Box(
        Modifier.size(27.dp).clip(CircleShape).background(lerp(NflTeamThemes.byCode(abbr).primary, Palette.background, 0.45f)).border(1.dp, Color(0xB3FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(abbr, color = Color.White, fontSize = if (abbr.length > 2) 9.sp else 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A titled column on the Fantasy page, with an optional button at its foot. */
@Composable
private fun HubColumn(
    title: String,
    modifier: Modifier = Modifier,
    action: Pair<String, () -> Unit>? = null,
    content: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionHeader(title)
        content()
        action?.let { (label, onClick) -> PillButton(label, onClick) }
    }
}

/** One of the games that matter now: score, clock, red zone, Watch on its best channel, and the players in it. */
@Composable
private fun FocusGameCard(card: FantasyGuideCard, modifier: Modifier, onWatch: () -> Unit) {
    val best = card.bestMatch
    FocusSurface(onClick = { if (best != null) onWatch() }, modifier = modifier.fillMaxWidth()) {
        Column {
            GameLine(card.game, note = stakes(card.mine.size, card.opp.size).orEmpty())
            Column(Modifier.padding(start = 47.dp, end = 12.dp, bottom = 9.dp)) {
                val mine = card.mine.take(4)
                val theirs = card.opp.take(2)
                mine.forEach { GamePlayerLine(it, opponent = false) }
                theirs.forEach { GamePlayerLine(it, opponent = true) }
                val more = card.mine.size + card.opp.size - mine.size - theirs.size
                if (more > 0) Text("and $more more", color = RowInk.mute, fontSize = 12.5.sp, lineHeight = 17.sp)
                Text(
                    if (best != null) "Watch on ${best.channelName}" else "Not on your channels",
                    color = if (best != null) RowInk.accent else RowInk.dim,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun GamePlayerLine(player: FantasyPlayer, opponent: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (opponent) "Theirs: ${player.name}" else player.name,
            color = if (opponent) RowInk.mute else RowInk.text,
            fontSize = 12.5.sp,
            lineHeight = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(FantasyText.points(player.points), color = if (opponent) RowInk.mute else RowInk.text, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold)
    }
}

/** A row of "Your starters". OK watches a game that's on. */
@Composable
private fun StarterRow(line: StarterLine, canWatch: Boolean, modifier: Modifier, onWatch: () -> Unit) {
    val player = line.player
    val tag = when (line.tag) {
        StarterTag.Live -> "Live"
        StarterTag.RedZone -> "Red zone"
        StarterTag.Half -> "Halftime"
        StarterTag.Final -> "Final"
        StarterTag.Out -> "Out"
        StarterTag.Bye -> "On bye"
        StarterTag.Later, StarterTag.None -> line.label.ifEmpty { null }
    }
    PlayerLine(
        slot = player.slot.ifBlank { player.pos },
        name = player.name,
        note = listOfNotNull(tag, player.line?.ifBlank { null }).joinToString(" · "),
        points = if (line.tag == StarterTag.Later || line.tag == StarterTag.None) "–" else FantasyText.points(player.points),
        hot = line.tag == StarterTag.RedZone || line.tag == StarterTag.Out,
        mine = true,
        modifier = modifier,
        onClick = { if (canWatch) onWatch() },
    )
}

/** A tile in the League row. [selected] while its section is open under the row. */
@Composable
private fun LeagueTileCard(modifier: Modifier, title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    FocusSurface(
        onClick = onClick,
        modifier = modifier.width(164.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) Palette.selected else Palette.card,
    ) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = RowInk.text, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = if (selected) RowInk.accent else RowInk.mute, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
