package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.buddyhug.couchside.core.sports.GameCard
import com.buddyhug.couchside.core.sports.SportsColors
import com.buddyhug.couchside.core.sports.SportsRow
import com.buddyhug.couchside.core.sports.SportsTeam

/** The opponents' color on the Sports tab. */
internal val SPORTS_OPP = Color(0xFFFF8FA3)
private val SOFT = Color(0xFFB9C2D0)
private val LOGO_DISC = Color(0xFFF4F6FA)
private val INK = Color(0xFF0A0D14)

/** Three fit across a TV, with the edge of a fourth. */
private val CARD_WIDTH = 280.dp
private val CARD_HEIGHT = 156.dp

internal fun argb(color: Long?): Color? = color?.let { Color(it) }

/** A team's logo on a light disc, so dark logos read on any color; its letters on its own color until the logo loads, or if it can't. */
@Composable
internal fun TeamCrest(team: SportsTeam, size: Dp, modifier: Modifier = Modifier) {
    var loaded by remember(team.logo) { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(if (loaded) LOGO_DISC else argb(SportsColors.argb(team.color)) ?: Palette.panelFocused)
            .border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            val letters = team.abbr.take(4)
            val own = argb(SportsColors.argb(team.color))
            Text(
                letters,
                color = if (own != null && own.luminance() > 0.5f) INK else Color.White,
                fontSize = (size.value * if (letters.length <= 2) 0.38f else if (letters.length == 3) 0.31f else 0.25f).sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
            )
        }
        team.logo?.let { link ->
            AsyncImage(
                model = link,
                contentDescription = null,
                onSuccess = { loaded = true },
                onError = { loaded = false },
                modifier = Modifier.fillMaxSize().padding(size * 0.13f),
            )
        }
    }
}

/**
 * One game on the Sports tab: a big card in the home team's color with a team on each side,
 * and under it when it's on and its channels. The whole card is one button, so OK always
 * does something: [onOpen] plays it or opens its page, holding OK opens its page, and OK
 * twice picks it for Multiview.
 */
@Composable
internal fun SportsGameCard(
    row: SportsRow,
    card: GameCard,
    picked: Boolean,
    onOpen: () -> Unit,
    onPage: () -> Unit,
    onMultiview: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val game = row.game
    val color = argb(SportsColors.card(game.home.color) ?: SportsColors.card(game.away.color)) ?: Palette.panel
    Column(Modifier.width(CARD_WIDTH)) {
        FocusSurface(
            onClick = onOpen,
            onLongClick = onPage,
            onDoubleClick = onMultiview,
            shape = RoundedCornerShape(20.dp),
            color = color,
            focusedColor = color,
            modifier = modifier.fillMaxWidth().height(CARD_HEIGHT),
        ) {
            Row(Modifier.fillMaxSize().padding(start = 6.dp, end = 6.dp, top = 38.dp)) {
                CardTeam(game.away)
                Box(Modifier.weight(1f).height(68.dp), contentAlignment = Alignment.Center) { CardMiddle(card) }
                CardTeam(game.home)
            }
            card.pill?.let { text ->
                Text(
                    text,
                    color = if (card.isLive) Color(0xFF1C0007) else Palette.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 9.dp)
                        .widthIn(max = 200.dp)
                        .clip(CircleShape)
                        .background(if (card.isLive) Palette.hot else Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }
            if (row.followed) Text("★", color = Palette.gold, fontSize = 16.sp, modifier = Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 8.dp))
            if (picked) {
                Text(
                    "✓",
                    color = INK, fontSize = 14.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.TopEnd).padding(9.dp).size(22.dp).clip(CircleShape).background(Palette.accent),
                )
            }
        }
        val line = buildAnnotatedString {
            if (card.yours == null && card.theirs == null) append(card.line)
            card.yours?.let {
                withStyle(SpanStyle(color = Palette.accent)) { append("Yours ") }
                append(it)
            }
            card.theirs?.let {
                if (card.yours != null) append("  ")
                withStyle(SpanStyle(color = SPORTS_OPP)) { append("Theirs ") }
                append(it)
            }
        }
        Text(line, color = Palette.text, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        Text(card.where ?: "", color = SOFT, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CardTeam(team: SportsTeam) {
    Column(Modifier.width(88.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        TeamCrest(team, 68.dp)
        val name = team.name.ifBlank { team.abbr }
        Text(
            (team.rank?.let { "#$it " } ?: "") + name,
            color = Palette.text,
            fontSize = if (name.length <= 9) 16.sp else 13.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CardMiddle(card: GameCard) {
    val score = card.score
    if (score == null) {
        Text(card.middle, color = Palette.text, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
        return
    }
    val (away, home) = score
    // Three-digit scores still fit between the logos.
    val size = if (maxOf(away, home) > 99) 23.sp else 29.sp
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$away", color = if (away >= home) Palette.text else SOFT, fontSize = size, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        Box(Modifier.size(width = 7.dp, height = 3.dp).background(Color.White.copy(alpha = 0.5f), CircleShape))
        Text("$home", color = if (home >= away) Palette.text else SOFT, fontSize = size, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

/** A round-ended button. The [primary] one is filled with the accent color. */
@Composable
internal fun PillButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, selected: Boolean = false) {
    val fill = when {
        primary -> Palette.accent
        selected -> Palette.text
        else -> Color(0xFF1A2536)
    }
    FocusSurface(
        onClick = onClick,
        shape = CircleShape,
        color = fill,
        focusedColor = if (primary || selected) fill else Color(0xFF33415A),
        modifier = modifier,
    ) {
        Text(
            label,
            color = if (fill.luminance() > 0.35f) INK else Palette.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
