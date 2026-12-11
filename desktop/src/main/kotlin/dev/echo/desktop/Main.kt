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
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.echo.player.data.Library
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Wave
import dev.echo.player.data.YouTube
import okhttp3.OkHttpClient
import androidx.compose.runtime.LaunchedEffect
import com.sun.jna.Native
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import java.util.concurrent.TimeUnit

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

/** %APPDATA%\Echo on Windows, ~/.echo elsewhere. */
fun dataDir(): File = System.getenv("APPDATA")?.let { File(it, "Echo") }
    ?: File(System.getProperty("user.home"), ".echo")

/**
 * Shows the playing track in Windows' media controls (volume flyout, lock screen) and lets
 * media keys and headphone buttons drive [player]. COM runs on a thread of its own.
 */
private suspend fun systemMediaControls(window: java.awt.Window, player: Player) {
    val com = Executors.newSingleThreadExecutor { r -> Thread(r, "media-controls").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    com.use {
        withContext(com) {
            val controls = MediaControls.attach(Native.getComponentID(window)) { button ->
                SwingUtilities.invokeLater {
                    val playing = player.state.value.playing
                    when (button) {
                        MediaButton.Play -> if (!playing) player.toggle()
                        MediaButton.Pause -> if (playing) player.toggle()
                        MediaButton.Next -> player.next()
                        MediaButton.Previous -> player.previous()
                    }
                }
            } ?: return@withContext
            player.state.collect { controls.update(it) }
        }
    }
}

/** About the size of a browser window: most of the screen, leaving the desktop visible at the sides. */
private fun startSize(): DpSize {
    val bounds = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val width = (bounds.width * 0.73f).coerceIn(960f, 1600f)
    val height = (bounds.height * 0.94f).coerceIn(640f, 1100f)
    return DpSize(width.dp, height.dp)
}

private interface Dwm : com.sun.jna.Library {
    fun DwmSetWindowAttribute(hwnd: com.sun.jna.Pointer, attribute: Int, value: com.sun.jna.ptr.IntByReference, size: Int): Int
}

/** Asks Windows for a black title bar (Windows 11) or at least a dark one (Windows 10). */
private fun darkTitleBar(window: java.awt.Window) {
    if (!com.sun.jna.Platform.isWindows()) return
    runCatching {
        val dwm = Native.load("dwmapi", Dwm::class.java)
        val hwnd = com.sun.jna.Pointer(Native.getComponentID(window))
        fun set(attribute: Int, value: Int) = dwm.DwmSetWindowAttribute(hwnd, attribute, com.sun.jna.ptr.IntByReference(value), 4)
        set(20, 1) // DWMWA_USE_IMMERSIVE_DARK_MODE
        set(35, 0x00000000) // DWMWA_CAPTION_COLOR: black (COLORREF is 0x00BBGGRR)
        set(36, 0x00F7F5F5) // DWMWA_TEXT_COLOR
        set(34, 0x00000000) // DWMWA_BORDER_COLOR
    }
}

/**
 * A window app has no console, so a crash would just close it. Instead the reason goes to
 * %APPDATA%\Echo\crash.log and a message box says where to find it.
 */
private fun reportCrash(e: Throwable) {
    val log = File(dataDir(), "crash.log")
    runCatching {
        log.parentFile.mkdirs()
        log.appendText("${java.time.LocalDateTime.now()}\n${e.stackTraceToString()}\n")
    }
    runCatching {
        javax.swing.JOptionPane.showMessageDialog(
            null,
            "Echo закрылась из-за ошибки:\n${e}\n\nПодробности в $log",
            "Echo",
            javax.swing.JOptionPane.ERROR_MESSAGE,
        )
    }
}

fun main() {
    // A failure on a background thread is only written down: the app keeps running, as before.
    Thread.setDefaultUncaughtExceptionHandler { _, e ->
        runCatching { File(dataDir(), "crash.log").appendText("${java.time.LocalDateTime.now()}\n${e.stackTraceToString()}\n") }
        e.printStackTrace()
    }
    try {
        start()
    } catch (e: Throwable) {
        reportCrash(e)
        kotlin.system.exitProcess(1)
    }
}

private fun start() {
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
    val shortcuts = Shortcuts()
    application {
        Window(
            onKeyEvent = { shortcuts.handle(it) },
            onCloseRequest = {
                player?.reportCurrent()
                library.flush()
                player?.release()
                server.stop()
                exitApplication()
            },
            title = "Echo",
            state = rememberWindowState(position = WindowPosition(Alignment.Center), size = startSize()),
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = java.awt.Dimension(960, 640)
                window.background = java.awt.Color.BLACK
                darkTitleBar(window)
            }
            if (player == null) {
                Box(Modifier.fillMaxSize().background(Ink.Background).padding(24.dp), Alignment.Center) {
                    Text("Для воспроизведения нужен VLC 3 (64-bit): videolan.org", color = Ink.Text)
                }
            } else {
                App(library, player, wave, File(dataDir(), "search-history.txt"), shortcuts)
                LaunchedEffect(Unit) { systemMediaControls(window, player) }
            }
        }
    }
}
