package dev.echo.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key

/** What a key does to playback. */
enum class KeyAction { Toggle, Next, Previous, Louder, Quieter, Back, Like }

/**
 * The player's keys:
 * - Space — pause and play;
 * - Ctrl+→ / Ctrl+← — next and previous track;
 * - Ctrl+↑ / Ctrl+↓ — louder and quieter;
 * - Esc — close the full player or the queue.
 *
 * While a text field has the focus the keys belong to the text: a space is a space and
 * Ctrl+arrows move the cursor by words. Only Esc still works there.
 */
fun keyAction(key: Key, ctrl: Boolean, typing: Boolean): KeyAction? {
    if (key == Key.Escape) return KeyAction.Back
    if (typing) return null
    return when {
        key == Key.Spacebar && !ctrl -> KeyAction.Toggle
        !ctrl -> null
        key == Key.DirectionRight -> KeyAction.Next
        key == Key.DirectionLeft -> KeyAction.Previous
        key == Key.DirectionUp -> KeyAction.Louder
        key == Key.DirectionDown -> KeyAction.Quieter
        else -> null
    }
}

/** Whether a text field has the focus, so the player's keys stay out of typing. */
object TextInput {
    var fields = 0
        private set
    val active: Boolean get() = fields > 0

    internal fun change(by: Int) { fields = (fields + by).coerceAtLeast(0) }
}

/** Marks a text field: while it's focused, the player's keys leave it alone. */
@Composable
fun Modifier.textInput(): Modifier {
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (focused) TextInput.change(-1) } }
    return onFocusChanged {
        if (it.isFocused != focused) {
            focused = it.isFocused
            TextInput.change(if (focused) 1 else -1)
        }
    }
}
