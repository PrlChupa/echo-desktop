package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.echo.player.data.Library
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class SceneryTest {
    private val dir = File.createTempFile("echo-scenery", "").apply { delete(); mkdirs() }
    private val out = File("build/screenshots").apply { mkdirs() }
    private val scenes = ThemeMode.entries.filter { it >= ThemeMode.Forest }

    @After
    fun tearDown() {
        Ink.mode = ThemeMode.Dark
        Scenery.on = false
        Scenery.seconds = 40f
        PlayerLook.style = PlayerStyle.Classic
        dir.deleteRecursively()
    }

    private fun SemanticsNodeInteractionsProvider.shot(name: String): BufferedImage =
        onAllNodes(isRoot())[0].captureToImage().toAwtImage().also { ImageIO.write(it, "png", File(out, "$name.png")) }

    private fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

    /** Every scene moves, and words read over it: text over any point, the quieter ones over nearly all of them. */
    @Test
    fun scenesMoveAndTextReadsOverThem() {
        Scenery.on = true
        for (mode in scenes) runDesktopComposeUiTest(1280, 800) {
            Ink.mode = mode
            Scenery.seconds = 40f
            setContent { EchoTheme { Box(Modifier.fillMaxSize().background(Ink.Background)) { Scene() } } }
            val pictures = (0 until 6).map { i ->
                runOnIdle { Scenery.seconds = 40f + i * 3.7f }
                waitForIdle()
                if (i == 0) shot("60-scene-${mode.name}") else onAllNodes(isRoot())[0].captureToImage().toAwtImage()
            }
            val tones = pictures.flatMap { p ->
                (0 until p.height step 5).flatMap { y -> (0 until p.width step 5).map { x -> Color(p.getRGB(x, y)).luminance() } }
            }
            val palette = Ink.palette
            fun share(ink: Color, least: Float) = tones.count { contrast(it, ink.luminance()) < least }.toFloat() / tones.size
            val moved = (0 until 800 step 4).sumOf { y -> (0 until 1280 step 4).count { x -> pictures[0].getRGB(x, y) != pictures[1].getRGB(x, y) } } / (320f * 200f)
            println("$mode: moved $moved, text under 4.5 on ${share(palette.text, 4.5f)}, muted ${share(palette.muted, 4.5f)}")
            assertTrue("$mode moves", moved > 0.002f)
            assertTrue("$mode: text reads", share(palette.text, 4.5f) < 0.004f)
            assertTrue("$mode: muted text reads", share(palette.muted, 4.5f) < 0.03f)
        }
    }

    /** The whole app in each theme. Apart from the players: drawn without a video card, both together brush the minute a test is given. */
    @Test
    fun pages() = inTheApp {
        for (mode in scenes) {
            runOnIdle { Ink.mode = mode }
            mainClock.advanceTimeBy(1500)
            shot("61-page-${mode.name}")
        }
    }

    /** The player over the page in each theme, then the switch in the settings. */
    @Test
    fun players() = inTheApp {
        runOnIdle { Lang.current = Language.Ru }
        SmokeTexture.get()
        onNodeWithContentDescription("Открыть плеер").performClick()
        for (mode in scenes) {
            runOnIdle { Ink.mode = mode }
            mainClock.advanceTimeBy(1500)
            waitForIdle()
            shot("63-player-${mode.name}")
            // Under the player the page doesn't draw its own: one scene, not two.
            assertEquals(1, onAllNodesWithTag("scene").fetchSemanticsNodes().size)
        }
        onNodeWithContentDescription("Свернуть").performClick()
        mainClock.advanceTimeBy(1500)
        onNodeWithTag("nav-settings").performClick()
        onNodeWithTag("settings-Look").performClick()
        mainClock.advanceTimeBy(1500)
        shot("62-settings")
        onNodeWithTag("live-background-0").performClick()
        mainClock.advanceTimeBy(1500)
        assertFalse(Scenery.on)
        onAllNodesWithTag("scene").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    /** The app with a song playing and living backgrounds on. */
    private fun inTheApp(check: DesktopComposeUiTest.() -> Unit) {
        val library = Library(File(dir, "library.json"))
        val tracks = listOf(
            Track("1", "Midnight City", "M83", 243, null),
            Track("2", "Get Lucky", "Daft Punk", 248, null),
            Track("3", "Кукушка", "Кино", 397, null),
        )
        tracks.forEach { library.toggleFavorite(it); library.recordListen(it, completed = true, skipped = false) }
        val player = Player.create(muted = true, resolve = { throw java.io.IOException("offline") })!!
        try {
            Scenery.on = true
            PlayerLook.style = PlayerStyle.Vinyl
            runDesktopComposeUiTest(1400, 900) {
                Ink.mode = ThemeMode.Forest
                setContent { App(library, player, Wave(library)) }
                runOnIdle { player.play(tracks[1], tracks) }
                check()
            }
        } finally {
            player.release()
        }
    }

    @Test
    fun onlyColourThemesHaveOne() {
        Scenery.on = true
        assertFalse(Scenery.shows(ThemeMode.Dark))
        assertFalse(Scenery.shows(ThemeMode.System))
        assertTrue(scenes.all { Scenery.shows(it) })
        Scenery.on = false
        assertFalse(Scenery.shows(ThemeMode.Forest))
    }

    @Test
    fun theChoiceIsRemembered() {
        val file = File(dir, "settings.properties")
        assertEquals(!Graphics.weakMachine, Settings(file).liveBackground)
        Settings(file).liveBackground = false
        assertFalse(Settings(file).liveBackground)
        Settings(file).liveBackground = true
        assertTrue(Settings(file).liveBackground)
    }

    @Test
    fun nothingAppearsOrGoesWithAJump() {
        assertEquals(0f, breath(0f), 1e-4f)
        assertEquals(1f, breath(0.5f), 1e-4f)
        assertEquals(0f, breath(1f), 1e-4f)
    }

    /** Runs [pace] over frames that come [gaps] apart, for [seconds]; the gaps between those it draws. */
    private fun drawn(pace: FramePace, seconds: Int, from: Long = 1L, gaps: (Int) -> Double): List<Double> {
        val out = mutableListOf<Double>()
        var now = from
        var last = from
        var i = 0
        while (now < from + seconds * 1_000_000_000L) {
            if (pace.due(now)) {
                if (now != last) out += (now - last) / 1e6
                last = now
            }
            now += (gaps(i++) * 1e6).toLong()
        }
        return out
    }

    @Test
    fun everyEvenFrameIsDrawnWhateverTheRate() {
        for (gap in listOf(1000 / 165.0, 1000 / 144.0, 1000 / 120.0, 1000 / 60.0, 1000 / 30.0)) {
            val pace = FramePace()
            val all = drawn(pace, 10) { gap }
            assertEquals(1, pace.every)
            assertEquals(10_000 / gap, all.size.toDouble(), 2.0)
        }
    }

    /** One late frame in ten, and a page that opens slowly, are no reason to slow down. */
    @Test
    fun aFewLateFramesChangeNothing() {
        val pace = FramePace()
        drawn(pace, 20) { i -> if (i % 10 == 0 || i in 600..700) 25.0 else 1000 / 120.0 }
        assertEquals(1, pace.every)
    }

    @Test
    fun aComputerThatCannotKeepUpGetsFewerButEvenFrames() {
        val beat = 1000 / 120.0
        val pace = FramePace()
        // Drawing every frame is too much: every other one is late. Every second one is fine.
        val late = drawn(pace, 10) { i -> if (pace.every == 1 && i % 2 == 0) 2 * beat else beat }
        assertEquals(2, pace.every)
        assertTrue(late.takeLast(300).all { it > 1.9 * beat && it < 2.1 * beat })
        // Later it looks whether the computer has got its breath back.
        drawn(pace, 40, from = 10_000_000_001L) { beat }
        assertEquals(1, pace.every)
    }

    @Test
    fun neverFewerThanThirtyASecond() {
        val pace = FramePace()
        drawn(pace, 20) { i -> if (i % 2 == 0) 1000 / 30.0 else 1000 / 60.0 }
        assertTrue(pace.every <= 2)
    }

    /** Every second frame of a 240 Hz screen, and the clock doesn't even ask for the others. */
    @Test
    fun aVeryFastScreenGetsEverySecondFrame() {
        val pace = FramePace()
        assertEquals(0L, pace.restNanos)
        drawn(pace, 60) { 1000 / 240.0 }
        assertEquals(2, pace.every)
        // Wakes between the frame left out and the one to draw.
        assertTrue(pace.restNanos / 1e6 in 4.2..8.3)
    }

    @Test
    fun aLowBatteryAndTheEnergySaverSpareTheComputer() {
        assertFalse(Power.spares(plugged = 0, percent = 21, saver = 0))
        assertTrue(Power.spares(plugged = 0, percent = 20, saver = 0))
        assertFalse("charging", Power.spares(plugged = 1, percent = 5, saver = 0))
        assertTrue("turned on by hand", Power.spares(plugged = 1, percent = 90, saver = 1))
        assertFalse("no battery", Power.spares(plugged = 1, percent = 255, saver = 0))
        assertFalse("unknown", Power.spares(plugged = 255, percent = 255, saver = 0))
        Power.read() // asks this very computer: must not fail
    }

    /** Every triangle is made of points of its own sheet, and the alpha never spills into the colour. */
    @Test
    fun clothIsSewnRight() {
        val cloth = Cloth(sheets = 3, cols = 5, rows = 4)
        assertEquals(3 * 4 * 3 * 6, cloth.indices.size)
        cloth.indices.toList().chunked(3).forEachIndexed { i, corners ->
            val sheet = i / (4 * 3 * 2)
            assertTrue(corners.all { it / 20 == sheet })
            assertEquals(3, corners.toSet().size)
        }
        cloth.set(1, 2, 3, 7f, 9f, 0x123456, 0.5f)
        val at = 20 + 3 * 5 + 2
        assertEquals(7f, cloth.points[at * 2], 0f)
        assertEquals(9f, cloth.points[at * 2 + 1], 0f)
        assertEquals(0x80123456.toInt(), cloth.colors[at])
        cloth.set(0, 0, 0, 0f, 0f, 0xFFFFFF, 3f)
        assertEquals(-1, cloth.colors[0])
        cloth.set(0, 0, 0, 0f, 0f, 0xFFFFFF, -1f)
        assertEquals(0xFFFFFF, cloth.colors[0])
    }
}
