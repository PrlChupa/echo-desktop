package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.YouTube
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

fun main() {
    YouTube.init(OkHttpDownloader(http))
    val player = Player.create()
    application {
        Window(
            onCloseRequest = {
                player?.release()
                exitApplication()
            },
            title = "Echo",
            state = rememberWindowState(size = DpSize(480.dp, 760.dp)),
        ) {
            if (player == null) {
                Box(Modifier.fillMaxSize().background(Color.Black).padding(24.dp), Alignment.Center) {
                    Text("Для воспроизведения нужен VLC 3 (64-bit): videolan.org", color = Color.White)
                }
                return@Window
            }
            val state by player.state.collectAsState()
            Column(Modifier.fillMaxSize().background(Color.Black)) {
                Box(Modifier.weight(1f)) {
                    SearchScreen(onPlay = player::play, playingId = state.current?.id)
                }
                PlayerBar(state, player)
            }
        }
    }
}
