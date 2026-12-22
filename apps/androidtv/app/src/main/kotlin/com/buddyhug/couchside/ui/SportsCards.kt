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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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
private val LOGO_DISC = Color(0xFFF4F6FA)
private val INK = Color(0xFF0A0D14)

/** Three fit across a TV, with the edge of a fourth. */
private val CARD_WIDTH = 246.dp
private val CARD_HEIGHT = 134.dp
private val TOP_HEIGHT = 158.dp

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
                fontWeight = FontWeight.Bold,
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
 * One game on the Sports tab: see-through like the app's other cards, with a glow of each team's
 * color behind it, and cream with the remote on it. The whole card is one button, so OK always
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
    FocusSurface(
        onClick = onOpen,
        onLongClick = onPage,
        onDoubleClick = onMultiview,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.width(CARD_WIDTH).height(CARD_HEIGHT),
    ) { focused ->
        GameCardFace(row, card, focused, note = card.where, crest = 44.dp, picked = picked) { WhoIsInIt(card, focused) }
    }
}

/** The day's top game, across the whole screen over the rows of cards. It does what its card does. */
@Composable
internal fun TopGameCard(
    row: SportsRow,
    card: GameCard,
    picked: Boolean,
    onOpen: () -> Unit,
    onPage: () -> Unit,
    onMultiview: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    FocusSurface(
        onClick = onOpen,
        onLongClick = onPage,
        onDoubleClick = onMultiview,
        shape = RoundedCornerShape(18.dp),
        grow = 1.01f,
        modifier = modifier.fillMaxWidth().height(TOP_HEIGHT),
    ) { focused ->
        GameCardFace(row, card, focused, note = card.where, crest = 70.dp, picked = picked, large = true) { WhoIsInIt(card, focused) }
    }
}

/** The fantasy starters in a game, or its time when there are none. */
@Composable
private fun WhoIsInIt(card: GameCard, focused: Boolean) {
    val yours = RowInk.accent
    val theirs = if (focused) RowInk.hot else SPORTS_OPP
    Text(
        buildAnnotatedString {
            if (card.yours == null && card.theirs == null) append(card.line)
            card.yours?.let {
                withStyle(SpanStyle(color = yours)) { append("Yours ") }
                append(it)
            }
            card.theirs?.let {
                if (card.yours != null) append("  ")
                withStyle(SpanStyle(color = theirs)) { append("Theirs ") }
                append(it)
            }
        },
        color = RowInk.mute,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * What's on a game's card, here and on Home: its clock and [note], then a team on each side of
 * the score, then [line] under them.
 */
@Composable
internal fun GameCardFace(
    row: SportsRow,
    card: GameCard,
    focused: Boolean,
    note: String?,
    crest: Dp,
    picked: Boolean = false,
    /** For a card as wide as the screen. */
    large: Boolean = false,
    line: (@Composable () -> Unit)? = null,
) {
    val game = row.game
    val glow = if (focused) Modifier else Modifier.teamGlow(game.away, game.home)
    Column(Modifier.fillMaxSize().then(glow).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            card.pill?.let { text ->
                Text(
                    text,
                    color = if (card.isLive) Color(0xFF1C0007) else RowInk.text,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 140.dp)
                        .clip(CircleShape)
                        .background(if (card.isLive) Palette.hot else RowInk.line)
                        .padding(horizontal = 8.dp, vertical = 1.dp),
                )
            }
            Text(
                note.orEmpty(),
                color = RowInk.mute,
                fontSize = 11.sp,
                lineHeight = 17.sp,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (row.followed) Text("★", color = RowInk.gold, fontSize = 13.sp, lineHeight = 17.sp)
            if (picked) {
                Text(
                    "✓",
                    color = INK, fontSize = 11.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                    modifier = Modifier.size(17.dp).clip(CircleShape).background(Palette.accent),
                )
            }
        }
        Row(Modifier.padding(horizontal = if (large) 130.dp else 0.dp), verticalAlignment = Alignment.CenterVertically) {
            CardTeam(game.away, crest, large)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { CardMiddle(card, large) }
            CardTeam(game.home, crest, large)
        }
        line?.invoke()
    }
}

/** Each team's color as a soft patch on its side of the card, like the color behind the app's screens. */
private fun Modifier.teamGlow(away: SportsTeam, home: SportsTeam): Modifier {
    val left = argb(SportsColors.backdrop(away.color))
    val right = argb(SportsColors.backdrop(home.color))
    return drawWithCache {
        fun patch(color: Color, x: Float) =
            Brush.radialGradient(listOf(color.copy(alpha = 0.75f), color.copy(alpha = 0f)), Offset(size.width * x, size.height * 0.55f), size.width * 0.5f)
        val patches = listOfNotNull(left?.let { patch(it, 0.08f) }, right?.let { patch(it, 0.92f) })
        onDrawBehind { patches.forEach { drawRect(it) } }
    }
}

@Composable
private fun CardTeam(team: SportsTeam, crest: Dp, large: Boolean) {
    Column(Modifier.width(crest + if (large) 90.dp else 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        TeamCrest(team, crest)
        Text(
            (team.rank?.let { "#$it " } ?: "") + team.name.ifBlank { team.abbr },
            color = RowInk.text,
            fontSize = if (large) 15.sp else 12.sp,
            lineHeight = if (large) 19.sp else 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CardMiddle(card: GameCard, large: Boolean) {
    val score = card.score
    if (score == null) {
        Text(card.middle, color = RowInk.text, fontSize = if (large) 26.sp else 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
        return
    }
    val (away, home) = score
    // Three-digit scores still fit between the logos.
    val size = if (large) 44.sp else if (maxOf(away, home) > 99) 20.sp else 25.sp
    Row(horizontalArrangement = Arrangement.spacedBy(if (large) 14.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$away", color = if (away >= home) RowInk.text else RowInk.mute, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1)
        Text("–", color = RowInk.dim, fontSize = size, maxLines = 1)
        Text("$home", color = if (home >= away) RowInk.text else RowInk.mute, fontSize = size, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** A round-ended button. The [primary] one is filled with the accent color. */
@Composable
internal fun PillButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, selected: Boolean = false) {
    val fill = when {
        primary -> Palette.accent
        selected -> Palette.selected
        else -> Palette.card
    }
    FocusSurface(
        onClick = onClick,
        shape = CircleShape,
        color = fill,
        modifier = modifier,
    ) { focused ->
        Text(
            label,
            color = if (primary && !focused && fill.luminance() > 0.35f) INK else RowInk.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
