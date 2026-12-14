package dev.echo.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.echo.player.data.Library
import dev.echo.player.data.PlayStat
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class ProfileTest {
    private val dir = File.createTempFile("echo-profile", "").apply { delete(); mkdirs() }

    @After
    fun tearDown() {
        Me.name = ""
        Me.avatar = null
        dir.deleteRecursively()
    }

    @Test
    fun initialIsTheFirstLetterInCapitals() {
        assertEquals("А", initialOf("аня"))
        assertEquals("M", initialOf("  max"))
        assertEquals("J", initialOf("«jane»"))
        assertEquals("7", initialOf("7even"))
        assertNull(initialOf(""))
        assertNull(initialOf("   "))
        assertNull(initialOf("!!!"))
        // Letters outside the basic plane stay whole.
        assertEquals("𐐀", initialOf("𐐨bc"))
    }

    @Test
    fun nameKeepsOneShortLine() {
        assertEquals("Аня Петрова", nameInput("Аня\nПетрова"))
        assertEquals("Аня", nameInput("  Аня"))
        assertEquals(NAME_MAX, nameInput("x".repeat(100)).length)
    }

    private fun stripes(width: Int, height: Int): BufferedImage {
        // Wide: red | green | blue, with green filling exactly the middle square.
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val side = minOf(width, height)
        val start = (width - side) / 2
        for (x in 0 until width) for (y in 0 until height) {
            val c = when {
                x < start -> Color.RED
                x >= start + side -> Color.BLUE
                else -> Color.GREEN
            }
            image.setRGB(x, y, c.rgb)
        }
        return image
    }

    @Test
    fun squareTakesTheMiddleAndScalesTo256() {
        val out = Avatars.square(stripes(3000, 1000))
        assertEquals(256, out.width)
        assertEquals(256, out.height)
        for ((x, y) in listOf(0 to 0, 255 to 255, 0 to 255, 128 to 128, 255 to 0)) {
            val c = Color(out.getRGB(x, y))
            assertTrue("($x,$y) = $c", c.green > 200 && c.red < 40 && c.blue < 40)
        }
        // Small pictures come out the same size too.
        val small = Avatars.square(stripes(90, 60))
        assertEquals(256, small.width)
        assertEquals(256, small.height)
        // Tall works like wide.
        assertEquals(256, Avatars.square(BufferedImage(400, 1200, BufferedImage.TYPE_INT_ARGB)).height)
    }

    @Test
    fun importSavesASquarePngReplacingTheOldOne() {
        val jpg = File(dir, "photo.jpg")
        ImageIO.write(stripes(800, 500), "jpg", jpg)
        val data = File(dir, "data")
        val saved = Avatars.import(jpg, data)
        assertNotNull(saved)
        assertEquals(File(data, "avatar.png"), saved)
        val first = ImageIO.read(saved)
        assertEquals(256, first.width)
        assertEquals(256, first.height)
        assertTrue(Color(first.getRGB(128, 128)).green > 200)

        val png = File(dir, "other.png")
        val blue = BufferedImage(300, 300, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { color = Color.BLUE; fillRect(0, 0, 300, 300); dispose() }
        }
        ImageIO.write(blue, "png", png)
        val again = Avatars.import(png, data)!!
        assertEquals(saved, again)
        assertTrue(Color(ImageIO.read(again).getRGB(10, 10)).blue > 200)
        // Nothing left over beside it.
        assertEquals(listOf("avatar.png"), data.list()!!.toList())
    }

    @Test
    fun notAPictureIsRefused() {
        val text = File(dir, "notes.png").apply { writeText("not a picture") }
        assertNull(Avatars.import(text, File(dir, "data")))
        assertFalse(File(dir, "data/avatar.png").exists())
    }

    @Test
    fun loadIsCachedUntilTheVersionChanges() {
        val data = File(dir, "data")
        ImageIO.write(stripes(300, 300), "png", File(dir, "a.png"))
        val file = Avatars.import(File(dir, "a.png"), data)!!
        val one = Avatars.load(file.path, 1)
        assertNotNull(one)
        assertTrue(Avatars.load(file.path, 1) === one)
        assertTrue(Avatars.cached(file.path, 1) === one)
        assertTrue(Avatars.load(file.path, 2) !== one)
        assertNull(Avatars.cached(file.path, 1))
        assertNull(Avatars.load(File(dir, "missing.png").path, 3))
    }

    private fun t(id: String, artist: String) = Track(id, "Song $id", artist, 200, null)

    @Test
    fun listeningSumsPlaysAndRanksArtists() {
        val stats = listOf(
            PlayStat(t("1", "Кино"), plays = 3),
            PlayStat(t("2", "Кино"), plays = 2),
            PlayStat(t("3", "M83"), plays = 4),
            PlayStat(t("4", "Daft Punk"), plays = 1),
            PlayStat(t("5", "Air"), plays = 1),
            PlayStat(t("6", "Skipped"), plays = 0, skips = 5),
        )
        val l = listening(stats)
        assertEquals(11, l.listens)
        assertEquals(listOf("Кино" to 5, "M83" to 4, "Air" to 1), l.topArtists)
        assertEquals(Listening(0, emptyList()), listening(emptyList()))
    }

    @Test
    fun pluralsInRussian() {
        val ru = RuStrings
        assertEquals("прослушивание", ru.profileListensWord(1))
        assertEquals("прослушивания", ru.profileListensWord(3))
        assertEquals("прослушиваний", ru.profileListensWord(12))
        assertEquals("плейлиста", ru.profilePlaylistsWord(22))
        assertEquals("плейлистов", ru.profilePlaylistsWord(5))
    }

    @Test
    fun avatarShowsLetterThenPersonThenPicture() = runDesktopComposeUiTest(300, 300) {
        Me.name = "аня"
        setContent { EchoTheme { ProfileAvatar(size = androidx.compose.ui.unit.Dp(120f)) } }
        onNodeWithTag("avatar-letter").assertTextEquals("А")
        runOnIdle { Me.name = "" }
        onNodeWithTag("avatar-person").assertExists()
        onNodeWithTag("avatar-letter").assertDoesNotExist()

        ImageIO.write(stripes(300, 300), "png", File(dir, "a.png"))
        val file = Avatars.import(File(dir, "a.png"), File(dir, "data"))!!
        runOnIdle { Me.avatar = file.path }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-picture")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("avatar-person").assertDoesNotExist()

        // A path that no longer points at a picture falls back to the letter.
        runOnIdle { Me.name = "max"; Me.avatar = File(dir, "gone.png").path }
        waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-letter")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("avatar-letter").assertTextEquals("M")
    }

    @Test
    fun profilePageEditsTheNameAndShowsTheMusic() = runDesktopComposeUiTest(1200, 900) {
        val library = Library(File(dir, "library.json"))
        listOf(t("1", "Кино"), t("2", "Кино"), t("3", "M83")).forEach {
            library.recordListen(it, completed = true, skipped = false)
            library.toggleFavorite(it)
        }
        library.createPlaylist("Ночь")
        val player = Player.create(muted = true, resolve = { throw java.io.IOException("offline") })!!
        try {
        setContent { App(library, player, Wave(library)) }
        onNodeWithTag("nav-profile").performClick()
        onNodeWithTag("profile").assertExists()
        onNodeWithText("Как тебя зовут").assertExists()
        onNodeWithTag("profile-name").performTextInput("Аня")
        runOnIdle { assertEquals("Аня", Me.name) }
        // The rail's avatar follows the name.
        onNodeWithText("Как тебя зовут").assertDoesNotExist()
        onNodeWithText("Твоя музыка").assertExists()
        // Three listens and three favorites.
        assertEquals(2, onAllNodes(androidx.compose.ui.test.hasText("3")).fetchSemanticsNodes().size)
        onNodeWithText("Кино").assertExists()
        onNodeWithText("2 прослушивания").assertExists()
        onNodeWithText("Выбрать фото").assertExists()
        onNodeWithTag("profile-photo-remove").assertDoesNotExist()
        } finally {
            player.release()
        }
    }

    /** The page as it looks, into build/screenshots: with a letter, then a picture, then in light. */
    @Test
    fun screenshots() = runDesktopComposeUiTest(1400, 960) {
        val out = File("build/screenshots").apply { mkdirs() }
        fun shot(name: String) = ImageIO.write(
            onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage().toAwtImage(), "png", File(out, "$name.png"),
        )
        val library = Library(File(dir, "library.json"))
        listOf(t("1", "Кино"), t("2", "Кино"), t("3", "M83"), t("4", "Daft Punk"), t("5", "Кино")).forEach {
            library.recordListen(it, completed = true, skipped = false)
            library.toggleFavorite(it)
        }
        library.recordListen(t("3", "M83"), completed = true, skipped = false)
        library.createPlaylist("Ночь")
        library.createPlaylist("Дорога")
        val player = Player.create(muted = true, resolve = { throw java.io.IOException("offline") })!!
        try {
            Me.name = "Аня"
            setContent { App(library, player, Wave(library)) }
            onNodeWithTag("nav-profile").performClick()
            mainClock.advanceTimeBy(800)
            shot("30-profile-letter")

            val photo = BufferedImage(600, 400, BufferedImage.TYPE_INT_RGB).apply {
                val g = createGraphics()
                g.paint = java.awt.GradientPaint(0f, 0f, Color(250, 200, 120), 600f, 400f, Color(40, 60, 120))
                g.fillRect(0, 0, 600, 400)
                g.color = Color.WHITE
                g.fillOval(220, 110, 160, 160)
                g.dispose()
            }
            ImageIO.write(photo, "png", File(dir, "photo.png"))
            val file = Avatars.import(File(dir, "photo.png"), File(dir, "data"))!!
            runOnIdle { Me.avatar = file.path }
            waitUntil(timeoutMillis = 5_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-picture"), useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
            mainClock.advanceTimeBy(800)
            shot("31-profile-picture")

            runOnIdle { Ink.mode = ThemeMode.Light; Me.avatar = null; Me.name = "" }
            mainClock.advanceTimeBy(800)
            shot("32-profile-light-empty")
        } finally {
            Ink.mode = ThemeMode.Dark
            player.release()
        }
    }
}
