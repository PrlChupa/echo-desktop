package dev.echo.desktop

import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** What plays now and next, in a glass panel on the right: click jumps, the menu removes, "Очистить" empties it. */
@Composable
fun QueuePanel(state: PlayerState, player: Player, bottomInset: androidx.compose.ui.unit.Dp, onClose: () -> Unit, onClear: () -> Unit) {
    val list = rememberLazyListState()
    // Open on the playing track rather than the top of a long queue.
    LaunchedEffect(Unit) { if (state.index > 1) list.scrollToItem(state.index - 1) }

    Column(
        Modifier
            .width(380.dp)
            .fillMaxHeight()
            .padding(top = 12.dp, end = 12.dp, bottom = if (bottomInset > 0.dp) bottomInset else 12.dp)
            .glass(RoundedCornerShape(20.dp))
            .testTag("queue"),
    ) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(S.queue, style = MaterialTheme.typography.titleLarge, color = Ink.Text)
                Text(
                    if (state.endless) S.myWaveOnTheGo else tracksLabel(state.queue.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = Ink.Faint,
                )
            }
            if (state.queue.isNotEmpty()) {
                Text(
                    S.clear,
                    style = MaterialTheme.typography.titleSmall,
                    color = Ink.Muted,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).tappable(onClick = onClear).padding(8.dp),
                )
            }
            IconAction(AppIcons.Close, S.closeQueue, onClick = onClose)
        }
        if (state.queue.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(S.empty, style = MaterialTheme.typography.bodyMedium, color = Ink.Faint)
            }
            return@Column
        }
        Box(Modifier.fillMaxSize()) {
            LazyColumn(state = list, contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                itemsIndexed(state.queue, key = { _, t -> t.id }) { i, track ->
                    Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null, placementSpec = Motion.smooth())) {
                        TrackRow(
                            track,
                            playing = i == state.index,
                            soundOn = state.playing,
                            dimmed = i < state.index,
                            onClick = { player.skipTo(i) },
                        ) { close ->
                            MenuItem(S.removeFromQueue, Ink.Error) {
                                close()
                                player.remove(i)
                            }
                        }
                    }
                }
            }
            PageScrollbar(rememberScrollbarAdapter(list), 0.dp)
        }
    }
}
