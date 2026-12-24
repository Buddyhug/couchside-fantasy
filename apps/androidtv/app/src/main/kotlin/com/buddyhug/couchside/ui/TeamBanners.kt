package com.buddyhug.couchside.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsTeam
import com.buddyhug.couchside.core.sports.TeamGames
import com.buddyhug.couchside.model.AppModel
import com.buddyhug.couchside.model.PageBanner
import com.buddyhug.couchside.model.orNull
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

/** Wide banners, two side by side: the next game of each of the page's teams. */
@Composable
internal fun TeamBanners(banners: List<PageBanner>, model: AppModel, navigator: Navigator, focus: FocusMemory) {
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(horizontal = SIDE), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        for (pair in banners.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            for (banner in pair) {
                val games = banner.games
                FocusSurface(
                    onClick = {
                        // Live or coming up with a channel the bridge found: tune it. Otherwise there's nothing to open.
                        val match = games?.channels?.firstOrNull() ?: return@FocusSurface
                        scope.launch {
                            val source = model.source(match.sourceId) ?: return@launch
                            val channel = orNull { model.wholeList(source) }?.findMatch(match) ?: return@launch
                            navigator.push(Screen.Player(source.id, listOf(channel), 0, onChannel = {}))
                        }
                    },
                    modifier = Modifier.weight(1f).height(150.dp).remembersFocus(focus, banner.key),
                    shape = RoundedCornerShape(18.dp),
                    grow = 1.01f,
                ) {
                    BannerFace(banner.title, games, banner.problem)
                }
            }
        }
    }
}

@Composable
private fun BannerFace(title: String, games: TeamGames?, problem: String?) {
    val game = games?.featured
    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 16.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Text(title.uppercase(), color = RowInk.mute, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, maxLines = 1)
        if (game == null) {
            Text(
                if (games == null) problem ?: "Couldn't load the schedule." else "No games in the next few weeks.",
                color = RowInk.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Crest(game.home)
                Text(game.home.displayName.ifBlank { game.home.name }, color = RowInk.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text("vs", color = RowInk.mute, fontSize = 14.sp)
                Text(game.away.displayName.ifBlank { game.away.name }, color = RowInk.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Crest(game.away)
            }
            val channel = games.channels.firstOrNull()?.channelName
            Column {
                Text(
                    TeamGames.when_(game, Instant.now(), ZoneId.systemDefault()),
                    color = RowInk.accent,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    listOfNotNull(game.note, channel?.let { "OK to watch on $it" } ?: "No channel found yet").joinToString(" · "),
                    color = RowInk.mute,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Crest(team: SportsTeam) {
    AsyncImage(model = team.logo, contentDescription = null, modifier = Modifier.size(34.dp))
}
