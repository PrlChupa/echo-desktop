package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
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
        Me.avatarId = null
        Me.changedAt = 0L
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
    fun squareTakesTheMiddleAndScalesTo512() {
        val out = Avatars.square(stripes(3000, 1000))
        assertEquals(512, out.width)
        assertEquals(512, out.height)
        for ((x, y) in listOf(0 to 0, 511 to 511, 0 to 511, 256 to 256, 511 to 0)) {
            val c = Color(out.getRGB(x, y))
            assertTrue("($x,$y) = $c", c.green > 200 && c.red < 40 && c.blue < 40)
        }
        // Small pictures come out the same size too.
        val small = Avatars.square(stripes(90, 60))
        assertEquals(512, small.width)
        assertEquals(512, small.height)
        // Tall works like wide.
        assertEquals(512, Avatars.square(BufferedImage(400, 1200, BufferedImage.TYPE_INT_ARGB)).height)
    }

    /** Fine detail everywhere: concentric rings that get ever finer, over a diagonal gradient. */
    private fun detailed(width: Int, height: Int): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val cx = width / 2.0
        val cy = height / 2.0
        val row = IntArray(width)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val d2 = (x - cx) * (x - cx) + (y - cy) * (y - cy)
                val ring = 0.5 + 0.5 * Math.cos(d2 / (width * 0.9))
                val v = (ring * 200 + 55.0 * (x + y) / (width + height)).toInt().coerceIn(0, 255)
                row[x] = Color(v, (v * 0.8).toInt(), 255 - v).rgb
            }
            image.setRGB(0, y, width, 1, row, 0, width)
        }
        return image
    }

    private fun rms(a: BufferedImage, b: BufferedImage): Double {
        var sum = 0.0
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getRGB(x, y)
            val q = b.getRGB(x, y)
            for (shift in listOf(16, 8, 0)) {
                val d = (p shr shift and 0xff) - (q shr shift and 0xff)
                sum += d * d
            }
        }
        return Math.sqrt(sum / (a.width * a.height * 3))
    }

    @Test
    fun aBigDetailedPhotoIsStoredSharpAt512() {
        // 3072×2048: the middle square is 2048 = 4 × 512, so the ideal result is the plain 4×4 mean.
        val photo = detailed(3072, 2048)
        val png = File(dir, "big.png")
        ImageIO.write(photo, "png", png)
        val saved = ImageIO.read(Avatars.import(png, File(dir, "data"))!!)
        assertEquals(512, saved.width)
        assertEquals(512, saved.height)
        val ideal = BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB)
        val nearest = BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 512) for (x in 0 until 512) {
            var r = 0; var g = 0; var b = 0
            for (dy in 0 until 4) for (dx in 0 until 4) {
                val p = photo.getRGB(512 + x * 4 + dx, y * 4 + dy)
                r += p shr 16 and 0xff; g += p shr 8 and 0xff; b += p and 0xff
            }
            ideal.setRGB(x, y, Color((r + 8) / 16, (g + 8) / 16, (b + 8) / 16).rgb)
            nearest.setRGB(x, y, photo.getRGB(512 + x * 4 + 1, y * 4 + 1))
        }
        val error = rms(saved, ideal)
        // Point sampling, the blocky, aliased way, is far off; ours is the mean to rounding.
        val blocky = rms(nearest, ideal)
        assertTrue("error $error vs blocky $blocky", error < 1.0 && blocky > 20 * error)
    }

    @Test
    fun anUnevenRatioIsAveragedToo() {
        // 1500 → 512 is no whole step; the reference is Java's own area averaging.
        val photo = detailed(1500, 1000)
        val out = Avatars.square(photo)
        val side = 1000
        val ref = BufferedImage(512, 512, BufferedImage.TYPE_INT_RGB).apply {
            val scaled = photo.getSubimage(250, 0, side, side).getScaledInstance(512, 512, java.awt.Image.SCALE_AREA_AVERAGING)
            createGraphics().apply { drawImage(scaled, 0, 0, null); dispose() }
        }
        val error = rms(out, ref)
        assertTrue("error $error", error < 6.0)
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
        assertEquals(512, first.width)
        assertEquals(512, first.height)
        assertTrue(Color(first.getRGB(256, 256)).green > 200)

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
        val one = Avatars.load(file.path, 1, 180)
        assertNotNull(one)
        assertTrue(Avatars.load(file.path, 1, 180) === one)
        assertTrue(Avatars.cached(file.path, 1, 180) === one)
        // Another size of the same picture sits beside it.
        val rail = Avatars.load(file.path, 1, 66)!!
        assertTrue(Avatars.cached(file.path, 1, 180) === one)
        assertEquals(66, rail.width)
        assertTrue(Avatars.load(file.path, 2, 180) !== one)
        assertNull(Avatars.cached(file.path, 1, 180))
        assertNull(Avatars.cached(file.path, 1, 66))
        assertNull(Avatars.load(File(dir, "missing.png").path, 3, 180))
    }

    @Test
    fun loadFitsThePictureToTheScreenPixels() {
        val data = File(dir, "data")
        ImageIO.write(detailed(1200, 1200), "png", File(dir, "a.png"))
        val file = Avatars.import(File(dir, "a.png"), data)!!
        // Shrunk to exactly what is covered (120 dp at 150%), so it is drawn 1:1.
        assertEquals(180, Avatars.load(file.path, 1, 180)!!.width)
        // Never blown up beyond the file: a 300% screen enlarges it while drawing.
        assertEquals(512, Avatars.load(file.path, 1, 1080)!!.width)

        // A 256 px avatar from an earlier version still loads, at either kind of screen.
        val old = File(dir, "old/avatar.png").apply { parentFile.mkdirs() }
        ImageIO.write(Avatars.square(detailed(800, 800), 256), "png", old)
        assertEquals(150, Avatars.load(old.path, 2, 150)!!.width)
        assertEquals(256, Avatars.load(old.path, 2, 300)!!.width)
    }

    @Test
    fun avatarIsARoundedSquare() = runDesktopComposeUiTest(200, 200) {
        val white = BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { color = Color.WHITE; fillRect(0, 0, 400, 400); dispose() }
        }
        ImageIO.write(white, "png", File(dir, "white.png"))
        val file = Avatars.import(File(dir, "white.png"), File(dir, "data"))!!
        Me.avatar = file.path
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1f)) {
                EchoTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.size(androidx.compose.ui.unit.Dp(200f)).background(androidx.compose.ui.graphics.Color.Black),
                    ) { ProfileAvatar(size = androidx.compose.ui.unit.Dp(120f)) }
                }
            }
        }
        waitUntil(timeoutMillis = 20_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-picture")).fetchSemanticsNodes().isNotEmpty() }
        val image = onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage().toAwtImage()
        fun bright(x: Int, y: Int) = Color(image.getRGB(x, y)).red > 200
        // Corners are cut (20 dp), but far less than a circle would cut them.
        assertFalse(bright(1, 1))
        assertTrue(bright(10, 10))
        assertTrue(bright(60, 2))
        assertTrue(bright(118, 60))
        assertFalse(bright(130, 60))
        assertEquals(20f, avatarCorner(androidx.compose.ui.unit.Dp(120f)).value)
        assertEquals(12f, avatarCorner(androidx.compose.ui.unit.Dp(44f)).value)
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
        waitUntil(timeoutMillis = 20_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-picture")).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("avatar-person").assertDoesNotExist()

        // A path that no longer points at a picture falls back to the letter.
        runOnIdle { Me.name = "max"; Me.avatar = File(dir, "gone.png").path }
        waitUntil(timeoutMillis = 20_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-letter")).fetchSemanticsNodes().isNotEmpty() }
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
        // Three listens, one big figure; favorites and playlists aren't counted here.
        onNodeWithTag("profile-listens").assertTextEquals("3")
        assertEquals(1, onAllNodes(androidx.compose.ui.test.hasText("3")).fetchSemanticsNodes().size)
        onNodeWithText("прослушивания").assertExists()
        onNodeWithText("в избранном").assertDoesNotExist()
        onNodeWithText("Кино").assertExists()
        onNodeWithText("2 прослушивания").assertExists()
        onNodeWithText("Выбрать фото").assertExists()
        onNodeWithTag("profile-photo-remove").assertDoesNotExist()
        } finally {
            player.release()
        }
    }

    /**
     * A detailed picture (fine checker, rings, thin lines, a gradient) at 120 dp on a 150% screen,
     * into build/screenshots, plus the same 4× enlarged pixel by pixel to look at closely.
     */
    @Test
    fun avatarDetailScreenshot() = runDesktopComposeUiTest(240, 240) {
        val out = File("build/screenshots").apply { mkdirs() }
        val photo = detailed(2400, 1800).apply {
            val g = createGraphics()
            // A 1 px checker in one corner, 8 px in another, and thin diagonal lines across.
            for (y in 0 until 600) for (x in 0 until 600) {
                if ((x + y) % 2 == 0) setRGB(300 + x, y, Color.WHITE.rgb) else setRGB(300 + x, y, Color.BLACK.rgb)
                if ((x / 48 + y / 48) % 2 == 0) setRGB(1500 + x, 1200 + y, Color.WHITE.rgb) else setRGB(1500 + x, 1200 + y, Color.BLACK.rgb)
            }
            g.color = Color.BLACK
            g.stroke = java.awt.BasicStroke(6f)
            for (i in 0 until 12) g.drawLine(300, 700 + i * 40, 2100, 300 + i * 40)
            g.dispose()
        }
        ImageIO.write(photo, "png", File(dir, "detail.png"))
        Me.avatar = Avatars.import(File(dir, "detail.png"), File(dir, "data"))!!.path
        setContent {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(1.5f)) {
                EchoTheme {
                    androidx.compose.foundation.layout.Box(
                        androidx.compose.ui.Modifier.size(androidx.compose.ui.unit.Dp(160f)).background(Ink.Background),
                        contentAlignment = androidx.compose.ui.Alignment.Center,
                    ) { ProfileAvatar(size = androidx.compose.ui.unit.Dp(120f)) }
                }
            }
        }
        waitUntil(timeoutMillis = 20_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-picture")).fetchSemanticsNodes().isNotEmpty() }
        val image = onAllNodes(androidx.compose.ui.test.isRoot())[0].captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(out, "33-avatar-detail-150.png"))
        val zoom = BufferedImage(image.width * 4, image.height * 4, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until zoom.height) for (x in 0 until zoom.width) zoom.setRGB(x, y, image.getRGB(x / 4, y / 4))
        ImageIO.write(zoom, "png", File(out, "33-avatar-detail-150-zoom.png"))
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
            waitUntil(timeoutMillis = 20_000) { onAllNodes(androidx.compose.ui.test.hasTestTag("avatar-picture"), useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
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

    @Test
    fun theAccountGetsASmallJpegAndAPictureFromItBecomesTheAvatar() {
        // Sent: a detailed 512 px picture as a JPEG of tens of KB, not the PNG's hundreds.
        val jpeg = Avatars.jpeg(Avatars.square(detailed(1600, 1200)))
        assertTrue("${jpeg.size} bytes", jpeg.size < 200_000)

        // Taken from the account on another computer: saved as this one's avatar.
        val profile = DeviceProfile(File(dir, "other"))
        profile.adopt("Аня", "p1", jpeg, changedAt = 5_000)
        assertEquals("Аня", Me.name)
        assertEquals("p1", Me.avatarId)
        assertEquals(5_000L, Me.changedAt)
        val saved = Avatars.decode(File(Me.avatar!!))!!
        assertEquals(Avatars.SIZE, saved.width)
        assertTrue(profile.avatarForUpload()!!.isNotEmpty())

        // Removed there: removed here, file and all.
        val file = File(Me.avatar!!)
        profile.adopt("Аня", null, null, changedAt = 6_000)
        assertEquals(null, Me.avatar)
        assertEquals(null, Me.avatarId)
        assertTrue(!file.exists())

        // GitHub's picture for an empty profile is an edit like any other: it gets its own id and time.
        profile.startFrom("Octo Cat", jpeg)
        assertEquals("Аня", Me.name) // a name already given stays
        assertTrue(Me.avatar != null && Me.avatarId != null && Me.changedAt > 6_000)
    }
}
