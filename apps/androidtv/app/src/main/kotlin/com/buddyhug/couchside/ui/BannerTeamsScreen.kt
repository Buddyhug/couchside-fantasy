package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.buddyhug.couchside.core.profile.BannerTeam
import com.buddyhug.couchside.core.profile.CustomPage
import com.buddyhug.couchside.core.profile.TeamList
import com.buddyhug.couchside.model.AppModel

private const val LOADING = "Loading teams…"
private const val NO_TEAMS = "Couldn't get the teams. Check that the bridge on your PC is updated and running."

/** Which teams a page's banners follow, and the leagues to pick more from. */
@Composable
internal fun BannerTeamsScreen(slot: Int, model: AppModel, navigator: Navigator) {
    val page = pageAt(slot, model) ?: return
    // One that's turned off stays in the list while this is open, so the remote isn't left on nothing.
    val listed = remember { ArrayList(BannerTeam.STARTING) }
    for (team in page.banners) if (listed.none { it.isSameAs(team) }) listed += team
    val focus = rememberFocusMemory(listed.first().key)
    var note by remember { mutableStateOf<String?>(null) }
    val list by produceState<Result<TeamList>?>(null) { value = result(model.teamList(null)) }

    SettingsLayout(icon = SEARCH_ICON, title = "Teams on ${page.title}", note = note) {
        SettingsSection("Banners") {
            for (team in listed) {
                TeamRow(team, team.title(page.club), page, model, focus) { note = it }
            }
        }
        SettingsSection("Add a team from") {
            for (league in list?.getOrNull()?.leagues.orEmpty()) {
                SettingsRow(league.name, null, null, modifier = Modifier.remembersFocus(focus, "league:${league.id}")) {
                    navigator.push(Screen.PickTeam(slot, league.id, league.name))
                }
            }
        }
    }
    LaunchedEffect(list) {
        note = when {
            list == null -> LOADING
            list?.isFailure == true -> NO_TEAMS
            else -> null
        }
    }
}

/** A league's teams, to put on a page's banners or take off, and all of the league's games as one more. */
@Composable
internal fun PickTeamScreen(screen: Screen.PickTeam, model: AppModel) {
    val page = pageAt(screen.slot, model) ?: return
    val national = screen.league == TeamList.NATIONAL
    val everyGame = BannerTeam(BannerTeam.LEAGUE, screen.name, screen.league)
    val list by produceState<Result<TeamList>?>(null) { value = result(model.teamList(screen.league)) }
    val teams = list?.getOrNull()?.teams.orEmpty().map { BannerTeam(if (national) BannerTeam.NATIONAL else BannerTeam.CLUB, it.name, it.id) }
    val focus = rememberFocusMemory(if (national) BannerTeam.COLOMBIA.key else everyGame.key)
    var note by remember { mutableStateOf<String?>(null) }

    SettingsLayout(icon = SEARCH_ICON, title = screen.name, note = note) {
        if (!national) {
            SettingsSection("The league") {
                TeamRow(everyGame, "Every ${screen.name} game", page, model, focus) { note = it }
            }
        }
        SettingsSection("Teams") {
            // Nothing else here to put the remote on, when the row it was to start on isn't in the list.
            if (national && teams.isNotEmpty()) {
                LaunchedEffect(Unit) { if (teams.none { it.key == focus.key }) focus.moveTo(teams.first().key) }
            }
            for (team in teams) TeamRow(team, team.name, page, model, focus) { note = it }
        }
    }
    LaunchedEffect(list) {
        note = when {
            list == null -> LOADING
            list?.isFailure == true -> NO_TEAMS
            else -> null
        }
    }
}

@Composable
private fun TeamRow(team: BannerTeam, label: String, page: CustomPage, model: AppModel, focus: FocusMemory, say: (String?) -> Unit) {
    val shown = page.banners.any { it.isSameAs(team) }
    SettingsRow(label, null, if (shown) "On" else "Off", modifier = Modifier.remembersFocus(focus, team.key)) {
        if (!shown && page.banners.size >= BannerTeam.MOST) {
            say("${page.title} has ${BannerTeam.MOST} banners, the most it can. Turn one off first.")
        } else {
            model.toggleBanner(page.slot, team)
            say(if (shown) "$label is off ${page.title}." else "$label is on ${page.title}.")
        }
    }
}

private fun pageAt(slot: Int, model: AppModel): CustomPage? = model.profiles.active.pages.firstOrNull { it.slot == slot }

private fun result(list: TeamList?): Result<TeamList> = if (list == null) Result.failure(IllegalStateException()) else Result.success(list)
