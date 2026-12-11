package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
import dev.echo.player.data.Track
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** What the "My wave" card shows. */
enum class WaveStatus { Idle, Loading, Playing, Paused }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WaveScreen(
    status: WaveStatus,
    message: String?,
    onStart: () -> Unit,
    onToggle: () -> Unit,
    recent: List<Track>,
    artists: List<String>,
    onPlayRecent: (Track, List<Track>) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Ink.Card).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Моя волна", color = Ink.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(
                "Похожее на то, что ты дослушиваешь. Пропущенное сразу больше не попадётся",
                color = Ink.Muted,
            )
            Row(
                Modifier.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (status) {
                    WaveStatus.Idle -> PillButton("▶  Слушать", onStart)
                    WaveStatus.Loading -> Text("Подбираю…", color = Ink.Muted, modifier = Modifier.padding(12.dp))
                    WaveStatus.Playing -> {
                        PillButton("⏸  Пауза", onToggle)
                        PillButton("Заново", onStart)
                    }
                    WaveStatus.Paused -> {
                        PillButton("▶  Продолжить", onToggle)
                        PillButton("Заново", onStart)
                    }
                }
            }
        }
        message?.let { Text(it, color = Ink.Muted, modifier = Modifier.padding(16.dp)) }

        if (recent.isNotEmpty()) {
            SectionTitle("Недавно")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(recent, key = { it.id }) { track ->
                    Column(
                        Modifier.width(136.dp).clip(RoundedCornerShape(12.dp)).clickable { onPlayRecent(track, recent) },
                    ) {
                        Cover(track.thumbnail, 136)
                        Text(
                            track.title,
                            color = Ink.Text,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(track.artist, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (artists.isNotEmpty()) {
            SectionTitle("Твои исполнители")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                artists.forEach {
                    Text(
                        it,
                        color = Ink.Text,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Ink.Card)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = Ink.Text,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 28.dp, bottom = 12.dp),
    )
}
