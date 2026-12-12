package dev.echo.desktop

import androidx.compose.foundation.background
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
}

private val DialogShape = RoundedCornerShape(20.dp)

/** A text button in the dialog's corner: the confirming one is white, cancel is quiet. */
@Composable
private fun DialogButton(text: String, color: Color = Ink.Text, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = color,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).tappable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

@Composable
private fun EchoDialog(
    title: String,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: @Composable () -> Unit = { DialogButton("Отмена", Ink.Muted, onDismiss) },
    text: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleLarge, color = Ink.Text) },
        text = text,
        confirmButton = confirm,
        dismissButton = dismiss,
        shape = DialogShape,
        containerColor = Ink.SurfaceHigh,
        tonalElevation = 0.dp,
        modifier = Modifier.width(400.dp),
    )
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    EchoDialog(
        title = title,
        onDismiss = onDismiss,
        confirm = { DialogButton(confirm) { onConfirm(name) } },
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = { Text("Название", color = Ink.Faint) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Ink.Muted,
                unfocusedBorderColor = Ink.SurfaceHighest,
                cursorColor = Ink.Text,
                focusedTextColor = Ink.Text,
                unfocusedTextColor = Ink.Text,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onConfirm(name) }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).textInput(),
        )
    }
}

@Composable
fun DeleteDialog(playlist: Playlist, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    EchoDialog(
        title = "Удалить «${playlist.name}»?",
        onDismiss = onDismiss,
        confirm = { DialogButton("Удалить", Ink.Error, onConfirm) },
    ) {
        Text("Треки останутся в поиске и избранном.", style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
    }
}

@Composable
fun AddToPlaylistDialog(playlists: List<Playlist>, onPick: (Playlist) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    EchoDialog(
        title = "В плейлист",
        onDismiss = onDismiss,
        confirm = {},
    ) {
        Column {
            PickRow("Новый плейлист", null, onNew)
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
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
