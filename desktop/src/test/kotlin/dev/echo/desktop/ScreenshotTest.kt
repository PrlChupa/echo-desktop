package dev.echo.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.onNodeWithTag
import dev.echo.player.data.Library
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.junit.After
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the main screens at a browser-like window size into build/screenshots,
 * so the design can be looked at without clicking through the app. Covers stay empty (no network).
 */
@OptIn(ExperimentalTestApi::class)
class ScreenshotTest {
    private val dir = File.createTempFile("echo", "").apply { delete(); mkdirs() }
    private val library = Library(File(dir, "library.json"))
    private val player = Player.create(muted = true, resolve = { throw java.io.IOException("offline") })!!
    private val out = File("build/screenshots").apply { mkdirs() }

    private fun t(id: String, title: String, artist: String, sec: Long) = Track(id, title, artist, sec, null)

    private val tracks = listOf(
        t("1", "Midnight City", "M83", 243),
        t("2", "Get Lucky", "Daft Punk", 248),
        t("3", "Кукушка", "Кино", 397),
        t("4", "Instant Crush", "Daft Punk", 337),
        t("5", "Wait", "M83", 343),
        t("6", "Группа крови", "Кино", 285),
    )

    @After
    fun tearDown() = player.release()

    private fun SemanticsNodeInteractionsProvider.shot(name: String) {
        ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    @Test
    fun screens() = runDesktopComposeUiTest(1400, 960) {
        tracks.take(4).forEach { library.toggleFavorite(it) }
        tracks.forEach { library.recordListen(it, completed = true, skipped = false) }
        library.createPlaylist("Ночь", tracks)
        library.createPlaylist("Дорога", tracks.take(2))
        setContent { App(library, player, Wave(library)) }
        shot("1-wave-idle")

        runOnIdle { player.play(tracks[1], tracks) }
        shot("2-wave-with-bar")

        // Dragging the time: the page blurs and the target time fills the middle.
        runOnIdle { player.seek(0) }
        onNodeWithTag("time-scrubber").performMouseInput {
            moveTo(centerLeft)
            press()
            moveTo(centerLeft + androidx.compose.ui.geometry.Offset(20f, 0f))
            moveTo(center)
        }
        mainClock.advanceTimeBy(500)
        onNodeWithTag("scrub-readout").assertExists()
        shot("10-scrubbing")
        onNodeWithTag("time-scrubber").performMouseInput { release() }
        mainClock.advanceTimeBy(500)
        onNodeWithTag("scrub-readout").assertDoesNotExist()

        // Dragging the volume: same blur, the level large in the middle; it stays while held
        // and goes a moment after it's let go.
        onNodeWithTag("volume-bar").performMouseInput {
            moveTo(centerRight)
            press()
            moveTo(centerRight - androidx.compose.ui.geometry.Offset(20f, 0f))
            moveTo(center)
        }
        mainClock.advanceTimeBy(2000)
        onNodeWithTag("volume-readout").assertExists()
        // The bar follows the pointer exactly: let go mid-bar, the level is about half.
        runOnIdle { org.junit.Assert.assertTrue("громкость ${player.state.value.volume}", player.state.value.volume in 45..55) }
        shot("11-volume")
        onNodeWithTag("volume-bar").performMouseInput { release() }
        mainClock.advanceTimeBy(300)
        onNodeWithTag("volume-readout").assertExists()
        mainClock.advanceTimeBy(1500)
        onNodeWithTag("volume-readout").assertDoesNotExist()

        onNodeWithTag("rail-favorites").performClick()
        shot("3-favorites")

        onNode(hasTestTag("rail-playlist") and hasContentDescription("Ночь")).performClick()
        shot("4-playlist")

        onNodeWithContentDescription("Очередь").performClick()
        shot("5-queue")
        onNodeWithContentDescription("Закрыть очередь").performClick()

        onNodeWithTag("nav-search").performClick()
        shot("6-search")

        onNodeWithContentDescription("Открыть плеер").performClick()
        shot("7-full-player")
    }

    /** Settings in both themes, and the main pages in the light one. */
    @Test
    fun lightTheme() = runDesktopComposeUiTest(1400, 960) {
        try {
            tracks.take(4).forEach { library.toggleFavorite(it) }
            tracks.forEach { library.recordListen(it, completed = true, skipped = false) }
            library.createPlaylist("Ночь", tracks)
            setContent { App(library, player, Wave(library)) }
            runOnIdle { player.play(tracks[1], tracks) }
            onNodeWithTag("nav-settings").performClick()
            mainClock.advanceTimeBy(800)
            shot("12-settings-dark")
            onNodeWithTag("theme-1").performClick()
            mainClock.advanceTimeBy(800)
            shot("13-settings-light")
            onNodeWithTag("nav-wave").performClick()
            mainClock.advanceTimeBy(800)
            shot("14-wave-light")
            onNodeWithTag("rail-favorites").performClick()
            mainClock.advanceTimeBy(800)
            shot("15-favorites-light")
            onNodeWithContentDescription("Очередь").performClick()
            mainClock.advanceTimeBy(800)
            shot("16-queue-light")
            onNodeWithContentDescription("Закрыть очередь").performClick()
            onNodeWithContentDescription("Открыть плеер").performClick()
            mainClock.advanceTimeBy(800)
            shot("17-full-player-light")
            onNodeWithContentDescription("Свернуть").performClick()
            mainClock.advanceTimeBy(800)
            onNodeWithTag("nav-settings").performClick()
            onNodeWithTag("language").performClick()
            onNodeWithTag("language-en").performClick()
            onNodeWithTag("theme-0").performClick()
            mainClock.advanceTimeBy(800)
            shot("18-settings-english")
            onNodeWithTag("nav-wave").performClick()
            mainClock.advanceTimeBy(800)
            shot("19-wave-english")
            // Languages in other scripts: the fonts must have their letters.
            for (code in listOf("ja", "ko", "zh")) {
                runOnIdle { Lang.current = Language.of(code)!! }
                mainClock.advanceTimeBy(800)
                shot("20-wave-$code")
            }
            runOnIdle { Lang.current = Language.Ru }
            onNodeWithTag("nav-settings").performClick()
            onNodeWithTag("report-text").performTextInput("После перемотки пропал звук")
            onNodeWithText("Что ещё попадёт в отчёт").performClick()
            mainClock.advanceTimeBy(800)
            shot("21-report")
        } finally {
            Ink.mode = ThemeMode.Dark
            Lang.current = Language.Ru
        }
    }

    /** The full player and the main window washed in a cover's color, dark and light. Covers are offline: the color is given. */
    @Test
    fun coverTint() = runDesktopComposeUiTest(1400, 960) {
        try {
            // Offline, the player skips through the queue: every track has the same cover color.
            tracks.forEach { CoverTint.remember(it.id, 0xC0392B) }
            setContent { App(library, player, Wave(library)) }
            runOnIdle { player.play(tracks[1], tracks) }
            mainClock.advanceTimeBy(1500)
            onNodeWithTag("cover-glow").assertExists()
            shot("24-cover-tint-window")
            onNodeWithContentDescription("Открыть плеер").performClick()
            mainClock.advanceTimeBy(1500)
            shot("25-cover-tint-player")
            runOnIdle { Ink.mode = ThemeMode.Light }
            mainClock.advanceTimeBy(1500)
            shot("26-cover-tint-player-light")
            // Off: back to black and white.
            runOnIdle { CoverTint.on = false }
            mainClock.advanceTimeBy(1500)
            onNodeWithTag("cover-glow").assertDoesNotExist()
        } finally {
            Ink.mode = ThemeMode.Dark
            CoverTint.on = true
            tracks.forEach { CoverTint.forget(it.id) }
        }
    }

    /** The island in each of its shapes, on a grey desktop-like backdrop. */
    @Test
    fun island() = runDesktopComposeUiTest(440, 200) {
        val state = PlayerState(queue = tracks, index = 0, playing = true, positionMs = 83_000, lengthMs = 243_000)
        var shape by androidx.compose.runtime.mutableStateOf(IslandShape.Rest)
        setContent {
            EchoTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier
                        .fillMaxSize()
                        .background(androidx.compose.ui.graphics.Color(0xFF5A5F66))
                        .padding(top = 12.dp),
                    contentAlignment = androidx.compose.ui.Alignment.TopCenter,
                ) {
                    IslandPill(state, null, shape, shape.width, shape.height, shape.corner, onOpen = {})
                }
            }
        }
        for ((i, s) in IslandShape.entries.withIndex()) {
            runOnIdle { shape = s }
            mainClock.advanceTimeBy(800)
            shot("22-island-${i + 1}-${s.name.lowercase()}")
        }
    }

    /** The words in the full player and the line being sung in the opened island. */
    @Test
    fun lyrics() = runDesktopComposeUiTest(1400, 960) {
        val words = Lyrics.Synced(
            listOf(
                LyricLine(0, ""),
                LyricLine(16_000, "Waiting in a car"),
                LyricLine(20_000, "Waiting for a ride in the dark"),
                LyricLine(25_000, "The night city grows"),
                LyricLine(29_000, "Look at the horizon glow"),
                LyricLine(33_000, ""),
                LyricLine(41_000, "Waiting in a car"),
                LyricLine(45_000, "Waiting for a ride in the dark"),
                LyricLine(50_000, "Drinking in the lounge"),
                LyricLine(54_000, "Following the neon signs"),
            ),
        )
        LyricsSource.store = LyricsStore(
            LyricsCache(File(dir, "lyrics")),
            fetch = { words },
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        )
        try {
            setContent { App(library, player, Wave(library)) }
            runOnIdle { player.play(tracks[0], tracks) }
            onNodeWithContentDescription("Открыть плеер").performClick()
            mainClock.advanceTimeBy(800)
            onNodeWithTag("lyrics-toggle").performClick()
            runOnIdle { player.seek(26_000) }
            mainClock.advanceTimeBy(1500)
            onNodeWithText("The night city grows").assertExists()
            shot("23-lyrics")
        } finally {
            LyricsSource.store = null
            LyricsView.shown = false
        }
    }

    @Test
    fun islandShowsArtistNotLyrics() = runDesktopComposeUiTest(440, 200) {
        LyricsSource.store = LyricsStore(
            LyricsCache(File(dir, "lyrics")),
            fetch = { Lyrics.Synced(listOf(LyricLine(80_000, "Waiting for a ride in the dark, the night city grows"))) },
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        )
        try {
            val state = PlayerState(queue = tracks, index = 0, playing = false, positionMs = 83_000, lengthMs = 243_000)
            setContent {
                EchoTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier
                            .fillMaxSize()
                            .background(androidx.compose.ui.graphics.Color(0xFF5A5F66))
                            .padding(top = 12.dp),
                        contentAlignment = androidx.compose.ui.Alignment.TopCenter,
                    ) {
                        val s = IslandShape.Open
                        IslandPill(state, null, s, s.width, s.height, s.corner, onOpen = {})
                    }
                }
            }
            mainClock.advanceTimeBy(800)
            onNodeWithTag("island-artist").assertExists()
            onNodeWithTag("island-lyric").assertDoesNotExist()
            shot("24-island-artist")
        } finally {
            LyricsSource.store = null
        }
    }

    @Test
    fun trayMenu() = runDesktopComposeUiTest(300, 260) {
        setContent {
            EchoTheme {
                androidx.compose.foundation.layout.Box(
                    androidx.compose.ui.Modifier.background(androidx.compose.ui.graphics.Color(0xFF202020)).padding(20.dp),
                ) {
                    val state by player.state.collectAsState()
                    TrayMenu(state, player, onOpen = {}, onQuit = {})
                }
            }
        }
        mainClock.advanceTimeBy(600)
        shot("8-tray-menu-idle")
        runOnIdle { player.play(tracks[1], tracks) }
        mainClock.advanceTimeBy(600)
        shot("9-tray-menu-playing")
    }
}
