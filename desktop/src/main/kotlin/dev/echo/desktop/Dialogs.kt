package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Playlist
import dev.echo.player.data.Track

/** Which dialog is open, if any. */
sealed interface Dialog {
    /** Name a new playlist; [tracks] go into it right away. */
    data class NewPlaylist(val tracks: List<Track> = emptyList()) : Dialog
    data class Rename(val playlist: Playlist) : Dialog
    data class Delete(val playlist: Playlist) : Dialog
    data class AddTo(val tracks: List<Track>) : Dialog
    /** Copy a playlist from Spotify or Yandex Music by its link (see ImportDialog.kt). */
    data class Import(val link: String = "") : Dialog
}

private val DialogShape = RoundedCornerShape(22.dp)

/**
 * Echo's dialog: a pane of the same liquid glass as the player bar, floating over the dimmed
 * window. It settles in from slightly smaller, as if set down on the page; Esc or a click
 * outside closes it. Buttons are capsules, the confirming one bright, on the right.
 */
@Composable
internal fun EchoDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: (@Composable () -> Unit)?,
    dismiss: @Composable () -> Unit = { CapsuleButton(S.cancel, onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel")) },
    text: @Composable () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val settle = remember { androidx.compose.animation.core.Animatable(0f) }
        LaunchedEffect(Unit) { settle.animateTo(1f, Motion.smooth()) }
        Column(
            Modifier
                .width(420.dp)
                .graphicsLayer {
                    alpha = settle.value
                    val s = 0.96f + 0.04f * settle.value
                    scaleX = s
                    scaleY = s
                }
                .shadow(32.dp, DialogShape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.5f))
                .glass(DialogShape)
                .padding(start = 24.dp, end = 20.dp, top = 22.dp, bottom = 20.dp)
                .testTag("dialog"),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Ink.Text, modifier = Modifier.padding(end = 4.dp))
            Spacer(Modifier.height(16.dp))
            Box(Modifier.padding(end = 4.dp)) { text() }
            if (confirm != null) {
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    dismiss()
                    confirm()
                }
            }
        }
    }
}

/** A one-line field in a dialog: the same quiet well as the search field. */
@Composable
internal fun DialogField(value: String, onValueChange: (String) -> Unit, placeholder: String, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border by androidx.compose.animation.animateColorAsState(
        if (focused) Ink.Muted.copy(alpha = 0.6f) else Ink.Hairline, Motion.quick(), label = "dialog-field",
    )
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(shape)
            .background(Ink.Background.copy(alpha = 0.35f))
            .border(1.dp, border, shape)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyLarge, color = Ink.Faint)
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink.Text),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Ink.Text),
            interactionSource = source,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth().testTag("dialog-field").textInput(),
        )
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    /** Under the field: another way to the same end, like importing a playlist by link. */
    extra: (@Composable () -> Unit)? = null,
) {
    var name by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    EchoDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = { CapsuleButton(confirm, primary = true, modifier = Modifier.testTag("dialog-confirm")) { onConfirm(name) } },
    ) {
        Column {
            DialogField(
                value = name,
                onValueChange = { name = oneLine(it) },
                placeholder = S.playlistName,
                onDone = { onConfirm(name) },
                modifier = Modifier.focusRequester(focus),
            )
            if (extra != null) {
                Spacer(Modifier.height(8.dp))
                extra()
            }
        }
    }
}

@Composable
fun DeleteDialog(playlist: Playlist, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    EchoDialog(
        title = S.deleteQuestion(playlist.name),
        onDismiss = onDismiss,
        confirm = { CapsuleButton(S.delete, primary = true, danger = true, modifier = Modifier.testTag("dialog-confirm"), onClick = onConfirm) },
    ) {
        Text(S.tracksStay, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
    }
}

@Composable
fun AddToPlaylistDialog(playlists: List<Playlist>, onPick: (Playlist) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    EchoDialog(
        title = S.addToPlaylist,
        onDismiss = onDismiss,
        confirm = null,
    ) {
        Column {
            PickRow(S.newPlaylist, null, onNew)
            val picks = androidx.compose.foundation.lazy.rememberLazyListState()
            LazyColumn(Modifier.heightIn(max = 320.dp).smoothWheel(picks), state = picks) {
                items(playlists, key = { it.id }) { playlist ->
                    PickRow(playlist.name, tracksLabel(playlist.tracks.size)) { onPick(playlist) }
                }
            }
        }
    }
}

@Composable
private fun PickRow(name: String, count: String?, onClick: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val background by androidx.compose.animation.animateColorAsState(
        if (source.hovered()) Ink.Hover else Color.Transparent, Motion.quick(), label = "pick",
    )
    androidx.compose.foundation.layout.Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .tappable(pressed = 0.99f, source = source, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (count == null) {
            Icon(AppIcons.Add, null, Modifier.size(18.dp), tint = Ink.Text)
            Spacer(Modifier.width(10.dp))
        }
        // One string, so the row reads (and is found) as "Ночь · 3 трека".
        Text(
            if (count == null) name else "$name · $count",
            style = MaterialTheme.typography.bodyLarge,
            color = Ink.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
