package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.echo.player.data.Library
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Wave
import dev.echo.player.data.YouTube
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

/** %APPDATA%\Echo on Windows, ~/.echo elsewhere. */
fun dataDir(): File = System.getenv("APPDATA")?.let { File(it, "Echo") }
    ?: File(System.getProperty("user.home"), ".echo")

fun main() {
    YouTube.init(OkHttpDownloader(http))
    val library = Library(File(dataDir(), "library.json"))
    val wave = Wave(library)
    val cache = AudioCache(
        dir = File(dataDir(), "cache/audio"),
        http = http,
        urlFor = YouTube::audioUrl,
        invalidate = YouTube::invalidate,
        userAgent = OkHttpDownloader.USER_AGENT,
    )
    val server = AudioServer(cache)
    val player = Player.create(resolve = server::url)
    application {
        Window(
            onCloseRequest = {
                player?.reportCurrent()
                library.flush()
                player?.release()
                server.stop()
                exitApplication()
            },
            title = "Echo",
            state = rememberWindowState(size = DpSize(520.dp, 800.dp)),
        ) {
            if (player == null) {
                Box(Modifier.fillMaxSize().background(Ink.Background).padding(24.dp), Alignment.Center) {
                    Text("Для воспроизведения нужен VLC 3 (64-bit): videolan.org", color = Ink.Text)
                }
            } else {
                App(library, player, wave, File(dataDir(), "search-history.txt"))
            }
        }
    }
}
