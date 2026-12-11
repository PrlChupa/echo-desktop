package dev.echo.desktop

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
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Echo",
            state = rememberWindowState(size = DpSize(480.dp, 760.dp)),
        ) {
            SearchScreen()
        }
    }
}
