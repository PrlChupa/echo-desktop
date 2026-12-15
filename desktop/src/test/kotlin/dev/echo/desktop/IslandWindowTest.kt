package dev.echo.desktop

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Point
import java.awt.Rectangle

class IslandWindowTest {

    private val monitor = Rectangle(0, 0, 1920, 1080)

    /** A game or a film covering the whole monitor is fullscreen; a window, even maximized, is not. */
    @Test
    fun fullscreenIsAWindowWithoutTitleBarCoveringTheMonitor() {
        assertTrue(coversMonitor(Rectangle(0, 0, 1920, 1080), monitor, hasCaption = false))
        // Bigger than the monitor (a game's window often is) still counts.
        assertTrue(coversMonitor(Rectangle(-8, -8, 1936, 1096), monitor, hasCaption = false))
        // Maximized: stops at the taskbar.
        assertFalse(coversMonitor(Rectangle(-8, -8, 1936, 1048), monitor, hasCaption = true))
        // Maximized with the taskbar hidden covers it all, but has a title bar.
        assertFalse(coversMonitor(Rectangle(-8, -8, 1936, 1096), monitor, hasCaption = true))
        // A borderless window that's merely big.
        assertFalse(coversMonitor(Rectangle(100, 0, 1820, 1080), monitor, hasCaption = false))
        // Fullscreen on the second monitor, seen against it.
        val second = Rectangle(1920, 0, 2560, 1440)
        assertTrue(coversMonitor(Rectangle(1920, 0, 2560, 1440), second, hasCaption = false))
        assertFalse(coversMonitor(Rectangle(1920, 0, 2560, 1440), monitor, hasCaption = false))
        assertFalse(coversMonitor(Rectangle(0, 0, 10, 10), Rectangle(), hasCaption = false))
        // A borderless window over the whole screen with the taskbar still on top is no fullscreen app.
        assertFalse(coversMonitor(Rectangle(0, 0, 1920, 1080), monitor, hasCaption = false, taskbarShows = true))
    }

    /** The middle of the window's top edge stays on the anchor whatever its width. */
    @Test
    fun windowIsCentredOnTheAnchor() {
        assertEquals(860, islandWindowX(960, 200))
        assertEquals(750, islandWindowX(960, 420))
        assertEquals(-100, islandWindowX(0, 200))
    }

    /** The window takes the shape plus room for the shadow at the sides and below only. */
    @Test
    fun windowHasRoomForTheShadow() {
        val rest = islandWindowSize(IslandShape.Rest.width, IslandShape.Rest.height)
        val open = islandWindowSize(IslandShape.Open.width, IslandShape.Open.height)
        assertEquals(open.width - rest.width, IslandShape.Open.width - IslandShape.Rest.width)
        assertEquals(open.height - rest.height, IslandShape.Open.height - IslandShape.Rest.height)
        assertEquals((rest.width - IslandShape.Rest.width) / 2, rest.height - IslandShape.Rest.height)
    }

    /** Growing happens at once; shrinking waits for the pill, so the window never cuts it off. */
    @Test
    fun windowGrowsNowAndShrinksLater() {
        val rest = DpSize(224.dp, 50.dp)
        val peek = DpSize(348.dp, 58.dp)
        val open = DpSize(408.dp, 162.dp)
        assertEquals(open, islandWindowNow(rest, open))
        assertEquals(open, islandWindowNow(open, rest))
        assertEquals(peek, islandWindowNow(peek, rest))
        assertEquals(rest, islandWindowNow(rest, rest))
        // Wider but lower: each side on its own.
        assertEquals(DpSize(408.dp, 80.dp), islandWindowNow(DpSize(300.dp, 80.dp), DpSize(408.dp, 40.dp)))
    }

    /** Dragged anywhere, the island stays whole on the screen, even when it opens. */
    @Test
    fun anchorIsKeptOnScreen() {
        val screen = Rectangle(0, 0, 1920, 1040)
        assertEquals(Point(960, 10), clampIslandAnchor(960, 10, screen, 380, 148))
        assertEquals(Point(190, 0), clampIslandAnchor(-50, -30, screen, 380, 148))
        assertEquals(Point(1730, 892), clampIslandAnchor(5000, 5000, screen, 380, 148))
        // A screen to the left of the primary one, with negative coordinates.
        val left = Rectangle(-1280, 0, 1280, 1024)
        assertEquals(Point(-1090, 500), clampIslandAnchor(-1200, 500, left, 380, 148))
        // A screen narrower than the island: pinned to its left side rather than thrown off.
        assertEquals(Point(190, 0), clampIslandAnchor(100, 0, Rectangle(0, 0, 300, 100), 380, 148))
    }

    /** Until dragged, the island hangs a little below the top of the work area, in the middle. */
    @Test
    fun startsAtTheTopCentre() {
        assertEquals(Point(960, 10), defaultIslandAnchor(Rectangle(0, 0, 1920, 1040)))
        assertEquals(Point(1280, 58), defaultIslandAnchor(Rectangle(0, 48, 2560, 1392)))
    }
}
