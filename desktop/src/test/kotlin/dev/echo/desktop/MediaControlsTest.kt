package dev.echo.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JFrame
import javax.swing.SwingUtilities

/**
 * Registers a real window with Windows' media controls, then reads and presses them from PowerShell,
 * the way the volume flyout and media keys do. Windows only.
 */
class MediaControlsTest {

    @Test
    fun windowsSeesTheTrackAndButtonsReachTheApp() {
        assumeTrue(Platform.isWindows())
        lateinit var frame: JFrame
        SwingUtilities.invokeAndWait {
            frame = JFrame("Echo test").apply { setSize(200, 100); isVisible = true }
        }
        try {
            val pressed = CopyOnWriteArrayList<MediaButton>()
            val controls = MediaControls.attach(Native.getComponentID(frame)) { pressed += it }
            assertNotNull("Windows отказал в медиаконтролах", controls)

            val title = "Echo test ${System.nanoTime()}"
            val track = Track("5NV6Rdv1a3I", title, "Daft Punk", 248, "https://i.ytimg.com/vi/5NV6Rdv1a3I/hqdefault.jpg")
            controls!!.update(PlayerState(queue = listOf(track), index = 0, playing = true))

            assertEquals("$title|Daft Punk|Playing|True", probe(title, press = "next"))
            waitFor { MediaButton.Next in pressed }

            probe(title, press = "toggle") // playing, so the toggle means pause
            waitFor { MediaButton.Pause in pressed }

            controls.update(PlayerState(queue = listOf(track), index = 0, playing = false))
            assertEquals("$title|Daft Punk|Paused|True", probe(title, press = ""))
        } finally {
            SwingUtilities.invokeAndWait { frame.dispose() }
        }
    }

    /** Runs smtc-probe.ps1 and returns its "title|artist|status|thumbnail" line. */
    private fun probe(title: String, press: String): String {
        val script = javaClass.getResource("/smtc-probe.ps1")!!.readText()
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val process = ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
            .apply { environment()["ECHO_TITLE"] = title; environment()["ECHO_PRESS"] = press }
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val out = process.inputStream.bufferedReader(Charsets.UTF_8).readLines()
        process.waitFor()
        return out.lastOrNull { it.startsWith(title) || it == "not found" } ?: out.joinToString("\n")
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 20_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "кнопка не дошла" }
            Thread.sleep(50)
        }
    }
}
