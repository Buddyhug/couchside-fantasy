package com.buddyhug.couchside.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.buddyhug.couchside.core.channels.ChannelEditException

/** Said wherever there's something to type: a phone keyboard is easier than the remote. */
internal const val PHONE_KEYBOARD = "You can type or paste with the Google TV app on your phone."

/** What's typed: [NUMBER] brings up the keyboard's digits, with a dot for numbers such as 2.1. */
enum class TextKind { PLAIN, ADDRESS, PASSWORD, NUMBER }

/** Why what was typed can't be kept, shown under the field. */
class EntryProblem(message: String) : Exception(message)

/**
 * Something to type. The screen starts with [initial], and [onDone] gets
 * what was typed. [onDone] can throw [ChannelEditException] or
 * [EntryProblem] to say why it can't be kept: the reason shows under the
 * field, and the screen stays.
 */
class TextEntry(
    val title: String,
    val initial: String,
    val kind: TextKind = TextKind.PLAIN,
    val hint: String? = null,
    /** Runs once the screen has closed, after [onDone] kept what was typed: to open another. */
    val after: (() -> Unit)? = null,
    val onDone: (String) -> Unit,
)

/**
 * One field, on a screen of its own, so the remote's arrows can't get stuck
 * in it. The keyboard's Done, or the Done button, keeps what was typed;
 * Cancel and Back don't.
 */
@Composable
fun TextEntryScreen(entry: TextEntry, onClose: () -> Unit) {
    // Not saved with the screen's state: it can be a password.
    val state = remember { TextFieldState(entry.initial) }
    var shown by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val field = remember { FocusRequester() }
    val doneButton = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Follows focus itself: the field can take focus as the screen appears, before an interaction source hears of it.
    var focused by remember { mutableStateOf(false) }
    val done = {
        try {
            entry.onDone(state.text.toString())
            onClose()
            entry.after?.invoke()
            Unit
        } catch (e: ChannelEditException) {
            problem = e.message
        } catch (e: EntryProblem) {
            problem = e.message
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        try {
            field.requestFocus()
        } catch (e: IllegalStateException) {
            // Gone before it could take focus.
        }
        keyboard?.show()
    }

    val shape = RoundedCornerShape(12.dp)
    val decorator = TextFieldDecorator { inner ->
        Box(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(Palette.panel)
                .border(if (focused) 2.dp else 1.dp, if (focused) Palette.cream else Palette.line, shape)
                .padding(horizontal = 18.dp, vertical = 14.dp),
        ) {
            inner()
        }
    }
    // Down goes to Done: by itself it goes to the button under the cursor, which is Cancel once there's more typed.
    val fieldModifier = Modifier.fillMaxWidth().focusProperties { down = doneButton }.focusRequester(field).onFocusChanged { focused = it.isFocused }
    val textStyle = TextStyle(color = Palette.text, fontSize = 20.sp, fontFamily = Quicksand)
    val cursor = SolidColor(Palette.accent)

    FormColumn {
        ScreenTitle(entry.title)
        if (entry.kind == TextKind.PASSWORD) {
            BasicSecureTextField(
                state = state,
                modifier = fieldModifier,
                textStyle = textStyle,
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { done() },
                cursorBrush = cursor,
                decorator = decorator,
                textObfuscationMode = if (shown) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
            )
        } else {
            BasicTextField(
                state = state,
                modifier = fieldModifier,
                textStyle = textStyle,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = when (entry.kind) {
                        TextKind.ADDRESS -> KeyboardType.Uri
                        TextKind.NUMBER -> KeyboardType.Decimal
                        else -> KeyboardType.Text
                    },
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { done() },
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = cursor,
                decorator = decorator,
            )
        }
        entry.hint?.let { Footnote(it) }
        problem?.let { ProblemText(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionButton("Done", onClick = done, modifier = Modifier.focusRequester(doneButton), primary = true)
            if (entry.kind == TextKind.PASSWORD) {
                ActionButton(if (shown) "Hide password" else "Show password", onClick = { shown = !shown })
            }
            ActionButton("Cancel", onClick = onClose)
        }
        Footnote("Press OK on the field to bring up the keyboard. $PHONE_KEYBOARD")
    }
}
