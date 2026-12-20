package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.buddyhug.couchside.core.fantasy.BridgeHttp
import com.buddyhug.couchside.core.fantasy.SleeperAccount

/**
 * Typing this TV's Sleeper username (docs/bridge-api.md, `/device/sleeper`). Sleeper needs
 * no sign-in, only the name. The name is checked here first, as the bridge would, then
 * [onSave] gets it; empty goes back to the bridge's `SLEEPER_USERNAME`.
 */
internal fun sleeperUsernameEntry(account: SleeperAccount, onSave: (String) -> Unit): TextEntry = TextEntry(
    title = "Your Sleeper username",
    initial = if (account.own) account.username.orEmpty() else "",
    hint = when {
        account.own -> "Leave it empty to stop using Sleeper on this TV, or to go back to the bridge's username."
        account.source == "bridge" -> "The bridge uses ${account.username} for now. Type yours to follow your own Sleeper leagues. No password."
        else -> "Sleeper needs no password, only the username you sign in with."
    },
    onDone = { typed ->
        BridgeHttp.sleeperUsernameProblem(typed)?.let { throw EntryProblem(it) }
        onSave(typed)
    },
)

/** What to say once the bridge has the new username. */
internal fun sleeperSaved(account: SleeperAccount): String = when {
    account.username.isNullOrBlank() -> "This TV doesn't use Sleeper now"
    account.own -> "Sleeper: ${account.username}. Follow another team adds its leagues."
    else -> "Back to the bridge's Sleeper username, ${account.username}"
}

/** The entry screen over the player, in a window of its own so the player's keys stay out of it. */
@Composable
internal fun TextEntryDialog(entry: TextEntry, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Palette.background.copy(alpha = 0.94f))) {
            TextEntryScreen(entry, onClose = onClose)
        }
    }
}
