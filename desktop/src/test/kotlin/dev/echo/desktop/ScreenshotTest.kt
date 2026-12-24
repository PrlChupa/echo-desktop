package dev.echo.desktop

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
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
            for (section in SettingsSection.entries) {
                onNodeWithTag("settings-${section.name}").performClick()
                mainClock.advanceTimeBy(1200)
                shot("12-settings-${section.name}")
                onNodeWithContentDescription("Назад").performClick()
                mainClock.advanceTimeBy(800)
            }
            onNodeWithTag("settings-Look").performClick()
            onNodeWithTag("theme-Ocean").performClick()
            mainClock.advanceTimeBy(800)
            org.junit.Assert.assertEquals(ThemeMode.Ocean, Ink.mode)
            shot("14-settings-ocean")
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
            runOnIdle { Ink.mode = ThemeMode.Dark }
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
            onNodeWithTag("settings-Report").performClick()
            onNodeWithTag("report-text").performTextInput("После перемотки пропал звук")
            onNodeWithText("Что ещё попадёт в отчёт").performClick()
            mainClock.advanceTimeBy(800)
            shot("21-report")
        } finally {
            Ink.mode = ThemeMode.Dark
            Lang.current = Language.Ru
        }
    }

    /** The pictures beside the settings follow what is picked, also above the controls of a narrow window. */
    @Test
    fun settingsPreviews() = runDesktopComposeUiTest(1400, 760) {
        var section by androidx.compose.runtime.mutableStateOf(SettingsSection.Player)
        var width by androidx.compose.runtime.mutableStateOf(1400)
        try {
            setContent {
                EchoTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.background(Ink.Background).width(width.dp).fillMaxHeight(),
                    ) { SettingsSectionScreen(section, PlayerState(), null, onBack = {}) }
                }
            }
            fun pick(name: String, change: () -> Unit) {
                runOnIdle(change)
                mainClock.advanceTimeBy(1500)
                shot("22-preview-$name")
            }
            pick("vinyl") { PlayerLook.style = PlayerStyle.Vinyl; Ink.mode = ThemeMode.Ocean }
            pick("look") { section = SettingsSection.Look; Ink.mode = ThemeMode.Forest; Scenery.on = true }
            pick("taskbar-left") { section = SettingsSection.Mini; Island.mode = MiniPlayer.Taskbar; Island.taskbarSide = TaskbarSide.Left }
            pick("taskbar-right") { Island.taskbarSide = TaskbarSide.Right }
            pick("island") { Island.mode = MiniPlayer.Island }
            onNodeWithTag("preview-mini").performMouseInput { moveTo(center) }
            pick("island-open") {}
            pick("fade") { section = SettingsSection.Sound; TrackFade.seconds = 10 }
            pick("narrow") { section = SettingsSection.Player; width = 700 }
        } finally {
            Ink.mode = ThemeMode.Dark
            PlayerLook.style = PlayerStyle.Classic
            Island.mode = MiniPlayer.Island
            Island.taskbarSide = TaskbarSide.Left
            Scenery.on = false
            TrackFade.seconds = 0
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

    /** The record with a cover on it, in both themes: how it looks, its arc and the button that switches back. */
    @Test
    fun vinyl() = runDesktopComposeUiTest(1456, 860) {
        val cover = File(dir, "cover.png")
        java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply {
                paint = java.awt.GradientPaint(0f, 0f, java.awt.Color(0x20, 0x20, 0x28), 600f, 600f, java.awt.Color(0xC8, 0xB0, 0x90))
                fillRect(0, 0, 600, 600)
                color = java.awt.Color(0xF0, 0xF0, 0xF0)
                fillOval(330, 90, 170, 170)
                dispose()
            }
            ImageIO.write(this, "png", cover)
        }
        val lines = listOf("Waiting in a car", "Waiting for a ride in the dark", "The night city grows", "Look and see her eyes, they glow", "Waiting in a car", "Drinking in the lounge", "Following the neon signs")
        LyricsSource.store = LyricsStore(
            LyricsCache(File(dir, "lyrics")),
            fetch = { Lyrics.Synced(lines.mapIndexed { i, l -> LyricLine(16_000L + i * 4_500, l) }) },
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        )
        SmokeTexture.get()
        val tracks = tracks.map { it.copy(thumbnail = cover.toURI().toString()) }
        try {
            setContent { App(library, player, Wave(library)) }
            runOnIdle { player.play(tracks[0], tracks) }
            onNodeWithContentDescription("Открыть плеер").performClick()
            mainClock.advanceTimeBy(800)
            onNodeWithTag("player-style").performClick()
            runOnIdle { player.seek(26_000) }
            mainClock.advanceTimeBy(1500)
            waitForIdle()
            Thread.sleep(700)
            mainClock.advanceTimeBy(500)
            onNodeWithTag("vinyl").assertExists()
            shot("30-vinyl")
            // The arc is a time bar: its middle is the middle of the track.
            onNodeWithTag("time-arc").performMouseInput {
                val r = minOf(height * 0.56f, width * 0.36f)
                val middle = androidx.compose.ui.geometry.Offset(r * 0.32f + r + 28f, height / 2f)
                moveTo(middle + androidx.compose.ui.geometry.Offset(-2f, 60f)); press(); moveTo(middle)
            }
            mainClock.advanceTimeBy(400)
            shot("31-vinyl-scrub")
            onNodeWithTag("time-arc").performMouseInput { release() }
            mainClock.advanceTimeBy(400)
            runOnIdle { player.state.value.let { org.junit.Assert.assertEquals(it.lengthMs / 2f, it.positionMs.toFloat(), 4_000f) } }
            onNodeWithTag("sleep").performClick()
            mainClock.advanceTimeBy(400)
            onNodeWithTag("sleep-30").performClick()
            mainClock.advanceTimeBy(400)
            org.junit.Assert.assertTrue(onAllNodes(hasTestTag("sleep-left")).fetchSemanticsNodes().isNotEmpty())
            runOnIdle { Ink.mode = ThemeMode.Light }
            mainClock.advanceTimeBy(600)
            shot("32-vinyl-light")
            for (mode in ThemeMode.entries.filter { it >= ThemeMode.Forest }) {
                runOnIdle { Ink.mode = mode }
                mainClock.advanceTimeBy(600)
                shot("33-vinyl-${mode.name.lowercase()}")
            }
            runOnIdle { Ink.mode = ThemeMode.Light }
            onNodeWithTag("player-style").performClick()
            mainClock.advanceTimeBy(800)
            onNodeWithTag("vinyl").assertDoesNotExist()
        } finally {
            player.sleep.cancel()
            Ink.mode = ThemeMode.Dark
            PlayerLook.style = PlayerStyle.Classic
            LyricsSource.store = null
        }
    }

    /** The month from the profile, an artist from the month, and "back" the same way out. */
    @Test
    fun recapAndArtist() = runDesktopComposeUiTest(1400, 960) {
        tracks.forEachIndexed { i, t ->
            library.recordHeard(t, 3_000_000L / (i + 1))
            library.recordListen(t, completed = true, skipped = false)
        }
        val catalog = Catalog { url ->
            when {
                "/search/artist" in url -> """{"data":[{"id":1,"name":"M83","nb_fan":5}]}"""
                "/albums" in url -> """{"data":[{"id":10,"title":"Hurry Up, We're Dreaming","release_date":"2011-10-18","record_type":"album"}]}"""
                else -> """{"data":[]}"""
            }
        }
        setContent { App(library, player, Wave(library), catalog = catalog) }
        onNodeWithTag("nav-profile").performClick()
        mainClock.advanceTimeBy(500)
        shot("33-profile")
        onNodeWithTag("open-recap").performClick()
        mainClock.advanceTimeBy(1500)
        shot("34-recap")
        onAllNodes(hasTestTag("recap-artist"))[0].performClick()
        mainClock.advanceTimeBy(500)
        waitUntil(timeoutMillis = 30_000) { onAllNodes(hasTestTag("album")).fetchSemanticsNodes().isNotEmpty() }
        shot("35-artist")
        onNodeWithContentDescription("Назад").performClick()
        mainClock.advanceTimeBy(800)
        onNodeWithTag("recap-time").assertExists()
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
