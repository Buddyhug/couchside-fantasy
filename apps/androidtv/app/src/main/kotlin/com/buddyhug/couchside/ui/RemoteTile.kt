package com.buddyhug.couchside.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.layout.registerOnLayoutRectChanged
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.unit.toRect
import com.buddyhug.couchside.core.RemoteGestures
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.view.KeyEvent as RemoteKey

/** How a [FocusSurface] stands: whether the remote is on it, and how large it's drawn. */
@Stable
internal class TileState {
    var focused by mutableStateOf(false)

    /** 1 is its own size. Only the tile's layer reads it, so nothing composes or lays out while it grows. */
    var scale by mutableFloatStateOf(1f)

    /** While [scale] is on its way somewhere. */
    var moving by mutableStateOf(false)
}

/**
 * What a [FocusSurface] does with the remote: OK pressed, pressed twice or held, and focus
 * coming and going, which makes it grow and shrink.
 *
 * It does what TV Material's Surface does, with the same timings, but as one node. That one
 * runs about a hundred composables and starts seven coroutines for every tile, and composes the
 * tile again for each frame of its growing, which was most of the work of a press on the remote.
 */
internal data class RemoteTile(
    val state: TileState,
    /** How large it gets with focus. */
    val grow: Float,
    /** How large it is while OK is down on it. */
    val pressed: Float,
    val onFocused: (() -> Unit)?,
    val onClick: () -> Unit,
    val onLongClick: (() -> Unit)?,
    val onDoubleClick: (() -> Unit)?,
    /** [onClick] runs on the first press at once, even when a second one may follow. */
    val eager: Boolean,
) : ModifierNodeElement<RemoteTileNode>() {
    override fun create() = RemoteTileNode(this)

    override fun update(node: RemoteTileNode) {
        val held = node.tile.onLongClick != null
        node.tile = this
        if (held != (onLongClick != null)) node.invalidateSemantics()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "remoteTile"
    }
}

internal class RemoteTileNode(var tile: RemoteTile) :
    Modifier.Node(), KeyInputModifierNode, FocusEventModifierNode, SemanticsModifierNode {

    /** OK went down here, and it hasn't been held. A press that began elsewhere, such as on the menu that just closed, isn't this tile's. */
    private var down = false

    /** The first of two presses, until it's known whether there's a second. */
    private var first: Job? = null
    private var growing: Job? = null
    private var placed: DelegatableNode.RegistrationHandle? = null

    // Nothing to redraw or measure: what changed is looked up when it's next needed.
    override val shouldAutoInvalidate: Boolean get() = false

    override fun onFocusEvent(focusState: FocusState) {
        val state = tile.state
        val focused = focusState.isFocused
        if (focused == state.focused) return
        state.focused = focused
        if (focused) {
            // Where focus is, for the small video window to step out of the way.
            placed = registerOnLayoutRectChanged(0, 0) { FocusSpot.at(this, it.boundsInRoot.toRect()) }
            glide(tile.grow, FOCUS_MS)
            tile.onFocused?.invoke()
        } else {
            down = false
            leaveSpot()
            glide(1f, BLUR_MS)
        }
    }

    override fun onPreKeyEvent(event: KeyEvent): Boolean = false

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val key = event.nativeKeyEvent
        if (key.keyCode != RemoteKey.KEYCODE_DPAD_CENTER && key.keyCode != RemoteKey.KEYCODE_ENTER && key.keyCode != RemoteKey.KEYCODE_NUMPAD_ENTER) {
            return false
        }
        when (key.action) {
            RemoteKey.ACTION_DOWN -> if (key.repeatCount == 0) {
                down = true
                glide(tile.pressed, PRESS_MS)
            } else if (down) {
                // Held: its menu, if it has one. Without one, letting go is still a click.
                tile.onLongClick?.let {
                    down = false
                    glide(tile.grow, FOCUS_MS)
                    it()
                }
            }
            RemoteKey.ACTION_UP -> if (down) {
                down = false
                glide(tile.grow, FOCUS_MS)
                if (!key.isCanceled) click()
            }
        }
        return true
    }

    private fun click() {
        val double = tile.onDoubleClick ?: return tile.onClick()
        if (first?.isActive == true) {
            first?.cancel()
            double()
        } else {
            val eager = tile.eager
            if (eager) tile.onClick()
            first = coroutineScope.launch {
                delay(RemoteGestures.DOUBLE_WINDOW_MS)
                if (!eager) tile.onClick()
            }
        }
    }

    private fun glide(to: Float, millis: Int) {
        growing?.cancel()
        val state = tile.state
        if (state.scale == to) {
            state.moving = false
            return
        }
        state.moving = true
        growing = coroutineScope.launch {
            animate(state.scale, to, animationSpec = tween(millis, easing = EASE)) { scale, _ -> state.scale = scale }
            state.moving = false
        }
    }

    private fun leaveSpot() {
        placed?.unregister()
        placed = null
        FocusSpot.leave(this)
    }

    override fun onDetach() {
        leaveSpot()
        down = false
        tile.state.moving = false
    }

    override val shouldMergeDescendantSemantics: Boolean get() = true

    override fun SemanticsPropertyReceiver.applySemantics() {
        onClick {
            tile.onClick()
            true
        }
        tile.onLongClick?.let { held ->
            onLongClick {
                held()
                true
            }
        }
    }

    private companion object {
        const val FOCUS_MS = 300
        const val BLUR_MS = 500
        const val PRESS_MS = 120
        val EASE = CubicBezierEasing(0f, 0f, 0.2f, 1f)
    }
}
