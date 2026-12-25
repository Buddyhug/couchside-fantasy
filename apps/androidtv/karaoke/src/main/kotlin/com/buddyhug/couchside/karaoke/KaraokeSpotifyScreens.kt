package com.buddyhug.couchside.karaoke

import com.buddyhug.couchside.ui.ActionButton
import com.buddyhug.couchside.ui.FocusFallback
import com.buddyhug.couchside.ui.FocusSurface
import com.buddyhug.couchside.ui.Loading
import com.buddyhug.couchside.ui.LocalOnCream
import com.buddyhug.couchside.ui.Message
import com.buddyhug.couchside.ui.Palette
import com.buddyhug.couchside.ui.QrCode
import com.buddyhug.couchside.ui.RowInk
import com.buddyhug.couchside.ui.ScreenTitle
import com.buddyhug.couchside.ui.Text
import com.buddyhug.couchside.ui.rememberFocusMemory
import com.buddyhug.couchside.ui.remembersFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.fantasy.BridgeHttpException
import com.buddyhug.couchside.core.karaoke.SpotifyPlaylist
import com.buddyhug.couchside.core.karaoke.SpotifySong
import com.buddyhug.couchside.core.karaoke.SpotifyStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val SIGN_OUT = "sign out"
private const val NEW_CODE = "new code"
private const val TRY_AGAIN = "try again"

/** How often the TV asks whether the phone has finished signing in. */
private const val SIGN_IN_POLL_MS = 3_000L

/** A sign-in link works for ten minutes; a new code comes a little before that. */
private const val LINK_MS = 9 * 60_000L

/**
 * Your Spotify playlists, to take a song's name from. Spotify doesn't let its music be used for karaoke,
 * so the name goes to Add a song, which looks in the songs folder and on YouTube.
 */
@Composable
internal fun SpotifyPlaylistsScreen(screen: Screen.KaraokeSpotify, bridge: KaraokeBridge, navigator: Navigator) {
    var status by remember { mutableStateOf<SpotifyStatus?>(null) }
    var link by remember { mutableStateOf<String?>(null) }
    var playlists by remember { mutableStateOf<List<SpotifyPlaylist>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val focus = rememberFocusMemory(null)

    // Where the remote starts: on the button of whatever is showing, or on the first playlist.
    // Coming back from a playlist, it's still on that one.
    val shown = playlists
    val start = when {
        problem != null -> TRY_AGAIN
        shown != null -> shown.firstOrNull()?.id ?: SIGN_OUT
        link != null -> NEW_CODE
        else -> null
    }
    LaunchedEffect(start) {
        if (start != null && shown?.any { it.id == focus.key } != true) focus.moveTo(start)
    }

    LaunchedEffect(attempt) {
        problem = null
        link = null
        playlists = null
        try {
            status = bridge.spotifyStatus()
            var shownFor = LINK_MS
            while (status?.state == "signed_out") {
                if (shownFor >= LINK_MS) {
                    link = bridge.spotifyConnect()
                    shownFor = 0
                }
                delay(SIGN_IN_POLL_MS)
                shownFor += SIGN_IN_POLL_MS
                status = bridge.spotifyStatus()
            }
            if (status?.ready == true) playlists = bridge.spotifyPlaylists()
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }

    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        ScreenTitle("Your Spotify playlists", "Karaoke · pick a song to look for")
        val lists = playlists
        val url = link
        when {
            problem != null -> {
                Message(problem.orEmpty())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Try again", onClick = { attempt++ }, primary = true, modifier = Modifier.remembersFocus(focus, TRY_AGAIN))
                }
            }
            status?.off == true -> Message(status?.problem ?: "Spotify isn't set up on the bridge.")
            lists == null && url != null -> Row(verticalAlignment = Alignment.Top) {
                QrCode(url, Modifier.size(230.dp))
                Spacer(Modifier.width(32.dp))
                Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Message("Scan this with your phone's camera, then sign in to Spotify and allow Couchside to see your playlists.")
                    Message("Your phone needs to be on your Tailscale network, as when you paired this TV.")
                    Message(if (status?.ready == true) "Signed in. Reading your playlists…" else "Waiting for your phone…")
                    // For a code that has gone stale, and so the remote has something to rest on.
                    ActionButton("New code", onClick = { attempt++ }, modifier = Modifier.remembersFocus(focus, NEW_CODE))
                }
            }
            lists == null -> Loading("Reading your playlists…")
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (lists.isEmpty()) "This Spotify account has no playlists." else "From Spotify", color = Palette.mute, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    ActionButton("Sign out of Spotify", onClick = {
                        scope.launch {
                            try {
                                bridge.spotifyDisconnect()
                                attempt++
                            } catch (e: BridgeHttpException) {
                                problem = e.message
                            }
                        }
                    }, modifier = Modifier.remembersFocus(focus, SIGN_OUT))
                }
                Spacer(Modifier.height(10.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(lists, key = { it.id }) { list ->
                        NameRow(list.name, list.line, Modifier.remembersFocus(focus, list.id)) {
                            navigator.push(Screen.KaraokeSpotifySongs(list.id, list.name) { search ->
                                screen.onPick(search)
                                // Out of the playlist and the list of them, back to Add a song.
                                navigator.pop()
                                navigator.pop()
                            })
                        }
                    }
                }
            }
        }
    }
}

/** The songs on one Spotify playlist. */
@Composable
internal fun SpotifySongsScreen(screen: Screen.KaraokeSpotifySongs, bridge: KaraokeBridge, navigator: Navigator) {
    var songs by remember { mutableStateOf<List<SpotifySong>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val focus = rememberFocusMemory(null)
    LaunchedEffect(screen.id) {
        try {
            songs = bridge.spotifySongs(screen.id)
        } catch (e: BridgeHttpException) {
            problem = e.message
        }
    }
    Column(Modifier.fillMaxSize().padding(start = 96.dp, end = 96.dp, top = 48.dp, bottom = 24.dp)) {
        ScreenTitle(screen.name, "Spotify playlist · pick a song to look for")
        val found = songs
        when {
            problem != null || found?.isEmpty() == true -> {
                Message(problem ?: "There are no songs on this playlist.")
                Row { ActionButton("Back to playlists", onClick = { navigator.pop() }, primary = true, modifier = Modifier.remembersFocus(focus, "back")) }
                FocusFallback(focus, setOf("back"), "back")
            }
            found == null -> Loading("Reading the playlist…")
            else -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    itemsIndexed(found) { i, song ->
                        NameRow(song.title, song.artist, Modifier.remembersFocus(focus, "song:$i")) { screen.onPick(song.search) }
                    }
                }
                FocusFallback(focus, "song:0") { it.startsWith("song:") }
            }
        }
    }
}

@Composable
private fun NameRow(name: String, under: String, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), color = Palette.card) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
            Text(name, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (under.isNotBlank()) Text(under, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (LocalOnCream.current) RowInk.text else Palette.mute)
        }
    }
}
