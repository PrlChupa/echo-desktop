package dev.echo.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.echo.player.data.Library
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class BackdropTest {
    private val dir = File.createTempFile("echo-backdrop", "").apply { delete(); mkdirs() }
    private val data = File(dir, "data")

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun picture(name: String, w: Int, h: Int, format: String = "png"): File {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color(40, 90, 160)
        g.fillRect(0, 0, w, h)
        g.dispose()
        return File(dir, name).also { ImageIO.write(img, format, it) }
    }

    private fun backdrops() = data.listFiles().orEmpty().map { it.name }.sorted()

    @Test
    fun installCopiesAsBackdropAndReplacesThePrevious() {
        val first = BackdropFiles.install(picture("sea.png", 10, 10), data)
        assertEquals(File(data, "backdrop.png"), first)
        assertEquals(listOf("backdrop.png"), backdrops())

        val second = BackdropFiles.install(picture("Forest.JPG", 10, 10, "jpg"), data)
        assertEquals("backdrop.jpg", second.name)
        assertEquals(listOf("backdrop.jpg"), backdrops())
        // The original stays where it was.
        assertTrue(File(dir, "Forest.JPG").isFile)
    }

    @Test
    fun installingTheCurrentBackdropAgainKeepsIt() {
        val current = BackdropFiles.install(picture("sea.png", 10, 10), data)
        val size = current.length()
        val again = BackdropFiles.install(current, data)
        assertEquals(current, again)
        assertEquals(size, again.length())
        assertEquals(listOf("backdrop.png"), backdrops())
    }

    @Test
    fun clearRemovesOnlyTheBackdrop() {
        BackdropFiles.install(picture("sea.png", 10, 10), data)
        File(data, "settings.json").writeText("{}")
        BackdropFiles.clear(data)
        assertEquals(listOf("settings.json"), backdrops())
    }

    @Test
    fun onlyPictureExtensions() {
        assertTrue(BackdropFiles.isPicture(File("a.WEBP")))
        assertTrue(BackdropFiles.isPicture(File("a.jpeg")))
        assertFalse(BackdropFiles.isPicture(File("a.gif")))
        assertFalse(BackdropFiles.isPicture(File("a")))
    }

    @Test
    fun bigPicturesAreScaledDownToTheLongSide() {
        val wide = BackdropDecoder.decode(picture("wide.png", 4000, 1000))!!
        assertEquals(BackdropDecoder.MAX_SIDE, wide.width)
        assertEquals(640, wide.height)

        val tall = BackdropDecoder.decode(picture("tall.jpg", 600, 3000, "jpg"), maxSide = 1500)!!
        assertEquals(300, tall.width)
        assertEquals(1500, tall.height)
    }

    @Test
    fun smallPicturesKeepTheirSize() {
        val small = BackdropDecoder.decode(picture("small.bmp", 320, 200, "bmp"))!!
        assertEquals(320, small.width)
        assertEquals(200, small.height)
    }

    @Test
    fun missingOrBrokenFilesGiveNothing() {
        assertNull(BackdropDecoder.decode(File(dir, "nope.png")))
        val broken = File(dir, "broken.jpg").apply { writeText("not a picture") }
        assertNull(BackdropDecoder.decode(broken))
        assertNull(BackdropDecoder.load(broken.path))
        assertNull(BackdropDecoder.load(null))
    }

    @Test
    fun decodedOnceAndRedoneWhenTheFileChanges() {
        val file = BackdropFiles.install(picture("sea.png", 100, 50), data)
        val first = BackdropDecoder.load(file.path)
        assertNotNull(first)
        assertSame(first, BackdropDecoder.peek(file.path))
        assertSame(first, BackdropDecoder.load(file.path))

        // A new picture under the same name: decoded anew.
        val replaced = BackdropFiles.install(picture("other.png", 30, 60), data)
        replaced.setLastModified(file.lastModified() + 5000)
        assertNull(BackdropDecoder.peek(replaced.path))
        assertEquals(30, BackdropDecoder.load(replaced.path)!!.width)
    }

    private fun SemanticsNodeInteractionsProvider.shot(name: String) {
        val out = File("build/screenshots").apply { mkdirs() }
        ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(out, "$name.png"))
    }

    /** A loud picture, so the veil and the blur under the glass are easy to judge. */
    private fun loud(): File {
        val w = 3200
        val h = 2000
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.paint = java.awt.GradientPaint(0f, 0f, Color(255, 120, 30), w.toFloat(), h.toFloat(), Color(30, 90, 255))
        g.fillRect(0, 0, w, h)
        g.color = Color(255, 240, 80)
        for (i in 0 until 12) g.fillOval(i * 280, (i % 3) * 600 + 200, 220, 220)
        g.color = Color.WHITE
        for (y in 0 until h step 80) g.fillRect(0, y, w, 6)
        g.dispose()
        return File(dir, "loud.jpg").also { ImageIO.write(img, "jpg", it) }
    }

    @Test
    fun looksInBothThemes() = runDesktopComposeUiTest(1400, 960) {
        val library = Library(File(dir, "library.json"))
        val player = Player.create(muted = true, resolve = { throw java.io.IOException("offline") })!!
        val tracks = listOf(Track("1", "Midnight City", "M83", 243, null), Track("2", "Get Lucky", "Daft Punk", 248, null))
        try {
            library.toggleFavorite(tracks[0])
            library.createPlaylist("Ночь", tracks)
            BackdropImage.path = BackdropFiles.install(loud(), data).path
            setContent { App(library, player, Wave(library)) }
            runOnIdle { player.play(tracks[1], tracks) }
            mainClock.advanceTimeBy(1500)
            waitUntil(timeoutMillis = 20_000) { BackdropImage.showing }
            mainClock.advanceTimeBy(1000)
            onNodeWithTag("backdrop").assertExists()
            shot("30-backdrop-wave-dark")
            onNodeWithTag("nav-settings").performClick()
            onNodeWithTag("settings-Look").performClick()
            mainClock.advanceTimeBy(800)
            onNodeWithTag("backdrop-thumb").assertExists()
            onNodeWithTag("backdrop-remove").assertExists()
            shot("31-backdrop-settings-dark")
            onNodeWithTag("theme-1").performClick()
            mainClock.advanceTimeBy(800)
            shot("32-backdrop-settings-light")
            onNodeWithTag("nav-wave").performClick()
            mainClock.advanceTimeBy(800)
            shot("33-backdrop-wave-light")
            runOnIdle { Ink.mode = ThemeMode.Dark }
            onNodeWithTag("nav-settings").performClick()
            onNodeWithTag("settings-Look").performClick()
            mainClock.advanceTimeBy(800)
            // "Убрать" without touching the real data folder: just the state.
            runOnIdle { BackdropImage.path = null }
            mainClock.advanceTimeBy(1000)
            onNodeWithTag("backdrop").assertDoesNotExist()
            onNodeWithTag("backdrop-remove").assertDoesNotExist()
            runOnIdle { assertFalse(BackdropImage.showing) }
        } finally {
            Ink.mode = ThemeMode.Dark
            BackdropImage.path = null
            player.release()
        }
    }
}
