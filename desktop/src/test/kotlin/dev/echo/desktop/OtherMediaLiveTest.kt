package dev.echo.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.swing.JFrame
import javax.swing.SwingUtilities

/**
 * Reads and presses a real media session of another process (a muted PowerShell MediaPlayer,
 * see media-session.ps1) through Windows' media controls, as the taskbar player does. Windows only.
 */
class OtherMediaLiveTest {
    // WinRT wants one thread for the whole conversation, like the watch has.
    private val thread = Executors.newSingleThreadExecutor()

    private fun <T> onThread(block: () -> T): T = thread.submit<T> { WinRt.initThread(); block() }.get(30, TimeUnit.SECONDS)

    @Test
    fun readsAndControlsAnotherAppsMedia() {
        assumeTrue(Platform.isWindows())
        val title = "Echo other-media ${System.nanoTime()}"
        val process = startSession(title)
        try {
            val sessions = onThread { openSoon() }
            assertNotNull("Windows не дал менеджер медиасессий", sessions)
            fun ours() = onThread { sessions!!.read() }.sessions.find { it.title == title }
            val found = waitFor { ours()?.takeIf { it.playing } }
            assertEquals("powershell.exe", found.app.lowercase())
            assertEquals("Powershell", found.appName)

            onThread { sessions!!.control(found.key, MediaAction.Toggle) }
            waitFor { ours()?.takeIf { !it.playing } }
            onThread { sessions!!.control(found.key, MediaAction.Toggle) }
            waitFor { ours()?.takeIf { it.playing } }
            onThread { sessions!!.close() }
        } finally {
            stop(process)
            thread.shutdownNow()
        }
    }

    @Test
    fun echosOwnEntryIsRecognised() {
        assumeTrue(Platform.isWindows())
        lateinit var frame: JFrame
        SwingUtilities.invokeAndWait { frame = JFrame("Echo test").apply { setSize(200, 100); isVisible = true } }
        try {
            val controls = MediaControls.attach(Native.getComponentID(frame)) {}
            assertNotNull(controls)
            val title = "Echo own ${System.nanoTime()}"
            val track = Track("x", title, "Echo", 100, null)
            controls!!.update(PlayerState(queue = listOf(track), index = 0, playing = true))
            val sessions = onThread { openSoon() }!!
            val own = waitFor { onThread { sessions.read() }.sessions.find { it.title == title } }
            println("Echo's own entry: ${own.app}")
            assertTrue("${own.app} не узнан как свой", OtherMediaRule.isOwn(own, ownMediaApps(), EchoNow(false)))
            onThread { sessions.close() }
        } finally {
            SwingUtilities.invokeAndWait { frame.dispose() }
            thread.shutdownNow()
        }
    }

    @Test
    fun theWatchShowsItWhileEchoIsQuiet() {
        assumeTrue(Platform.isWindows())
        val title = "Echo watch ${System.nanoTime()}"
        val process = startSession(title)
        val watch = OtherMediaWatch(open = WindowsMediaSessions::open)
        try {
            watch.start()
            // Whatever plays: ours, or something the person is listening to right now.
            val shown = waitFor { watch.media.value?.takeIf { it.playing } }
            println("Shown: ${shown.title} · ${shown.appName}")
            watch.echo = EchoNow(playing = true)
            waitFor { if (watch.media.value == null) true else null }
        } finally {
            watch.stop()
            stop(process)
            thread.shutdownNow()
        }
    }

    /** Windows sometimes refuses the first ask (RPC_S_SERVER_UNAVAILABLE); the watch asks again too. */
    private fun openSoon(): WindowsMediaSessions? {
        repeat(5) { attempt ->
            WindowsMediaSessions.open()?.let {
                if (attempt > 0) println("Manager on try ${attempt + 1}")
                return it
            }
            Thread.sleep(1000)
        }
        return null
    }

    private fun startSession(title: String): Process {
        val script = javaClass.getResource("/media-session.ps1")!!.readText()
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        return ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded)
            .apply { environment()["ECHO_TITLE"] = title; environment()["ECHO_SECONDS"] = "90" }
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
    }

    private fun stop(process: Process) {
        process.destroy()
        process.waitFor(5, TimeUnit.SECONDS)
        File(System.getenv("TEMP") ?: return, "echo-other-media-${process.pid()}.wav").delete()
    }

    private fun <T : Any> waitFor(timeoutMs: Long = 15_000, check: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            check()?.let { return it }
            Thread.sleep(200)
        }
        error("не дождались")
    }
}
