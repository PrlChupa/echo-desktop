package dev.echo.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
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

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = { Text("Название") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(name) }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }) { Text(confirm, color = Ink.Text) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = Ink.Muted) } },
    )
}

@Composable
fun DeleteDialog(playlist: Playlist, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить «${playlist.name}»?") },
        text = { Text("Треки останутся в поиске и избранном.", color = Ink.Muted) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Удалить", color = Ink.Error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = Ink.Muted) } },
    )
}

@Composable
fun AddToPlaylistDialog(playlists: List<Playlist>, onPick: (Playlist) -> Unit, onNew: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("В плейлист") },
        text = {
            Column {
                PickRow("+ Новый плейлист", onNew)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(playlists, key = { it.id }) { playlist ->
                        PickRow("${playlist.name} · ${tracksLabel(playlist.tracks.size)}") { onPick(playlist) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена", color = Ink.Muted) } },
    )
}

@Composable
private fun PickRow(text: String, onClick: () -> Unit) {
    Text(
        text,
        color = Ink.Text,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(12.dp),
    )
}
