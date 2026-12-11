package dev.echo.desktop

import androidx.compose.foundation.background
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

@Composable
fun WaveScreen(status: WaveStatus, message: String?, onStart: () -> Unit, onToggle: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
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
    }
}
