package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.hostOfLink
import com.buddyhug.couchside.core.xtream.XtreamCredentials
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.problemText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** What's been typed into the Xtream form. It lives as long as the form is open, and is never saved. */
@Stable
class XtreamForm {
    var link by mutableStateOf("")
    var server by mutableStateOf("")
    var username by mutableStateOf("")
    var password by mutableStateOf("")

    /** The server of a pasted link that had a login in it. */
    var linkHost by mutableStateOf<String?>(null)
}

/** What's been typed into the M3U form. It lives as long as the form is open, and is never saved. */
@Stable
class M3UForm {
    var playlist by mutableStateOf("")
    var guide by mutableStateOf("")
    var name by mutableStateOf("")
    var maxStreams by mutableStateOf<Int?>(null)
}

/** Asks for an Xtream login, checks it with the server, and saves it. */
@Composable
fun AddXtreamScreen(form: XtreamForm, model: AppModel, onEdit: (TextEntry) -> Unit, onAdded: () -> Unit) {
    val focus = rememberFocusMemory("link")
    val connection = rememberConnection()

    FormColumn {
        ScreenTitle("Add an Xtream login")
        SectionHeader("Quickest")
        FieldRow(
            "Paste the M3U link from your provider",
            linkSummary(form),
            onClick = {
                onEdit(TextEntry("The M3U link from your provider", form.link, TextKind.ADDRESS) { text ->
                    form.link = text
                    fill(form, text)
                })
            },
            modifier = Modifier.remembersFocus(focus, "link"),
        )
        Footnote("$PHONE_KEYBOARD If the link has a username and password in it, the fields below fill themselves in.")
        if (form.link.isNotBlank() && form.linkHost == null) {
            ProblemText("Couchside couldn't find a username and password in that link. Type them below, or add the link as an M3U playlist instead.")
        }

        SectionHeader("Or type the login")
        FieldRow(
            "Server, such as http://example.com:8080",
            form.server,
            onClick = {
                onEdit(TextEntry("Server", form.server, TextKind.ADDRESS, hint = "Such as http://example.com:8080") { form.server = it })
            },
            modifier = Modifier.remembersFocus(focus, "server"),
        )
        FieldRow(
            "Username",
            form.username,
            onClick = { onEdit(TextEntry("Username", form.username) { form.username = it }) },
            modifier = Modifier.remembersFocus(focus, "username"),
        )
        FieldRow(
            "Password",
            "•".repeat(minOf(form.password.length, 16)),
            onClick = { onEdit(TextEntry("Password", form.password, TextKind.PASSWORD) { form.password = it }) },
            modifier = Modifier.remembersFocus(focus, "password"),
        )
        Footnote("Couchside keeps the login on this Shield, encrypted, and sends it only to that server.")

        ConnectButton(connection, Modifier.remembersFocus(focus, "connect")) {
            model.addXtreamSource(form.server, form.username, form.password, form.link)
            onAdded()
        }
        connection.problem?.let { ProblemText(it) }
    }
}

/**
 * What the link field shows. A provider's link has the password in it, so the
 * link itself never shows: the field says what was found in it instead.
 */
private fun linkSummary(form: XtreamForm): String = when {
    form.link.isBlank() -> ""
    form.linkHost != null -> "A link from ${form.linkHost}, with its login filled in below"
    else -> hostOfLink(form.link)?.let { "A link from $it" } ?: "Not a link Couchside can read"
}

/** An address as a form shows it. One with a login in it, as a provider's link has, shows only its server. */
private fun shownAddress(text: String): String {
    val login = XtreamCredentials.fromLink(text) ?: return text
    return "A link from ${login.host}, with a login in it"
}

/** Fills in the login from a provider's link, when it has one. */
private fun fill(form: XtreamForm, link: String) {
    val login = XtreamCredentials.fromLink(link)
    form.linkHost = login?.host
    if (login != null) {
        form.server = login.server
        form.username = login.username
        form.password = login.password
    }
}

/**
 * Asks for an M3U playlist and its XMLTV guide, checks them with the server,
 * and saves them as a source. Channels DVR is the usual case.
 */
@Composable
fun AddM3UScreen(form: M3UForm, model: AppModel, onEdit: (TextEntry) -> Unit, onAdded: () -> Unit) {
    val focus = rememberFocusMemory("playlist")
    val connection = rememberConnection()

    FormColumn {
        ScreenTitle("Add an M3U playlist")
        SectionHeader("Addresses")
        FieldRow(
            "Playlist address (.m3u)",
            shownAddress(form.playlist),
            onClick = {
                onEdit(
                    TextEntry(
                        "Playlist address (.m3u)",
                        form.playlist,
                        TextKind.ADDRESS,
                        hint = "Such as http://192.168.1.50:8089/devices/ANY/channels.m3u",
                    ) { form.playlist = it },
                )
            },
            modifier = Modifier.remembersFocus(focus, "playlist"),
        )
        FieldRow(
            "Guide address (XMLTV), if you have one",
            shownAddress(form.guide),
            onClick = {
                onEdit(
                    TextEntry("Guide address (XMLTV)", form.guide, TextKind.ADDRESS, hint = "Leave it empty if you don't have one.") {
                        form.guide = it
                    },
                )
            },
            modifier = Modifier.remembersFocus(focus, "guide"),
        )
        Footnote(
            "For Channels DVR, the playlist address ends in :8089/devices/ANY/channels.m3u. Couchside finds the " +
                "guide by itself on Channels DVR, and when the playlist names one. $PHONE_KEYBOARD",
        )

        SectionHeader("This source")
        FieldRow(
            "Name, such as Channels DVR",
            form.name,
            onClick = { onEdit(TextEntry("Name", form.name, hint = "Such as Channels DVR") { form.name = it }) },
            modifier = Modifier.remembersFocus(focus, "name"),
        )
        ChoiceRow(
            "Streams at a time",
            form.maxStreams?.toString() ?: "Not sure",
            onClick = { form.maxStreams = nextStreamCount(form.maxStreams) },
            modifier = Modifier.remembersFocus(focus, "streams"),
        )
        Footnote("Leave the name empty to use the server's. For Channels DVR, streams at a time is how many tuners it has.")

        ConnectButton(connection, Modifier.remembersFocus(focus, "connect")) {
            model.addM3USource(form.name, form.playlist, form.guide, form.maxStreams)
            onAdded()
        }
        connection.problem?.let { ProblemText(it) }
    }
}

/** Not sure, then 1 to 8, then round again. */
private fun nextStreamCount(current: Int?): Int? = when {
    current == null -> 1
    current >= 8 -> null
    else -> current + 1
}

/** A row whose value changes each time it's clicked. */
@Composable
private fun ChoiceRow(label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth()) { focused ->
        Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Palette.text, fontSize = 17.sp, modifier = Modifier.weight(1f))
            Text(
                value,
                color = if (focused) Palette.accent else Palette.mute,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

/** Checking a new source with its server: whether it's under way, and what went wrong last. */
@Stable
private class Connection(private val scope: CoroutineScope) {
    var checking by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set

    fun start(work: suspend () -> Unit) {
        if (checking) return
        scope.launch {
            checking = true
            problem = null
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = problemText(e)
            } finally {
                checking = false
            }
        }
    }
}

@Composable
private fun rememberConnection(): Connection {
    val scope = rememberCoroutineScope()
    return remember(scope) { Connection(scope) }
}

@Composable
private fun ConnectButton(connection: Connection, modifier: Modifier, work: suspend () -> Unit) {
    ActionButton(
        if (connection.checking) "Checking…" else "Connect",
        onClick = { connection.start(work) },
        modifier = modifier,
        enabled = !connection.checking,
        primary = true,
    )
}
