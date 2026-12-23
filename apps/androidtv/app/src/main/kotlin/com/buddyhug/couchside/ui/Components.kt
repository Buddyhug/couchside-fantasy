package com.buddyhug.couchside.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.buddyhug.couchside.core.RemoteGestures
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The space TVs may crop at the edges. */
val ScreenPadding = Modifier.padding(horizontal = 48.dp, vertical = 27.dp)

/**
 * Something the remote can focus and click, such as a row or a button. It
 * grows a little and turns cream when focused; what's inside takes its text
 * colors from [RowInk], so it stays readable. One with a [focusedColor] of its
 * own, such as a game in its team's color, takes a cream ring instead. It's TV
 * Material's surface, which can take focus even when the Shield thinks a
 * touch came last, as after a mouse or a phone woke it.
 *
 * The focused look follows focus itself, not the surface's own record of
 * it: Compose can focus a screen's only button as the screen appears,
 * before the surface starts listening, and the button would look unfocused.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    color: Color = Palette.card,
    focusedColor: Color = Palette.cream,
    /** False when what's inside shows the focus itself. */
    ring: Boolean = true,
    /** How large it gets with focus. Pictures grow more than rows do. */
    grow: Float = 1.02f,
    onFocused: (() -> Unit)? = null,
    /** Holding OK down, which opens a row's menu, as on other TV apps. */
    onLongClick: (() -> Unit)? = null,
    /**
     * A second OK right after the first (RemoteGestures). With this set the first press waits
     * [RemoteGestures.DOUBLE_WINDOW_MS] before [onClick] runs, in case a second one follows.
     */
    onDoubleClick: (() -> Unit)? = null,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val spot = remember { Any() }
    val cream = focusedColor == Palette.cream
    val focusedBorder = if (cream || !ring) Border.None else Border(BorderStroke(3.dp, Palette.cream), shape = shape)
    val focusedInk = if (cream) Palette.ink else Palette.text
    val scope = rememberCoroutineScope()
    val latestClick by rememberUpdatedState(onClick)
    val latestDouble by rememberUpdatedState(onDoubleClick)
    val pending = remember { arrayOfNulls<Job>(1) }
    val clicked: () -> Unit = if (onDoubleClick == null) {
        onClick
    } else {
        {
            val waiting = pending[0]
            if (waiting != null && waiting.isActive) {
                waiting.cancel()
                pending[0] = null
                latestDouble?.invoke()
            } else {
                pending[0] = scope.launch {
                    delay(RemoteGestures.DOUBLE_WINDOW_MS)
                    pending[0] = null
                    latestClick()
                }
            }
        }
    }
    Surface(
        onClick = clicked,
        onLongClick = onLongClick,
        modifier = modifier
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused?.invoke() else FocusSpot.leave(spot)
            }
            // Where focus is, for the small video window to step out of the way.
            .onGloballyPositioned { if (focused) FocusSpot.at(spot, it.boundsInRoot()) },
        shape = ClickableSurfaceDefaults.shape(shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (focused) focusedColor else color,
            contentColor = Palette.text,
            focusedContainerColor = focusedColor,
            focusedContentColor = focusedInk,
            pressedContainerColor = focusedColor,
            pressedContentColor = focusedInk,
        ),
        scale = ClickableSurfaceDefaults.scale(
            scale = if (focused) grow else 1f,
            focusedScale = grow,
            pressedScale = 1f,
        ),
        border = ClickableSurfaceDefaults.border(
            border = if (focused) focusedBorder else Border.None,
            focusedBorder = focusedBorder,
        ),
    ) {
        CompositionLocalProvider(LocalOnCream provides (focused && cream)) { content(focused) }
    }
}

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
            .clip(shape)
            .background(Palette.panel)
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
        Box(Modifier.size(size * 0.45f).clip(CircleShape).background(Palette.accent))
        Spacer(Modifier.width(size * 0.4f))
        Text("Couchside", color = Palette.text, fontSize = size.value.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** A thin bar, filled to [fraction] with the accent color. */
@Composable
fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(4.dp).clip(RoundedCornerShape(2.dp)).background(RowInk.line)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(RowInk.accent))
    }
}

/** A turning arc, for while something loads. */
@Composable
fun Spinner(modifier: Modifier = Modifier.size(28.dp)) {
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
    Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Spinner(Modifier.size(22.dp))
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
