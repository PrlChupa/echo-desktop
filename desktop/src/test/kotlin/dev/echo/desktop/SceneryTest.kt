package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toAwtImage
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

    /** The whole app in each theme: the page, then the player over it. */
    @Test
    fun pagesAndPlayers() {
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
                for (mode in scenes) {
                    runOnIdle { Ink.mode = mode }
                    mainClock.advanceTimeBy(1500)
                    shot("61-page-${mode.name}")
                }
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
                mainClock.advanceTimeBy(1500)
                shot("62-settings")
                onNodeWithTag("live-background-0").performClick()
                mainClock.advanceTimeBy(1500)
                assertFalse(Scenery.on)
                onAllNodesWithTag("scene").fetchSemanticsNodes().let { assertEquals(0, it.size) }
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
}
