package dev.echo.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.echo.player.data.Playlist
import dev.echo.player.data.Track

/** The "Моё" tab: favorites and, below them, playlists. */
@Composable
fun MineScreen(
    favorites: List<Track>,
    playlists: List<Playlist>,
    onOpenFavorites: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onNewPlaylist: () -> Unit,
    playlistMenu: @Composable ColumnScope.(Playlist, close: () -> Unit) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            CollectionRow("Избранное", tracksLabel(favorites.size), favorites.firstOrNull()?.thumbnail, onOpenFavorites)
        }
        item {
            Text(
                "Плейлисты",
                color = Ink.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp),
            )
            TextButton(onClick = onNewPlaylist) { Text("+ Новый плейлист", color = Ink.Text) }
        }
        items(playlists, key = { it.id }) { playlist ->
            CollectionRow(
                playlist.name,
                tracksLabel(playlist.tracks.size),
                playlist.tracks.firstOrNull()?.thumbnail,
                onClick = { onOpenPlaylist(playlist) },
            ) { MoreMenu { close -> playlistMenu(playlist, close) } }
        }
    }
}

/** "⋯" button that opens a dropdown. */
@Composable
fun MoreMenu(content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("⋯", color = Ink.Muted, fontSize = 18.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { content { open = false } }
    }
}

@Composable
fun CollectionRow(title: String, subtitle: String, cover: String?, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Cover(cover, 56)
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink.Text, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Ink.Muted)
        }
        trailing()
    }
}

/** Favorites or one playlist: a header with "Слушать" and "Перемешать", then the tracks. */
@Composable
fun CollectionScreen(
    title: String,
    tracks: List<Track>,
    playingId: String?,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    menu: @Composable ColumnScope.(Track, close: () -> Unit) -> Unit,
    headerMenu: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Назад", color = Ink.Muted) }
            Box(Modifier.weight(1f))
            headerMenu()
        }
        Text(title, color = Ink.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        Text(tracksLabel(tracks.size), color = Ink.Muted, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
        if (tracks.isEmpty()) {
            Text("Пока пусто", color = Ink.Muted, modifier = Modifier.padding(8.dp))
            return@Column
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Слушать") { onPlay(tracks.first(), tracks) }
            PillButton("Перемешать") {
                val shuffled = tracks.shuffled()
                onPlay(shuffled.first(), shuffled)
            }
        }
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(tracks, key = { it.id }) { track ->
                TrackRow(track, track.id == playingId, onClick = { onPlay(track, tracks) }) { close -> menu(track, close) }
            }
        }
    }
}

@Composable
fun PillButton(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.clip(RoundedCornerShape(50)),
        colors = androidx.compose.material3.ButtonDefaults.textButtonColors(containerColor = Ink.Card),
    ) { Text(text, color = Ink.Text) }
}
