package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
/**
 * Settings for the global hotkeys: on or off, each action with its combination (a click, then the
 * new keys), and below, the window's own keys, so they can be found too.
 */
@Composable
fun HotkeySettings(onLook: (HotkeyAction) -> Unit = {}) {
    var picking by remember { mutableStateOf<HotkeyAction?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    // While a combination is picked, the registered hotkeys step aside so the page can see it.
    LaunchedEffect(picking) { GlobalKeys.capturing = picking != null }
    DisposableEffect(Unit) { onDispose { GlobalKeys.capturing = false } }

    Group(S.hotkeys) {
        SettingRow(S.hotkeysOutside, S.hotkeysOutsideHint) {
            SegmentedControl(
                options = listOf(false, true),
                selected = GlobalKeys.on,
                label = { if (it) S.islandOn else S.islandOff },
                onSelect = { GlobalKeys.on = it },
                modifier = Modifier.width(180.dp),
                tag = "hotkeys-on",
            )
        }
        HotkeyAction.entries.forEach { action ->
            Hairline()
            val hint = when {
                picking == action -> note ?: S.hotkeyPressHint
                GlobalKeys.on && action in GlobalKeys.busy -> S.hotkeyBusy
                else -> null
            }
            SettingRow(action.title, hint, Modifier.onPointerEvent(PointerEventType.Enter) { onLook(action) }) {
                ComboChip(
                    action = action,
                    picking = picking == action,
                    onPick = {
                        picking = action
                        note = null
                        onLook(action)
                    },
                    onDone = { picking = null },
                    onNote = { note = it },
                )
            }
        }
        if (GlobalKeys.bindings != HotkeyAction.defaults) {
            Hairline()
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                CapsuleButton(S.hotkeysReset, modifier = Modifier.testTag("hotkeys-reset")) {
                    picking = null
                    GlobalKeys.bindings = HotkeyAction.defaults
                }
            }
        }
    }

    Spacer(Modifier.height(28.dp))
    Group(S.windowKeys) {
        Text(
            S.windowKeysHint,
            style = MaterialTheme.typography.bodySmall,
            color = Ink.Faint,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
        )
        listOf(
            S.hotkeyPlayPause to "Space",
            S.windowKeyTracks to "Ctrl+← / Ctrl+→",
            S.windowKeyVolume to "Ctrl+↑ / Ctrl+↓",
            S.windowKeyBack to "Esc",
        ).forEachIndexed { i, (title, keys) ->
            if (i > 0) Hairline()
            SettingRow(title, null) { KeyCaps(keys) }
        }
    }
}

/** A combination as a small key cap; a click waits for new keys. */
@Composable
private fun ComboChip(
    action: HotkeyAction,
    picking: Boolean,
    onPick: () -> Unit,
    onDone: () -> Unit,
    onNote: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    val combo = GlobalKeys.bindings[action]
    val background by animateColorAsState(if (picking) Ink.Text else Ink.SurfaceHigh, Motion.quick(), label = "combo")
    LaunchedEffect(picking) { if (picking) runCatching { focus.requestFocus() } }
    Box(
        Modifier
            .widthIn(min = 160.dp)
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(background)
            .testTag("hotkey-${action.name}")
            .tappable(pressed = 0.97f) { if (picking) onDone() else onPick() }
            .onPreviewKeyEvent { event ->
                if (!picking) return@onPreviewKeyEvent false
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent true
                when (val c = capture(event.key.nativeKeyCode, event.isCtrlPressed, event.isAltPressed, event.isShiftPressed, event.isMetaPressed)) {
                    Capture.Cancel -> onDone()
                    Capture.Clear -> {
                        GlobalKeys.bindings = GlobalKeys.bindings + (action to null)
                        onDone()
                    }
                    Capture.Waiting -> Unit
                    Capture.Invalid -> onNote(S.hotkeyNeedsModifier)
                    is Capture.Picked -> {
                        val next = GlobalKeys.bindings.assign(action, c.combo)
                        if (next == null) {
                            GlobalKeys.bindings.holder(c.combo, action)?.let { onNote(S.hotkeyTaken(it.title)) }
                        } else {
                            GlobalKeys.bindings = next
                            onDone()
                        }
                    }
                }
                true
            }
            // Clicked elsewhere: the wait ends, the combination stays.
            .onFocusChanged { if (!it.hasFocus && picking) onDone() }
            .focusRequester(focus)
            .focusable()
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when {
                picking -> S.hotkeyPress
                combo == null -> S.hotkeyNone
                else -> combo.label
            },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = when {
                picking -> Ink.Background
                combo == null -> Ink.Muted
                else -> Ink.Text
            },
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/** Keys that can't be changed, shown like the ones that can. */
@Composable
private fun KeyCaps(keys: String) {
    Box(
        Modifier
            .widthIn(min = 160.dp)
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(Ink.Surface)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(keys, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted, textAlign = TextAlign.Center, maxLines = 1)
    }
}
