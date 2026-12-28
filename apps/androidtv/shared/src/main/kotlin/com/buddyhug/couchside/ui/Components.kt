package com.buddyhug.couchside.ui

import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.tv.material3.LocalContentColor
import com.buddyhug.couchside.core.RemoteGestures
import kotlinx.coroutines.delay
import kotlin.math.abs

/** The space TVs may crop at the edges. */
val ScreenPadding = Modifier.padding(horizontal = 48.dp, vertical = 27.dp)

/**
 * Something the remote can focus and click, such as a row or a button. It
 * grows a little and turns cream when focused; what's inside takes its text
 * colors from [RowInk], so it stays readable. One with a [focusedColor] of its
 * own, such as a game in its team's color, takes a cream ring instead.
 *
 * Every row, button and poster in the app is one of these, so it's kept as
 * light as it can be: see [RemoteTile].
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = TileShape,
    color: Color = Palette.card,
    focusedColor: Color = Palette.cream,
    /** False when what's inside shows the focus itself. */
    ring: Boolean = true,
    /** How large it gets with focus. Pictures grow more than rows do. */
    grow: Float = 1.02f,
    /** How large it is while OK is down on it. */
    pressed: Float = 1f,
    /** True when a picture or a glow fills it, to cut that to [shape]. Text stays clear of the corners, and each cut is one more layer for the Shield to draw. */
    clips: Boolean = false,
    onFocused: (() -> Unit)? = null,
    /** Holding OK down, which opens a row's menu, as on other TV apps. */
    onLongClick: (() -> Unit)? = null,
    /**
     * A second OK right after the first (RemoteGestures). With this set the first press waits
     * [RemoteGestures.DOUBLE_WINDOW_MS] before [onClick] runs, in case a second one follows.
     */
    onDoubleClick: (() -> Unit)? = null,
    /** With [onDoubleClick], the first press needn't wait: a second one only goes further, as from a preview to the whole screen. */
    eager: Boolean = false,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val tile = remember { TileState() }
    val focused = tile.focused
    val cream = focusedColor == Palette.cream
    val ringed = ring && !cream
    Box(
        modifier
            .then(RemoteTile(tile, grow, pressed, onFocused, onClick, onLongClick, onDoubleClick, eager))
            // Not clickable(), which can't take focus while the Shield thinks a touch came last, as
            // after a mouse or a phone woke it.
            .focusable()
            .graphicsLayer {
                scaleX = tile.scale
                scaleY = tile.scale
                // Drawn once and then stretched while it grows, as a picture. Otherwise the Shield
                // draws every letter again at each size on the way, about 17 times the work. A
                // ring reaches past the edge, where that picture ends, so then it's what's inside.
                compositingStrategy = if (tile.moving && !ringed) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            // Over its neighbors, which it can reach as it grows.
            .zIndex(if (focused) 0.5f else 0f)
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val stroke = Stroke(3.dp.toPx())
                onDrawWithContent {
                    val fill = if (tile.focused) focusedColor else color
                    if (fill.alpha > 0f) drawOutline(outline, fill)
                    drawContent()
                    if (ringed && tile.focused) drawOutline(outline, Palette.cream, style = stroke)
                }
            }
            .then(
                if (!clips) {
                    Modifier
                } else {
                    Modifier.graphicsLayer {
                        clip = true
                        this.shape = shape
                        compositingStrategy = if (tile.moving && ringed) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    }
                },
            ),
    ) {
        CompositionLocalProvider(
            LocalOnCream provides (focused && cream),
            LocalContentColor provides if (focused && cream) Palette.ink else Palette.text,
        ) { content(focused) }
    }
}

private val TileShape = RoundedCornerShape(12.dp)

/** Where the focused [FocusSurface] is on screen, in root coordinates, or null when none has focus. */
object FocusSpot {
    private var owner: Any? = null
    var bounds: androidx.compose.ui.geometry.Rect? by mutableStateOf(null)
        private set

    fun at(who: Any, rect: androidx.compose.ui.geometry.Rect) {
        owner = who
        if (bounds != rect) bounds = rect
    }

    fun leave(who: Any) {
        if (owner === who) {
            owner = null
            bounds = null
        }
    }
}

/**
 * A button: a label on a panel, or on the accent color when it's the main
 * action. A button that's not [enabled] looks dimmed and ignores clicks, but
 * keeps focus, so the remote doesn't lose its place while something loads.
 */
@Composable
fun ActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    color: Color = Palette.text,
) {
    FocusSurface(
        onClick = { if (enabled) onClick() },
        modifier = modifier,
        shape = CircleShape,
        color = if (primary && enabled) Palette.accent.copy(alpha = 0.3f) else Palette.card,
    ) {
        Text(
            label,
            color = if (enabled) rowInk(color) else RowInk.dim,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 11.dp),
        )
    }
}

/** [color] as it is, or on a cream row the dark color that stands for it. */
@Composable
@ReadOnlyComposable
private fun rowInk(color: Color): Color = when {
    !LocalOnCream.current -> color
    color == Palette.hot -> RowInk.hot
    else -> RowInk.text
}

/** A row with a title, an optional line under it, and an optional mark at the end. */
@Composable
fun ListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = "›",
    titleColor: Color = Palette.text,
    onLongClick: (() -> Unit)? = null,
) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth(), onLongClick = onLongClick) { focused ->
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = rowInk(titleColor), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, color = RowInk.mute, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) {
                Text(trailing, color = if (focused) RowInk.accent else RowInk.dim, fontSize = 20.sp)
            }
        }
    }
}

/**
 * A field of a form: its label, and what's been entered. Clicking it opens
 * a screen to type in.
 */
@Composable
fun FieldRow(label: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FocusSurface(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
            if (value.isEmpty()) {
                Text(label, color = RowInk.mute, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            } else {
                Text(label, color = RowInk.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(value, color = RowInk.text, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ScreenTitle(title: String, subtitle: String? = null) {
    Column(Modifier.padding(bottom = 18.dp)) {
        if (subtitle != null) {
            Text(subtitle.uppercase(), color = Palette.mute, fontSize = 12.sp, letterSpacing = 1.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(title, color = Palette.text, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        color = Palette.mute,
        fontSize = 12.sp,
        letterSpacing = 1.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(top = 14.dp, bottom = 2.dp),
    )
}

@Composable
fun Footnote(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Palette.dim, fontSize = 13.sp, lineHeight = 18.sp, modifier = modifier.padding(horizontal = 4.dp))
}

@Composable
fun Message(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Palette.mute, fontSize = 15.sp, lineHeight = 21.sp, modifier = modifier.padding(vertical = 6.dp))
}

/**
 * What went wrong, in the hot color. It scrolls itself into view when it
 * appears or changes: forms show it under their button, which can sit at
 * the bottom of the screen, and the remote can't scroll past the button.
 */
@Composable
fun ProblemText(text: String, modifier: Modifier = Modifier) {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(text) { requester.bringIntoView() }
    Text(
        text,
        color = Palette.hot,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        modifier = modifier.bringIntoViewRequester(requester).padding(vertical = 6.dp),
    )
}

/** A box that stands out from the screen, such as a question before something that can't be undone. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .background(Palette.panel, shape)
            .border(1.dp, Palette.line, shape)
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/** Couchside's name, with the live dot. */
@Composable
fun Wordmark(size: Dp = 22.dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(size * 0.45f).background(Palette.accent, CircleShape))
        Spacer(Modifier.width(size * 0.4f))
        Text("Couchside", color = Palette.text, fontSize = size.value.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A thin bar, filled to [fraction] with the accent color. */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Spacer(modifier.height(4.dp).bar(fraction, RowInk.line, RowInk.accent))
}

/** A bar with round ends, filled to [fraction]: one drawing, not a box in a box, as lists have one in every row. */
fun Modifier.bar(fraction: Float, track: Color, fill: Color): Modifier = drawBehind {
    val round = CornerRadius(size.height / 2)
    drawRoundRect(track, cornerRadius = round)
    drawRoundRect(fill, size = size.copy(width = size.width * fraction.coerceIn(0f, 1f)), cornerRadius = round)
}

/**
 * A dot that blinks for as long as it's up: a game that's on, or one in the red zone.
 *
 * It changes ten times a second rather than with every frame, which looks the same on something
 * this small. A dot can blink over a whole game, and each change has the Shield draw the screen
 * again. All dots change in the same frame, and none while the app is away.
 */
@Composable
fun BlinkingDot(color: Color, size: Dp, fadeMs: Int) {
    val strength = remember { mutableFloatStateOf(1f) }
    LaunchedEffect(fadeMs) {
        while (true) {
            delay(BLINK_STEP_MS - SystemClock.uptimeMillis() % BLINK_STEP_MS)
            withFrameMillis { now ->
                // 0 to 1 while it fades, and on to 2 while it comes back.
                val place = (now / BLINK_STEP_MS * BLINK_STEP_MS % (2 * fadeMs)).toFloat() / fadeMs
                strength.floatValue = 1f - BLINK_DEPTH * (1f - abs(1f - place))
            }
        }
    }
    Box(
        Modifier
            .size(size)
            // Read only here, so a change composes nothing and draws nothing else again.
            .graphicsLayer {
                alpha = strength.floatValue
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .background(color, CircleShape),
    )
}

private const val BLINK_STEP_MS = 100L

/** How much of its color a blinking dot loses. */
private const val BLINK_DEPTH = 0.65f

/** How long a load takes before it shows. What's kept on the Shield is there sooner, and a spinner would only flash. */
private const val SLOW_MS = 150L

/** False at first, and true once whatever is loading has taken [SLOW_MS]. */
@Composable
private fun isSlow(): Boolean {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_MS)
        slow = true
    }
    return slow
}

/** A turning arc, for while something loads. */
@Composable
fun Spinner(modifier: Modifier = Modifier.size(28.dp), onVisibility: ((Boolean) -> Unit)? = null) {
    if (isSlow()) {
        if (onVisibility != null) DisposableEffect(onVisibility) {
            onVisibility(true)
            onDispose { onVisibility(false) }
        }
        TurningArc(modifier)
    } else Spacer(modifier)
}

@Composable
private fun TurningArc(modifier: Modifier) {
    val turning = rememberInfiniteTransition(label = "spinner")
    val angle = turning.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
    // The angle is read while drawing, so the spinner redraws each frame without recomposing.
    Canvas(modifier) {
        rotate(angle.value) {
            drawArc(Palette.accent, 0f, 270f, useCenter = false, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
    }
}

/** A spinner with a word, in place of a list that's loading. */
@Composable
fun Loading(text: String = "Loading…") {
    if (!isSlow()) return
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        TurningArc(Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(text, color = Palette.mute, fontSize = 15.sp)
    }
}

/** A screen of rows that scrolls, such as a form, kept to a readable width. */
@Composable
fun FormColumn(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().then(ScreenPadding)) {
        Column(
            Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}
