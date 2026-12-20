package com.buddyhug.couchside.ui

import androidx.compose.runtime.Composable
import com.buddyhug.couchside.core.fantasy.EspnLeague
import com.buddyhug.couchside.core.fantasy.EspnLeagueHttp
import com.buddyhug.couchside.fantasy.FantasyModel

/**
 * Typing a public ESPN league (docs/bridge-api.md, `/device/espn`): its number, or a link
 * pasted from ESPN's site. It's checked here first, as the bridge would, then [onFound] gets
 * it to look up the league's teams.
 */
internal fun espnLeagueEntry(onFound: (String) -> Unit): TextEntry = TextEntry(
    title = "Your ESPN league",
    initial = "",
    kind = TextKind.ADDRESS,
    hint = "Its ID, or the link to it from ESPN, such as fantasy.espn.com/football/league?leagueId=123456. " +
        "Public leagues only for now: no sign-in. $PHONE_KEYBOARD",
    onDone = { typed ->
        EspnLeagueHttp.problem(typed)?.let { throw EntryProblem(it) }
        onFound(typed)
    },
)

/** What to say once the bridge has the league. Names are shown as text. */
internal fun espnSaved(league: EspnLeague, followed: Boolean): String = if (followed) {
    "Following ${league.label}"
} else {
    "Added ${league.label}. Follow another team picks it once you follow fewer than 8."
}

/**
 * The teams of the ESPN league in [FantasyModel.espnPick], to pick this TV's. Picking one
 * saves the league with it; [onResult] gets what to say.
 */
@Composable
internal fun EspnTeamPicker(fantasy: FantasyModel, onResult: (title: String, subtitle: String) -> Unit) {
    val pick = fantasy.espnPick ?: return
    val league = pick.league
    ActionMenu(
        title = "Your team in ${league.name?.ifBlank { null } ?: "ESPN league ${league.espnId}"}",
        actions = league.teams.map { team ->
            MenuAction(team.label) {
                fantasy.saveEspnLeague(league.espnId, team.team) { result ->
                    result.fold(
                        { (saved, followed) -> onResult("ESPN league added", espnSaved(saved, followed)) },
                        { onResult("ESPN league not added", it.message ?: "Try again in a moment") },
                    )
                }
            }
        },
        onDismiss = { fantasy.closeEspnPick() },
        focused = pick.start,
    )
}
