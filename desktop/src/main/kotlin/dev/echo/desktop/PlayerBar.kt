package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage

@Composable
fun PlayerBar(state: PlayerState, player: Player) {
    val track = state.current ?: return
    var dragging by remember { mutableStateOf<Float?>(null) }
    val length = state.lengthMs.coerceAtLeast(1)

    Column(Modifier.fillMaxWidth().background(Color(0xFF111111)).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Slider(
            value = dragging ?: (state.positionMs.toFloat() / length).coerceIn(0f, 1f),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { player.seek((it * length).toLong()) }
                dragging = null
            },
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color(0xFF3A3A3C),
            ),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF1C1C1E))) {
                AsyncImage(track.thumbnail, null)
            }
            Column(Modifier.weight(1f)) {
                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.White)
                val sub = state.error ?: if (state.loading) "Загрузка…" else
                    "${track.artist} · ${formatTime(state.positionMs / 1000)} / ${formatTime(state.lengthMs / 1000)}"
                Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color.Gray, fontSize = 13.sp)
            }
            Control("⏮") { player.previous() }
            Control(if (state.playing) "⏸" else "▶") { player.toggle() }
            Control("⏭") { player.next() }
        }
    }
}

@Composable
private fun Control(symbol: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) { Text(symbol, color = Color.White, fontSize = 20.sp) }
}
