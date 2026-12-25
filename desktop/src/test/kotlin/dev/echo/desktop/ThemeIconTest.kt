package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.sun.jna.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

// Compose draws only with a window (or its test) there.
@OptIn(ExperimentalTestApi::class)
class ThemeIconTest {

    /** The theme's icon until one is picked; "like Windows" is dark or light. */
    @Test
    fun followsTheThemeUntilPicked() {
        assertEquals(ThemeMode.Sakura, ThemeIcon.of(null, ThemeMode.Sakura, systemLight = false))
        assertEquals(ThemeMode.Light, ThemeIcon.of(null, ThemeMode.System, systemLight = true))
        assertEquals(ThemeMode.Dark, ThemeIcon.of(null, ThemeMode.System, systemLight = false))
        assertEquals(ThemeMode.Ocean, ThemeIcon.of(ThemeMode.Ocean, ThemeMode.Sakura, systemLight = false))
    }

    @Test
    fun choiceIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertNull(Settings(file).appIcon)
            Settings(file).appIcon = ThemeMode.Latte
            assertEquals(ThemeMode.Latte, Settings(file).appIcon)
            Settings(file).appIcon = null
            assertNull(Settings(file).appIcon)
        } finally {
            file.delete()
        }
    }

    /** Every icon is drawn at every size, different from the others, and with clear corners. */
    @Test
    fun everyThemeHasItsPicture() = runDesktopComposeUiTest {
        val rows = ThemeIcon.all.map { ThemeIcon.images(it) }
        val sheet = BufferedImage(700, rows.size * 264, BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        g.color = Color(0x808080)
        g.fillRect(0, 0, sheet.width, sheet.height)
        rows.forEachIndexed { row, images ->
            var x = 4
            images.reversed().forEach {
                g.drawImage(it, x, row * 264 + 4, null)
                x += it.width + 6
                assertEquals("${ThemeIcon.all[row]} ${it.width}", 0, it.getRGB(0, 0) ushr 24)
                assertEquals(255, it.getRGB(it.width / 2, it.height / 2) ushr 24)
            }
        }
        ImageIO.write(sheet, "png", File("build/screenshots").apply { mkdirs() }.resolve("theme-icons.png"))
        val pixels = rows.map { it.last().run { getRGB(0, 0, width, height, null, 0, width).toList() } }
        assertEquals(ThemeIcon.all.size, pixels.toSet().size)
    }

    /** The .ico names each picture's place and size truthfully. */
    @Test
    fun icoIsWellFormed() = runDesktopComposeUiTest {
        val bytes = ThemeIcon.ico(ThemeMode.Sakura)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = b.getShort(4).toInt()
        assertEquals(9, count)
        var end = 6 + 16 * count
        for (i in 0 until count) {
            val at = 6 + 16 * i
            val side = (b.get(at).toInt() and 255).let { if (it == 0) 256 else it }
            val length = b.getInt(at + 8)
            assertEquals(end, b.getInt(at + 12))
            assertEquals(side, ImageIO.read(bytes.inputStream(end, length)).width)
            end += length
        }
        assertEquals(bytes.size, end)
    }

    /** A real shortcut gets the icon and keeps the rest; another program's shortcut isn't touched. */
    @Test
    fun shortcutsOfEchoOnlyChangeTheirIcon() = runDesktopComposeUiTest {
        assumeTrue(Platform.isWindows())
        val dir = File("build/test-tmp/ярлыки ${System.nanoTime()}").absoluteFile.apply { mkdirs() }
        try {
            val exe = File(dir, "Echo.exe").apply { writeText("x") }
            val other = File(dir, "Other.exe").apply { writeText("x") }
            val script = File(dir, "links.ps1")
            fun run(text: String): List<String> {
                // A byte order mark, or Windows PowerShell reads the Russian path as ANSI.
                script.writeText("\uFEFF[Console]::OutputEncoding=[Text.Encoding]::UTF8\n\$s=New-Object -ComObject WScript.Shell\n$text")
                val p = ProcessBuilder("powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.path).redirectErrorStream(true).start()
                return p.inputStream.bufferedReader().readLines().also { p.waitFor() }
            }
            fun link(name: String, to: File) =
                "\$l=\$s.CreateShortcut('$dir\\$name.lnk');\$l.TargetPath='$to';\$l.Arguments='--a';\$l.WorkingDirectory='$dir';\$l.Save()\n"
            fun read(name: String) =
                "\$l=\$s.CreateShortcut('$dir\\$name.lnk');\$l.TargetPath+'|'+\$l.Arguments+'|'+\$l.WorkingDirectory+'|'+\$l.IconLocation\n"
            val pins = File(dir, "TaskBar").apply { mkdirs() }
            run(link("Echo", exe) + link("TaskBar\\Echo", exe) + link("Other", other))

            val ico = ThemeIcon.file(ThemeMode.Sakura, File(dir, "icons"))
            assertTrue(ico.length() > 1000)
            assertEquals(2, ShellLinks.setIcon(listOf(dir), pins, exe, ico))
            assertEquals("nothing to do again", 0, ShellLinks.setIcon(listOf(dir), pins, exe, ico))
            assertEquals(listOf("$exe|--a|$dir|$ico,0", "$other|--a|$dir|,0"), run(read("Echo") + read("Other")))
            // The taskbar joins a pin and its window by this name; the others go without.
            fun id(folder: File) =
                "'id '+(New-Object -ComObject Shell.Application).NameSpace('$folder').ParseName('Echo.lnk').ExtendedProperty('System.AppUserModel.ID')\n"
            assertEquals(listOf("id ", "id ${ShellLinks.APP_ID}"), run(id(dir) + id(pins)))

            assertEquals(2, ShellLinks.setIcon(listOf(dir), pins, exe, null))
            assertEquals(listOf("$exe|--a|$dir|,0"), run(read("Echo")))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun ByteArray.inputStream(from: Int, length: Int) = java.io.ByteArrayInputStream(this, from, length)
}
