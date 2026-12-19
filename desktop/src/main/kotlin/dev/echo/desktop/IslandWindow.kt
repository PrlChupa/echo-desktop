package dev.echo.desktop

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Rectangle
import kotlin.math.roundToInt

/**
 * Room around the pill. None: like the island on a phone it has no shadow, and a see-through
 * margin showed on Windows as a pale box around it.
 */
private val IslandMargin = 0.dp

/** How far below the top of the work area the island rests until it's dragged elsewhere. */
private const val ISLAND_TOP = 10

/** How long a new track's name stays before the island goes back to rest. */
private const val PEEK_MS = 3000L

/** How long the island stays open after the mouse leaves, so a slip off its edge doesn't close it. */
private const val HOVER_LINGER_MS = 400L

/** How often to look for a fullscreen app (a game, a film) in front. */
private const val FULLSCREEN_POLL_MS = 1500L

/**
 * The window that hosts the island (see Island.kt): borderless, transparent, above everything,
 * never taking focus from the app the listener is in, and without a taskbar button. It is hidden
 * unless [show], something is playing and no other app is fullscreen.
 *
 * [anchor] is where the middle of the island's top edge sits on screen (null: the top centre of
 * the primary screen). Dragging the island moves it; [onAnchor] gets the new place when let go.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun IslandWindow(
    player: Player,
    state: PlayerState,
    show: Boolean,
    anchor: Pair<Int, Int>?,
    onAnchor: (x: Int, y: Int) -> Unit,
    onOpen: () -> Unit,
) {
    val track = state.current
    val playing = show && track != null
    var fullscreen by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        fullscreen = false
        if (!playing || !com.sun.jna.Platform.isWindows()) return@LaunchedEffect
        while (true) {
            fullscreen = withContext(Dispatchers.IO) { ForegroundWindow.otherAppIsFullscreen() }
            delay(FULLSCREEN_POLL_MS)
        }
    }
    val shown = playing && !fullscreen

    var hovered by remember { mutableStateOf(false) }
    var peeking by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (!shown) hovered = false }
    // A new track (or the island just appearing): its name for a few seconds.
    LaunchedEffect(track?.id, shown) {
        if (track == null || !shown) {
            peeking = false
            return@LaunchedEffect
        }
        peeking = true
        delay(PEEK_MS)
        peeking = false
    }

    val target = islandShape(hovered, peeking)
    val spec: FiniteAnimationSpec<Dp> = if (Graphics.lite) snap() else Motion.smooth() // no overshoot: the window is only as big as the open island
    val width by animateDpAsState(target.width, spec, label = "islandWidth")
    val height by animateDpAsState(target.height, spec, label = "islandHeight")
    val corner by animateDpAsState(target.corner, spec, label = "islandCorner")

    // The window never changes size: it is as big as the open island, and the pill animates
    // inside it. Resizing a see-through window on Windows showed the old frame, shifted, for a
    // moment on every change. Around the pill the window lets the mouse through (see below).
    val windowSize = islandWindowSize(IslandShape.Open.width, IslandShape.Open.height)

    var at by remember { mutableStateOf(resolveIslandAnchor(anchor)) }
    LaunchedEffect(anchor) { if (!dragging) at = resolveIslandAnchor(anchor) }

    val initial = remember {
        windowSize to WindowPosition(islandWindowX(at.x, windowSize.width.px).dp, at.y.dp)
    }
    val open by rememberUpdatedState(onOpen)
    val save by rememberUpdatedState(onAnchor)
    val pillWidth by rememberUpdatedState(width)
    val pillHeight by rememberUpdatedState(height)

    DialogWindow(
        onCloseRequest = {},
        state = rememberDialogState(position = initial.second, size = initial.first),
        visible = shown,
        title = "Echo",
        undecorated = true,
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        LaunchedEffect(at) {
            if (!dragging) window.setLocation(islandWindowX(at.x, windowSize.width.px), at.y)
        }
        // Hover from where the pointer is on screen, not from enter and exit events: the pill
        // changes size under the pointer, and the window around it lets the mouse through.
        LaunchedEffect(shown) {
            if (!shown) return@LaunchedEffect
            var lastInside = 0L
            var passing: Boolean? = null
            while (true) {
                val pointer = MouseInfo.getPointerInfo()?.location
                val bounds = window.bounds
                val pill = pillRect(bounds.x, bounds.y, bounds.width, pillWidth.px, pillHeight.px)
                val inside = dragging || (pointer != null && pill.contains(pointer))
                val now = System.currentTimeMillis()
                if (inside) {
                    lastInside = now
                    hovered = true
                } else if (hovered && now - lastInside >= HOVER_LINGER_MS) {
                    hovered = false
                }
                // Clicks outside the pill go to whatever is under the window.
                if (passing != !inside) {
                    passing = !inside
                    passMouseThrough(window, !inside)
                }
                delay(HOVER_POLL_MS)
            }
        }

        val pill = Modifier
            .pointerInput(Unit) {
                // The window moves under the pointer while dragging, so positions inside it mean
                // nothing: the island follows the pointer on screen, from where the drag began.
                var from = Point()
                var start = Point()
                detectDragGestures(
                    onDragStart = {
                        dragging = true
                        from = MouseInfo.getPointerInfo()?.location ?: Point()
                        start = at
                    },
                    onDragEnd = {
                        dragging = false
                        save(at.x, at.y)
                    },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    change.consume()
                    val now = MouseInfo.getPointerInfo()?.location ?: return@detectDragGestures
                    val wanted = Point(start.x + now.x - from.x, start.y + now.y - from.y)
                    val screen = screenAt(now) ?: primaryWorkArea()
                    at = clampIslandAnchor(wanted.x, wanted.y, screen, IslandShape.Open.width.px, IslandShape.Open.height.px)
                    window.setLocation(islandWindowX(at.x, window.width), at.y)
                }
            }

        EchoTheme {
            Box(
                Modifier.fillMaxSize().padding(start = IslandMargin, end = IslandMargin, bottom = IslandMargin),
                contentAlignment = Alignment.TopCenter,
            ) {
                IslandPill(state, player, target, width, height, corner, onOpen = { open() }, modifier = pill)
            }
        }
    }
}

/** How often the pointer is checked against the pill while the island shows. */
private const val HOVER_POLL_MS = 40L

/** Where the pill is on screen: [width] × [height] hanging from the middle of the window's top edge. */
internal fun pillRect(windowX: Int, windowY: Int, windowWidth: Int, width: Int, height: Int): Rectangle =
    Rectangle(windowX + (windowWidth - width) / 2, windowY, width, height)

/**
 * Lets clicks through the whole window ([through]) or not. The window is layered (see-through),
 * so adding WS_EX_TRANSPARENT makes Windows hand the mouse to whatever lies under it.
 */
private fun passMouseThrough(window: java.awt.Window, through: Boolean) {
    if (!com.sun.jna.Platform.isWindows()) return
    runCatching {
        val hwnd = WinDef.HWND(com.sun.jna.Native.getWindowPointer(window) ?: return)
        val user32 = User32.INSTANCE
        val style = user32.GetWindowLong(hwnd, WinUser.GWL_EXSTYLE)
        if (style and WS_EX_LAYERED == 0) return // never make a plain window invisible to the mouse by accident
        val next = if (through) style or WS_EX_TRANSPARENT else style and WS_EX_TRANSPARENT.inv()
        if (next != style) user32.SetWindowLong(hwnd, WinUser.GWL_EXSTYLE, next)
    }
}

private const val WS_EX_LAYERED = 0x00080000
private const val WS_EX_TRANSPARENT = 0x00000020

/** 1 dp is 1 AWT unit for these windows (as in TrayMenu.kt). */
private val Dp.px: Int get() = value.roundToInt()

/** The window around a pill of [width] × [height]: room for the shadow at the sides and below. */
internal fun islandWindowSize(width: Dp, height: Dp): DpSize =
    DpSize(width + IslandMargin * 2, height + IslandMargin)

/** The window's left edge that keeps the middle of its top edge at [anchorX]. */
internal fun islandWindowX(anchorX: Int, windowWidth: Int): Int = anchorX - windowWidth / 2

/**
 * Keeps the island on [screen] even at its largest ([width] × [height]): the anchor is the
 * middle of its top edge.
 */
internal fun clampIslandAnchor(x: Int, y: Int, screen: Rectangle, width: Int, height: Int): Point {
    val half = width / 2
    val minX = screen.x + half
    val maxX = (screen.x + screen.width - (width - half)).coerceAtLeast(minX)
    val maxY = (screen.y + screen.height - height).coerceAtLeast(screen.y)
    return Point(x.coerceIn(minX, maxX), y.coerceIn(screen.y, maxY))
}

/** Top centre of [workArea], a little below its top edge: where the island starts. */
internal fun defaultIslandAnchor(workArea: Rectangle): Point =
    Point(workArea.x + workArea.width / 2, workArea.y + ISLAND_TOP)

/**
 * A fullscreen app: a window with no title bar covering its whole monitor, the taskbar out of
 * sight. A maximized window with an auto-hidden taskbar covers it too, but keeps its title bar;
 * a borderless app window laid over the whole screen (some chat apps) leaves the taskbar showing.
 */
internal fun coversMonitor(window: Rectangle, monitor: Rectangle, hasCaption: Boolean, taskbarShows: Boolean = false): Boolean =
    !hasCaption && !taskbarShows && !monitor.isEmpty && window.contains(monitor)

private fun primaryWorkArea(): Rectangle = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds

/** The bounds of the screen [point] is on, if any. */
private fun screenAt(point: Point): Rectangle? =
    GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
        .map { it.defaultConfiguration.bounds }
        .firstOrNull { it.contains(point) }

/** The saved place if it's still on a screen (one may have been unplugged), else the default. */
private fun resolveIslandAnchor(saved: Pair<Int, Int>?): Point {
    val open = IslandShape.Open
    if (saved != null) {
        val point = Point(saved.first, saved.second)
        screenAt(point)?.let { return clampIslandAnchor(point.x, point.y, it, open.width.px, open.height.px) }
    }
    return defaultIslandAnchor(primaryWorkArea())
}

/** What window is in front, on Windows: enough to tell whether a game or a film is fullscreen. */
internal object ForegroundWindow {
    private const val WS_CAPTION = 0x00C00000

    /** The desktop and the taskbar: in front, but not an app. */
    private val shell = setOf("Progman", "WorkerW", "Shell_TrayWnd")
    private val taskbars = setOf("Shell_TrayWnd", "Shell_SecondaryTrayWnd")
    private const val GA_ROOT = 2

    /** The two calls the bundled jna-platform lacks. */
    @Suppress("FunctionName")
    private interface PointingApi : com.sun.jna.Library {
        fun WindowFromPoint(point: WinDef.POINT.ByValue): WinDef.HWND?
        fun GetAncestor(hwnd: WinDef.HWND, flags: Int): WinDef.HWND?
    }

    private object Pointing {
        val lib: PointingApi by lazy { com.sun.jna.Native.load("user32", PointingApi::class.java) }
    }

    private fun className(user32: User32, hwnd: WinDef.HWND): String {
        val name = CharArray(256)
        val length = user32.GetClassName(hwnd, name, name.size)
        return String(name, 0, length.coerceAtLeast(0))
    }

    /** Whether a taskbar is what shows at the middle of one of the [monitor]'s edges. */
    private fun taskbarShows(user32: User32, monitor: Rectangle): Boolean {
        val midX = monitor.x + monitor.width / 2
        val midY = monitor.y + monitor.height / 2
        val edges = listOf(
            midX to monitor.y + monitor.height - 1, midX to monitor.y,
            monitor.x to midY, monitor.x + monitor.width - 1 to midY,
        )
        return edges.any { (x, y) ->
            val hit = Pointing.lib.WindowFromPoint(WinDef.POINT.ByValue(x, y)) ?: return@any false
            val root = Pointing.lib.GetAncestor(hit, GA_ROOT) ?: hit
            // Echo's player on the taskbar is only there while the taskbar is.
            className(user32, root) in taskbars || isOurs(user32, root)
        }
    }

    private fun isOurs(user32: User32, hwnd: WinDef.HWND): Boolean {
        val pid = IntByReference()
        user32.GetWindowThreadProcessId(hwnd, pid)
        return pid.value.toLong() == ProcessHandle.current().pid()
    }

    fun otherAppIsFullscreen(): Boolean = runCatching {
        val user32 = User32.INSTANCE
        val hwnd = user32.GetForegroundWindow() ?: return false
        if (className(user32, hwnd) in shell) return false
        if (isOurs(user32, hwnd)) return false // one of Echo's own windows
        val rect = WinDef.RECT()
        if (!user32.GetWindowRect(hwnd, rect)) return false
        val monitor = user32.MonitorFromWindow(hwnd, WinUser.MONITOR_DEFAULTTONEAREST) ?: return false
        val info = WinUser.MONITORINFO()
        if (!user32.GetMonitorInfo(monitor, info).booleanValue()) return false
        val style = user32.GetWindowLong(hwnd, WinUser.GWL_STYLE)
        val screen = info.rcMonitor.toRectangle()
        coversMonitor(rect.toRectangle(), screen, style and WS_CAPTION == WS_CAPTION, taskbarShows(user32, screen))
    }.getOrDefault(false)
}
