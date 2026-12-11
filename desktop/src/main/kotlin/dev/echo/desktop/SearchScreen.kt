package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Colors = darkColorScheme(
    background = Color.Black,
    surface = Color.Black,
    primary = Color.White,
    onBackground = Color.White,
    onSurface = Color.White,
)

@Composable
fun SearchScreen(onPlay: (Track, List<Track>) -> Unit = { _, _ -> }, playingId: String? = null) {
    MaterialTheme(colorScheme = Colors) {
        val scope = rememberCoroutineScope()
        var query by remember { mutableStateOf("") }
        var tracks by remember { mutableStateOf(emptyList<Track>()) }
        var status by remember { mutableStateOf<String?>(null) }

        fun search() {
            val q = query.trim()
            if (q.isEmpty()) return
            status = "Ищу…"
            scope.launch {
                runCatching { withContext(Dispatchers.IO) { YouTube.search(q).tracks } }
                    .onSuccess { tracks = it; status = if (it.isEmpty()) "Ничего не нашлось" else null }
                    .onFailure { status = "Ошибка: ${it.message}" }
            }
        }

        Column(Modifier.fillMaxSize().background(Color.Black).padding(16.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Поиск музыки") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
                modifier = Modifier.fillMaxWidth(),
            )
            status?.let { Text(it, Modifier.padding(vertical = 12.dp), color = Color.Gray) }
            LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
                items(tracks, key = { it.id }) { track ->
                    TrackRow(track, playing = track.id == playingId) { onPlay(track, tracks) }
                }
            }
        }
    }
}

@Composable
private fun TrackRow(track: Track, playing: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1C1C1E))) {
            AsyncImage(track.thumbnail, null, Modifier.fillMaxSize())
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                fontWeight = if (playing) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(track.artist, color = Color.Gray, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(formatTime(track.durationSec), color = Color.Gray)
    }
}

fun formatTime(sec: Long): String = "%d:%02d".format(sec / 60, sec % 60)
