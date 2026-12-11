package dev.echo.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Lives above the screen, so results survive switching tabs. */
class SearchState(private val scope: CoroutineScope) {
    var query by mutableStateOf("")
    var tracks by mutableStateOf(emptyList<Track>())
        private set
    var status by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        status = "Ищу…"
        job?.cancel()
        job = scope.launch {
            runCatching { withContext(Dispatchers.IO) { YouTube.search(q).tracks } }
                .onSuccess { tracks = it; status = if (it.isEmpty()) "Ничего не нашлось" else null }
                .onFailure { status = "Ошибка: ${it.message}" }
        }
    }
}

@Composable
fun SearchScreen(
    state: SearchState,
    playingId: String?,
    onPlay: (Track, List<Track>) -> Unit,
    menu: @Composable ColumnScope.(Track, close: () -> Unit) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = state.query,
            onValueChange = { state.query = it },
            placeholder = { Text("Поиск музыки") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { state.search() }),
            modifier = Modifier.fillMaxWidth(),
        )
        state.status?.let { Text(it, Modifier.padding(vertical = 12.dp), color = Ink.Muted) }
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(state.tracks, key = { it.id }) { track ->
                TrackRow(track, track.id == playingId, onClick = { onPlay(track, state.tracks) }) { close ->
                    menu(track, close)
                }
            }
        }
    }
}
