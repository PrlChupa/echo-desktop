package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What plays now and next: click jumps, "⋯" removes, "Очистить" empties it. */
@Composable
fun QueueScreen(state: PlayerState, player: Player, onBack: () -> Unit, onClear: () -> Unit) {
    val list = rememberLazyListState()
    // Open on the playing track rather than the top of a long queue.
    LaunchedEffect(Unit) { if (state.index > 0) list.scrollToItem(state.index) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Назад", color = Ink.Muted) }
            Box(Modifier.weight(1f))
            if (state.queue.isNotEmpty()) TextButton(onClick = onClear) { Text("Очистить", color = Ink.Error) }
        }
        Text("Очередь", color = Ink.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 8.dp))
        Text(
            if (state.endless) "Моя волна · подбирается на ходу" else tracksLabel(state.queue.size),
            color = Ink.Muted,
            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
        )
        if (state.queue.isEmpty()) {
            Text("Пока пусто", color = Ink.Muted, modifier = Modifier.padding(8.dp))
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            itemsIndexed(state.queue, key = { _, t -> t.id }) { i, track ->
                TrackRow(track, playing = i == state.index, onClick = { player.skipTo(i) }) { close ->
                    MenuItem("Убрать из очереди", Ink.Error) {
                        close()
                        player.remove(i)
                    }
                }
            }
        }
    }
}
