package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.SystemTray
import java.awt.TrayIcon
import javax.swing.SwingUtilities

/**
 * The tray icon lives as long as the app: hiding, minimizing and showing the window, a new
 * tooltip or even a new painter never take it out of the tray and put it back (on Windows that
 * reads as the icon blinking out for a moment).
 */
class TrayPersistsTest {
    @Test
    fun theSameIconStaysThroughHideMinimizeAndShow() {
        assumeTrue(SystemTray.isSupported())
        var visible by mutableStateOf(true)
        var tooltip by mutableStateOf("Echo")
        val window = WindowState(size = DpSize(400.dp, 300.dp))
        val handle = TrayHandle()
        val seen = mutableSetOf<Int>()
        var exit: (() -> Unit)? = null
        Thread {
            application(exitProcessOnExit = false) {
                exit = ::exitApplication
                // A fresh painter on every pass, the worst case: still the same icon.
                EchoTray(EchoMarkPainter(Color.White), tooltip, handle, null, null, {}, {})
                Window(visible = visible, state = window, onCloseRequest = { visible = false }, title = "Echo tray test") {
                    Box(Modifier.fillMaxSize().background(Color.DarkGray))
                }
            }
        }.start()

        fun ours(): List<TrayIcon> = SystemTray.getSystemTray().trayIcons.filter { it === handle.icon }
        fun look() {
            Thread.sleep(300)
            SwingUtilities.invokeAndWait {}
            assertEquals("exactly one Echo icon in the tray", 1, ours().size)
            seen += System.identityHashCode(ours().single())
        }
        val until = System.currentTimeMillis() + 10_000
        while (handle.icon == null && System.currentTimeMillis() < until) Thread.sleep(50)
        look()
        SwingUtilities.invokeAndWait { window.isMinimized = true }; look()
        SwingUtilities.invokeAndWait { window.isMinimized = false }; look()
        SwingUtilities.invokeAndWait { visible = false }; look()
        SwingUtilities.invokeAndWait { tooltip = "Echo · Song" }; look()
        assertEquals("Echo · Song", handle.icon?.toolTip)
        SwingUtilities.invokeAndWait { visible = true }; look()
        assertEquals("never made again", 1, seen.size)

        SwingUtilities.invokeAndWait { exit?.invoke() }
    }
}
