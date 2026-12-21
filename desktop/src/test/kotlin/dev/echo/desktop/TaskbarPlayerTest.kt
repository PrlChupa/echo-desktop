package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import androidx.compose.ui.test.getBoundsInRoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.Rectangle
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class TaskbarPlayerTest {
    // A 1536 × 864 screen (1920 × 1080 at 125 %) with Windows 11's 48-high taskbar at the bottom.
    private val monitor = Rectangle(0, 0, 1536, 864)
    private val taskbar = Rectangle(0, 816, 1536, 48)
    private val tray = Rectangle(1168, 816, 368, 48)
    private val centeredIcons = Rectangle(701, 816, 133, 48)

    private fun geometry(
        icons: Rectangle? = centeredIcons,
        centered: Boolean = true,
        widgets: Boolean = false,
        bar: Rectangle = taskbar,
        trayRect: Rectangle? = tray,
    ) = TaskbarGeometry(monitor, bar, trayRect, icons, centered, widgets)

    @Test
    fun centeredButtonsLeftTakesTheEmptyEdge() {
        assertEquals(Rectangle(12, 816, 300, 48), taskbarPlayerBounds(geometry(), TaskbarSide.Left))
    }

    @Test
    fun widgetsButtonIsLeftClear() {
        assertEquals(Rectangle(12 + TaskbarFit.WIDGETS, 816, 300, 48), taskbarPlayerBounds(geometry(widgets = true), TaskbarSide.Left))
    }

    @Test
    fun rightSitsJustBeforeTheTray() {
        val right = taskbarPlayerBounds(geometry(), TaskbarSide.Right)!!
        assertEquals(Rectangle(1168 - 12 - 300, 816, 300, 48), right)
        assert(right.x >= centeredIcons.x + centeredIcons.width) { "never over the app buttons" }
    }

    @Test
    fun onceMovedOverItComesBackOnlyWithRoomToSpare() {
        // Right by the clock there is just enough room: it goes there.
        val tray = Rectangle(1150, 816, 386, 48)
        val icons = Rectangle(642, 816, 252, 48) // right after them: 1150 - 12 - (894 + 12) = 232
        val g = geometry(icons = icons, trayRect = tray)
        assertEquals(TaskbarSide.Right, sideOf(taskbarPlayerBounds(g, TaskbarSide.Right)!!))
        // Moved to the left earlier (Echo's button took the room): the same 232 isn't enough to come back.
        assertEquals(TaskbarSide.Left, sideOf(taskbarPlayerBounds(g, TaskbarSide.Right, onOtherSide = true)!!))
        // A button's worth more and it does.
        val roomy = geometry(icons = Rectangle(690, 816, 156, 48), trayRect = tray) // 280 by the clock
        assertEquals(TaskbarSide.Right, sideOf(taskbarPlayerBounds(roomy, TaskbarSide.Right, onOtherSide = true)!!))
    }

    private fun sideOf(r: Rectangle) = if (r.x + r.width / 2 < 768) TaskbarSide.Left else TaskbarSide.Right

    @Test
    fun aBusyTaskbarDoesNotMoveThePlayer() {
        val settle = DockSettle(settleMs = 800)
        val here = Rectangle(12, 816, 300, 48)
        val there = Rectangle(900, 816, 210, 48)
        assertEquals(here, settle.offer(here, 0)) // the first place: at once
        // The taskbar redraws for a moment: the player stays put, hidden or moved never.
        assertEquals(here, settle.offer(null, 100))
        assertEquals(here, settle.offer(there, 400))
        assertEquals(here, settle.offer(here, 500))
        assertEquals(false, settle.waiting)
        // A real change waits until it has held still long enough.
        assertEquals(here, settle.offer(there, 1000))
        assertEquals(here, settle.offer(there, 1700))
        assertEquals(there, settle.offer(there, 1800))
        // A fullscreen app or a moved taskbar: at once.
        assertNull(settle.offer(null, 1900, now = true))
        assertEquals(here, settle.offer(here, 2000)) // and back at once too
    }

    @Test
    fun narrowRoomShrinksThenHides() {
        // Lots of open apps: the buttons reach far out on both sides.
        val wide = Rectangle(642, 816, 252, 48) // leaves 250 before the tray
        assertEquals(250, taskbarPlayerBounds(geometry(icons = wide), TaskbarSide.Right)!!.width)
        val wider = Rectangle(400, 816, 736, 48)
        // No room by the clock (the tray is wide), but some on the left: it moves there.
        val crowded = geometry(icons = wider, trayRect = Rectangle(1150, 816, 386, 48))
        assertEquals(Rectangle(12, 816, 300, 48), taskbarPlayerBounds(crowded, TaskbarSide.Right))
        assertEquals(Rectangle(12, 816, 300, 48), taskbarPlayerBounds(geometry(icons = wider), TaskbarSide.Left))
        val widest = Rectangle(150, 816, 1236, 48)
        assertNull(taskbarPlayerBounds(geometry(icons = widest), TaskbarSide.Left))
        assertNull(taskbarPlayerBounds(geometry(icons = widest), TaskbarSide.Right))
    }

    @Test
    fun leftAlignedButtonsPushBothSidesAfterThem() {
        val icons = Rectangle(0, 816, 400, 48)
        val g = geometry(icons = icons, centered = false)
        // One button more than the list says is kept clear.
        assertEquals(Rectangle(412 + TaskbarFit.BUTTON, 816, 300, 48), taskbarPlayerBounds(g, TaskbarSide.Left))
        assertEquals(Rectangle(856, 816, 300, 48), taskbarPlayerBounds(g, TaskbarSide.Right))
        val withWidgets = geometry(icons = icons, centered = false, widgets = true)
        assertEquals(Rectangle(412 + TaskbarFit.BUTTON + TaskbarFit.WIDGETS, 816, 300, 48), taskbarPlayerBounds(withWidgets, TaskbarSide.Left))
        assertEquals(Rectangle(856 - TaskbarFit.WIDGETS, 816, 300, 48), taskbarPlayerBounds(withWidgets, TaskbarSide.Right))
    }

    /** Seen on Windows 11: the old button list ends a button short of the real last one. */
    @Test
    fun centeredButtonsAreMirroredAroundTheMiddle() {
        val lagging = Rectangle(679, 816, 812 - 679, 48) // Start 679..724, list 724..812; really up to 857
        val right = taskbarPlayerBounds(geometry(icons = lagging), TaskbarSide.Right)!!
        assertEquals(Rectangle(857 + 12, 816, 1156 - 869, 48), right)
    }

    @Test
    fun unknownPartsAreGuessedSafely() {
        // No button windows found: the middle half counts as taken.
        assertEquals(Rectangle(12, 816, 300, 48), taskbarPlayerBounds(geometry(icons = null), TaskbarSide.Left))
        assertEquals(Rectangle(1536 - 12 - 300, 816, 300, 48), taskbarPlayerBounds(geometry(icons = null, trayRect = null), TaskbarSide.Right))
        // Left-aligned: the first third.
        assertEquals(Rectangle(512 + 12, 816, 300, 48), taskbarPlayerBounds(geometry(icons = null, centered = false), TaskbarSide.Left))
    }

    @Test
    fun hiddenForSideOrTuckedAwayTaskbars() {
        assertNull(taskbarPlayerBounds(geometry(bar = Rectangle(0, 0, 48, 864)), TaskbarSide.Left))
        assertNull(taskbarPlayerBounds(geometry(bar = Rectangle(1488, 0, 48, 864)), TaskbarSide.Left))
        // Auto-hide: slid down, a couple of pixels left on screen.
        assertNull(taskbarPlayerBounds(geometry(bar = Rectangle(0, 862, 1536, 48)), TaskbarSide.Left))
        // Mid-screen: not where a taskbar rests.
        assertNull(taskbarPlayerBounds(geometry(bar = Rectangle(0, 400, 1536, 48)), TaskbarSide.Left))
    }

    @Test
    fun topTaskbarWorksToo() {
        val top = Rectangle(0, 0, 1536, 48)
        val g = geometry(bar = top, icons = Rectangle(701, 0, 133, 48), trayRect = Rectangle(1168, 0, 368, 48))
        assertEquals(Rectangle(12, 0, 300, 48), taskbarPlayerBounds(g, TaskbarSide.Left))
    }

    private val track = Track("1", "Midnight City", "M83", 243, null)
    private val playing = PlayerState(queue = listOf(track), index = 0, playing = true)

    @Test
    fun showsTheTrackAndButtonsDoTheirJob() = runDesktopComposeUiTest(320, 48) {
        var previous = 0
        var toggle = 0
        var next = 0
        var open = 0
        setContent {
            EchoTheme {
                TaskbarPlayer(playing, light = false, { previous++ }, { toggle++ }, { next++ }, { open++ })
            }
        }
        onNodeWithText("Midnight City").assertExists()
        onNodeWithText("M83").assertExists()
        onNodeWithContentDescription(S.previous).performClick()
        onNodeWithContentDescription(S.pause).performClick()
        onNodeWithContentDescription(S.next).performClick()
        onNodeWithTag("taskbar-open").performClick()
        assertEquals(listOf(1, 1, 1, 1), listOf(previous, toggle, next, open))
    }

    @Test
    fun pausedShowsPlayAndNoTrackShowsNothing() = runDesktopComposeUiTest(320, 48) {
        var state by androidx.compose.runtime.mutableStateOf(playing.copy(playing = false))
        setContent { EchoTheme { TaskbarPlayer(state, light = true, {}, {}, {}, {}) } }
        onNodeWithContentDescription(S.play).assertExists()
        runOnIdle { state = PlayerState() }
        onNodeWithText("Midnight City").assertDoesNotExist()
        onNodeWithContentDescription(S.play).assertDoesNotExist()
    }

    /** Where each button is, for a given track and side. */
    private fun buttonsFor(title: String, artist: String, alignEnd: Boolean, width: Int = 300): List<androidx.compose.ui.unit.DpRect> {
        var bounds = emptyList<androidx.compose.ui.unit.DpRect>()
        runDesktopComposeUiTest(width, 48) {
            val state = PlayerState(queue = listOf(Track("x", title, artist, 200, null)), index = 0, playing = true)
            setContent { EchoTheme { TaskbarPlayer(state, light = false, {}, {}, {}, {}, alignEnd = alignEnd) } }
            bounds = listOf(S.previous, S.pause, S.next).map { onNodeWithContentDescription(it).getBoundsInRoot() } +
                onNodeWithTag("taskbar-open").getBoundsInRoot()
        }
        return bounds
    }

    @Test
    fun buttonsStayPutWhateverTheName() {
        for (alignEnd in listOf(false, true)) {
            for (width in listOf(TaskbarFit.WIDTH, 250, TaskbarFit.MIN_WIDTH)) {
                val short = buttonsFor("Go", "", alignEnd, width)
                val long = buttonsFor("A Very Long Title That Never Seems To End (Extended Club Mix)", "Somebody Featuring Somebody Else", alignEnd, width)
                assertEquals("side end=$alignEnd, width $width", short, long)
                // Everything fits inside the window.
                assert(long.all { it.left >= 0.dp && it.right <= width.dp }) { "out of the window: $long" }
            }
        }
    }

    @Test
    fun nameBlockFillsTheRoomBesideTheButtons() {
        val b = buttonsFor("Go", "", alignEnd = false)
        assertEquals(TaskbarLayout.NAME_BLOCK, b[3].right - b[3].left)
        assertEquals(TaskbarFit.WIDTH.dp - TaskbarLayout.PADDING, b[2].right)
    }

    @Test
    fun theMarkIsThereAndMovesOnlyWhilePlaying() = runDesktopComposeUiTest(320, 48) {
        setContent { EchoTheme { TaskbarPlayer(playing, light = false, {}, {}, {}, {}) } }
        onNodeWithTag("taskbar-mark", useUnmergedTree = true).assertExists()
        assert(taskbarMarkMoves(playing, active = true, lite = false))
        assert(taskbarMarkMoves(playing.copy(playing = false, loading = true), active = true, lite = false)) { "loading glows" }
        assert(!taskbarMarkMoves(playing.copy(playing = false), active = true, lite = false)) { "paused: still" }
        assert(!taskbarMarkMoves(playing, active = false, lite = false)) { "hidden: no frames" }
        assert(!taskbarMarkMoves(playing, active = true, lite = true)) { "light graphics: still" }
        assert(!taskbarMarkMoves(PlayerState(), active = true, lite = false))
    }

    @Test
    fun theWaveFitsItsSlotAndLeavesTheNameReadable() = runDesktopComposeUiTest(300, 48) {
        setContent { EchoTheme { TaskbarPlayer(playing, light = false, {}, {}, {}, {}) } }
        val mark = onNodeWithTag("taskbar-mark", useUnmergedTree = true).getBoundsInRoot()
        assertEquals(TaskbarLayout.MARK, mark.right - mark.left)
        assertEquals(TaskbarLayout.MARK_HEIGHT, mark.bottom - mark.top)
        val name = onNodeWithTag("taskbar-name", useUnmergedTree = true).getBoundsInRoot()
        assert(name.left >= mark.right) { "the wave runs into the name" }
        assert(name.right - name.left >= 130.dp) { "too little room for the name: ${name.right - name.left}" }
    }

    /** Levels where every band is full for the first second and silent after. */
    private fun loudThenQuiet(): Levels {
        val frames = Levels.FPS * 3
        val data = ByteArray(frames * Levels.BANDS) { if (it / Levels.BANDS < Levels.FPS) -1 else 0 }
        return Levels(frames, data)
    }

    @Test
    fun theWaveFollowsTheMusicSmoothly() {
        val wave = LivingWave()
        val mid = LivingWave.STROKES / 2
        val levels = loudThenQuiet()
        val frame = 50_000_000L // 20 a second
        var nanos = 1_000_000_000L
        wave.step(nanos, levels, 0, 1f)
        val first = wave.level[mid]
        // Loud: it rises, but over a few frames, not in one jump.
        nanos += frame
        wave.step(nanos, levels, 300, 1f)
        assert(wave.level[mid] < 0.95f) { "jumped: ${wave.level[mid]}" }
        repeat(8) { nanos += frame; wave.step(nanos, levels, 350L + it * 50, 1f) }
        assert(wave.level[mid] > 0.9f) { "didn't rise: ${wave.level[mid]} (from $first)" }
        // Quiet: it falls back.
        repeat(10) { nanos += frame; wave.step(nanos, levels, 1500L + it * 50, 1f) }
        assert(wave.level[mid] < 0.2f) { "didn't fall: ${wave.level[mid]}" }
    }

    @Test
    fun theWaveMovesOnItsOwnBeforeTheLevelsAreRead() {
        val wave = LivingWave()
        var nanos = 1_000_000_000L
        val seen = mutableSetOf<Int>()
        repeat(40) {
            nanos += 50_000_000L
            wave.step(nanos, null, 0, 0f)
            seen += (wave.level[LivingWave.STROKES / 2] * 20).toInt()
        }
        assert(seen.size >= 4) { "the guess barely moves: $seen" }
    }

    @Test
    fun theWaveIsTallInTheMiddleAndFlatAtTheEnds() {
        val t = LivingWave.taper
        val mid = LivingWave.STROKES / 2
        assertEquals(1f, t[mid], 0.01f)
        assert(t.first() < 0.05f && t.last() < 0.05f) { "ends not flat: ${t.first()}, ${t.last()}" }
        for (i in 0 until mid) assert(t[i] < t[i + 1]) { "not rising towards the middle at $i" }
        assertEquals(t.first(), t.last(), 1e-6f)
    }

    @Test
    fun pausedMarkIsStill() = runDesktopComposeUiTest(320, 48) {
        setContent { EchoTheme { TaskbarPlayer(playing.copy(playing = false), light = false, {}, {}, {}, {}) } }
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(1000)
        val a = onNodeWithTag("taskbar-mark", useUnmergedTree = true).captureToImage().toAwtImage()
        mainClock.advanceTimeBy(1700)
        val b = onNodeWithTag("taskbar-mark", useUnmergedTree = true).captureToImage().toAwtImage()
        val same = (0 until a.width).all { x -> (0 until a.height).all { y -> a.getRGB(x, y) == b.getRGB(x, y) } }
        assert(same) { "the paused mark changed" }
    }

    /** The player on a dark and a light taskbar-like strip, saved next to the other screenshots. */
    @Test
    fun screenshot() {
        val out = File("build/screenshots").apply { mkdirs() }
        for ((light, back) in listOf(false to Color(0xFF202020), true to Color(0xFFEDEDED))) {
            runDesktopComposeUiTest(360, 64) {
                setContent {
                    EchoTheme {
                        Box(Modifier.fillMaxSize().background(back).padding(8.dp), contentAlignment = Alignment.CenterStart) {
                            Box(Modifier.size(300.dp, 48.dp)) {
                                TaskbarPlayer(playing, light, {}, {}, {}, {})
                            }
                        }
                    }
                }
                mainClock.advanceTimeBy(600)
                val image = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
                ImageIO.write(image, "png", File(out, "23-taskbar-${if (light) "light" else "dark"}.png"))
            }
        }
    }
}
