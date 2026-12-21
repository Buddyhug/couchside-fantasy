package com.buddyhug.couchside.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.SourceKind
import com.buddyhug.couchside.core.fantasy.FantasyGuide
import com.buddyhug.couchside.core.guide.GuideProgram
import com.buddyhug.couchside.core.sports.ScoreBar
import com.buddyhug.couchside.core.sports.ScoreBarMode
import com.buddyhug.couchside.core.sports.SportsBoard
import com.buddyhug.couchside.core.sports.SportsFollows
import com.buddyhug.couchside.core.sports.SportsGame
import com.buddyhug.couchside.core.sports.SportsStatus
import com.buddyhug.couchside.fantasy.FantasyModel
import com.buddyhug.couchside.model.LiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * The score of the game on [channel], in any league, with or without a fantasy matchup. Which
 * game it is comes from the core ([ScoreBar]). Scores wait [delaySec], the spoiler shield's
 * delay, and the bar stays away while the picture is [isBehind] live: it only knows live scores.
 * It comes back for a moment when what [covered] it (the channel banner, a menu strip) goes.
 * It keeps its own state, so other games' scores don't recompose the player.
 */
@Composable
fun SportsScoreBar(
    fantasy: FantasyModel,
    channel: LiveChannel,
    sourceId: String,
    sourceKind: SourceKind,
    program: GuideProgram?,
    delaySec: Int,
    covered: Boolean,
    isBehind: (nowMs: Long) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val mode = fantasy.settings.scoreBar
    val hidden = fantasy.hiddenSportsKeys
    var game by remember { mutableStateOf<SportsGame?>(null) }
    var changed by remember { mutableStateOf(false) }

    LaunchedEffect(fantasy, channel.id, sourceId, program?.title, program?.start, hidden, delaySec) {
        game = null
        fantasy.sports.state.collect { state ->
            val seen = SportsFollows.mask(state, hidden)
            val nflMatches = fantasy.store.state.value.matches
            // Every update waits the same time, so they come through in order.
            launch {
                delay(delaySec * 1000L)
                game = ScoreBar.game(
                    seen,
                    nflMatches,
                    texts = listOf(channel.name, program?.title, program?.summary),
                    current = game?.let(ScoreBar::key),
                ) { FantasyGuide.sourceMatches(it.sourceId, sourceKind, sourceId) && channel.matchesBridge(it) }
            }
        }
    }
    val shown = game ?: return
    LaunchedEffect(ScoreBar.moment(shown), covered) {
        if (covered) return@LaunchedEffect
        changed = true
        delay(if (shown.status == SportsStatus.Final) ScoreBar.FINAL_MS else ScoreBar.CHANGE_MS)
        changed = false
    }
    val behind by produceState(isBehind(SystemClock.elapsedRealtime()), shown.id) {
        while (true) {
            value = isBehind(SystemClock.elapsedRealtime())
            delay(1_000)
        }
    }
    AnimatedVisibility(!covered && !behind && (changed || (mode == ScoreBarMode.Always && shown.isOn)), modifier, enter = fadeIn(), exit = fadeOut()) {
        Bar(shown)
    }
}

@Composable
private fun Bar(game: SportsGame) {
    val c = LocalFantasyColors.current
    val u = LocalOverlayUnits.current
    val shape = RoundedCornerShape(u.dp(14f))
    Row(
        Modifier.height(u.dp(SCOREBUG_HEIGHT)).clip(shape).background(Color(0xD1080A0E)).border(1.dp, c.line, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (team in listOf(game.away, game.home)) {
            Row(Modifier.padding(horizontal = u.dp(16f)), horizontalArrangement = Arrangement.spacedBy(u.dp(10f)), verticalAlignment = Alignment.CenterVertically) {
                Text(team.abbr, color = c.mute, fontSize = u.sp(16f), fontWeight = FontWeight.Bold, maxLines = 1)
                Text("${team.score}", color = c.text, fontSize = u.sp(24f), fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
        Column(Modifier.fillMaxHeight().background(Color(0x0FFFFFFF)).padding(horizontal = u.dp(16f)), verticalArrangement = Arrangement.Center) {
            Text(
                SportsBoard.statusLine(game.copy(downDistance = null), ZoneId.systemDefault()),
                color = if (game.redZone) c.hot else c.text, fontSize = u.sp(15f), fontWeight = FontWeight.Bold, maxLines = 1,
            )
            game.downDistance?.takeIf { game.isOn }?.let { Text(it, color = c.mute, fontSize = u.sp(14f), maxLines = 1) }
        }
    }
}
