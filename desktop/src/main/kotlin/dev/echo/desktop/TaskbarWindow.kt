package dev.echo.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberDialogState
import com.sun.jna.Callback
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.platform.win32.WinUser
import dev.echo.player.data.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import kotlin.math.roundToInt

/** Where the taskbar player is (null: hidden) and whether the taskbar is light. */
data class TaskbarDock(val bounds: Rectangle?, val light: Boolean)

/**
 * The player on the Windows taskbar (see TaskbarPlayer.kt). Windows 11 has no way to put
 * something into the taskbar, so it is a borderless window laid over its empty part: above
 * everything, never taking focus, without a taskbar button of its own. It shows while there is
 * a queue, also with Echo in front, and hides for a fullscreen app or a tucked-away taskbar.
 *
 * With [otherMedia], while Echo isn't playing, it shows what another app plays (a browser tab,
 * Spotify…) and its buttons control that app (see OtherMedia.kt).
 */
@Composable
fun TaskbarWindow(
    player: Player,
    state: PlayerState,
    show: Boolean,
    side: TaskbarSide,
    onOpen: () -> Unit,
    otherMedia: Boolean = false,
) {
    // No window and no watching at all while it isn't wanted.
    if (!show || !Platform.isWindows()) return
    val watch = if (otherMedia) rememberOtherMedia(state) else null
    val other = watch?.media?.collectAsState()?.value
    val content = taskbarContent(state, other)
    if (content == TaskbarContent.Nothing) return
    TaskbarDockWindow(player, state, content, watch, side, onOpen)
}

/** Watches other apps' media while shown; told what Echo does so it steps aside at once. */
@Composable
private fun rememberOtherMedia(state: PlayerState): OtherMediaWatch {
    val watch = remember { OtherMediaWatch(open = WindowsMediaSessions::open) }
    DisposableEffect(watch) {
        watch.start()
        onDispose { watch.stop() }
    }
    val track = state.current
    SideEffect { watch.echo = EchoNow(state.playing || state.loading, track?.title, track?.artist) }
    return watch
}

@Composable
private fun TaskbarDockWindow(
    player: Player,
    state: PlayerState,
    content: TaskbarContent,
    others: OtherMediaWatch?,
    side: TaskbarSide,
    onOpen: () -> Unit,
) {
    val watch = remember { TaskbarWatch() }
    DisposableEffect(watch) {
        watch.start()
        onDispose { watch.stop() }
    }
    SideEffect { watch.side = side }
    val dock by watch.dock.collectAsState()
    val bounds = dock.bounds
    val other = (content as? TaskbarContent.Other)?.media
    // Only what the player shows: the position ticking on doesn't redraw it.
    val shown = remember(state.current, state.playing, state.loading, other) {
        if (other != null) {
            val track = Track("other:${other.key}", other.title.ifBlank { other.appName }, other.artist, 0, null)
            PlayerState(queue = listOf(track), index = 0, playing = other.playing)
        } else {
            PlayerState(queue = listOfNotNull(state.current), index = 0, playing = state.playing, loading = state.loading)
        }
    }
    // The mark moves with the track's levels once the main window has read them; this only looks.
    val read by player.levelsRead.collectAsState()
    val trackId = state.current?.id
    val levels = remember(trackId, read) { trackId?.let(player::cachedLevels) }
    val open by rememberUpdatedState(onOpen)
    val dialog = rememberDialogState(position = WindowPosition(0.dp, 0.dp), size = DpSize(TaskbarFit.WIDTH.dp, 48.dp))
    LaunchedEffect(bounds) {
        val b = bounds ?: return@LaunchedEffect
        dialog.position = WindowPosition(b.x.dp, b.y.dp)
        dialog.size = DpSize(b.width.dp, b.height.dp)
    }

    DialogWindow(
        onCloseRequest = {},
        state = dialog,
        visible = bounds != null,
        title = "Echo",
        undecorated = true,
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true,
    ) {
        // The window's handle, once Windows has made it: for the styles and for staying on top.
        LaunchedEffect(bounds != null) {
            if (bounds == null) return@LaunchedEffect
            while (!window.isDisplayable || window.windowHandle == 0L) delay(16)
            val hwnd = Pointer(window.windowHandle)
            if (watch.window != hwnd) {
                TaskbarWin32.toolWindow(hwnd)
                watch.window = hwnd
            }
        }
        DisposableEffect(Unit) { onDispose { watch.window = null } }
        EchoTheme {
            if (other != null && others != null) {
                // Another app's media: its buttons go to that app, the name brings it forward.
                TaskbarPlayer(
                    state = shown,
                    light = dock.light,
                    onPrevious = others::previous,
                    onToggle = others::toggle,
                    onNext = others::next,
                    onOpen = others::focusApp,
                    alignEnd = side == TaskbarSide.Right,
                    active = bounds != null,
                    app = other.appName,
                    canPrevious = other.canPrevious,
                    canNext = other.canNext,
                )
            } else {
                TaskbarPlayer(
                    state = shown,
                    light = dock.light,
                    onPrevious = player::previous,
                    onToggle = player::toggle,
                    onNext = player::next,
                    onOpen = { open() },
                    alignEnd = side == TaskbarSide.Right,
                    levels = levels,
                    position = { player.state.value.positionMs },
                    active = bounds != null,
                )
            }
        }
    }
}

/** How often the taskbar is looked at: where it is, what covers it, how wide its parts are. */
private const val TICK_MS = 300

/** The tick while a new place waits to settle. */
private const val SETTLE_TICK_MS = 100

/** The registry (button alignment, Widgets, theme) is read every this many ticks. */
private const val REGISTRY_TICKS = 10

/** A fullscreen app is looked for every this many ticks, and whenever another window comes to the front. */
private const val FULLSCREEN_TICKS = 5

/**
 * Watches the taskbar on a thread of its own and says where the player goes ([dock]). Each tick
 * is a few cheap calls; a window coming to the front (the taskbar clicked, say) wakes it at once,
 * so the player is put back above the taskbar without a visible gap.
 */
internal class TaskbarWatch {
    private val state = MutableStateFlow(TaskbarDock(null, light = false))
    val dock: StateFlow<TaskbarDock> = state

    @Volatile var side = TaskbarSide.Left

    /** The player's own window, once shown. */
    @Volatile var window: Pointer? = null

    @Volatile private var running = false
    @Volatile private var foreground = true
    private var centered = true
    private var widgets = false
    private var light = false
    private var fullscreen = false

    // Kept here so the collector never frees the function Windows calls.
    private val onForeground = object : TaskbarWin32.WinEventProc {
        override fun invoke(hook: Pointer?, event: Int, hwnd: Pointer?, idObject: Int, idChild: Int, thread: Int, time: Int) {
            foreground = true
        }
    }

    fun start() {
        if (running) return
        running = true
        Thread(::loop, "taskbar-player").apply { isDaemon = true }.start()
    }

    /** The thread ends within a tick. */
    fun stop() {
        running = false
    }

    private fun loop() {
        val api = TaskbarWin32.api ?: return
        val hook = api.SetWinEventHook(
            EVENT_SYSTEM_FOREGROUND, EVENT_SYSTEM_FOREGROUND, null, onForeground, 0, 0,
            WINEVENT_OUTOFCONTEXT or WINEVENT_SKIPOWNPROCESS,
        )
        val msg = Memory(64)
        var tick = 0
        try {
            while (running) {
                // Sleeps a tick, or less when Windows has an event for us (handled inside PeekMessage).
                api.MsgWaitForMultipleObjects(0, null, false, if (waiting) SETTLE_TICK_MS else TICK_MS, QS_ALLINPUT)
                @Suppress("ControlFlowWithEmptyBody")
                while (api.PeekMessageW(msg, null, 0, 0, PM_REMOVE)) {}
                if (!running) break
                val front = foreground
                foreground = false
                // A tick that fails is simply tried again by the next one.
                try {
                    step(tick++, front)
                } catch (_: Exception) {
                }
            }
        } finally {
            hook?.let(api::UnhookWinEvent)
            state.value = TaskbarDock(null, light)
        }
    }

    private fun step(tick: Int, front: Boolean) {
        if (tick % REGISTRY_TICKS == 0) {
            centered = TaskbarWin32.regInt(WinReg.HKEY_CURRENT_USER, ADVANCED, "TaskbarAl") != 0
            widgets = TaskbarWin32.regInt(WinReg.HKEY_LOCAL_MACHINE, DSH_POLICY, "AllowNewsAndInterests") != 0 &&
                TaskbarWin32.regInt(WinReg.HKEY_CURRENT_USER, ADVANCED, "TaskbarDa") != 0
            light = TaskbarWin32.regInt(WinReg.HKEY_CURRENT_USER, PERSONALIZE, "SystemUsesLightTheme") == 1
        }
        if (front || tick % FULLSCREEN_TICKS == 0) fullscreen = ForegroundWindow.otherAppIsFullscreen()
        val geometry = TaskbarWin32.geometry(centered, widgets)
        val shown = settle.shown
        val onOtherSide = shown != null && geometry != null && sideOf(shown, geometry.taskbar) != side
        val wanted = if (fullscreen || geometry == null) null else taskbarPlayerBounds(geometry, side, onOtherSide)
        // A fullscreen app, a taskbar that moved or slid away: at once. The buttons shifting
        // about (a window shown or hidden, the taskbar redrawing): only once it has settled.
        val now = fullscreen || geometry == null || geometry.taskbar != lastBar
        lastBar = geometry?.taskbar
        val bounds = settle.offer(wanted, System.currentTimeMillis(), now)
        state.value = TaskbarDock(bounds, light)
        if (bounds != null) window?.let { TaskbarWin32.keepOnTop(it, front) }
    }

    private val settle = DockSettle()
    private var lastBar: Rectangle? = null

    /** Looks again soon while a new place waits to settle. */
    val waiting: Boolean get() = settle.waiting

    private fun sideOf(r: Rectangle, bar: Rectangle) =
        if (r.x + r.width / 2 < bar.x + bar.width / 2) TaskbarSide.Left else TaskbarSide.Right

    private companion object {
        const val EVENT_SYSTEM_FOREGROUND = 0x0003
        const val WINEVENT_OUTOFCONTEXT = 0x0000
        const val WINEVENT_SKIPOWNPROCESS = 0x0002
        const val QS_ALLINPUT = 0x04FF
        const val PM_REMOVE = 0x0001
        const val ADVANCED = "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Advanced"
        const val PERSONALIZE = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
        const val DSH_POLICY = "SOFTWARE\\Policies\\Microsoft\\Dsh"
    }
}

/** The Win32 calls behind the taskbar player. */
internal object TaskbarWin32 {
    @Suppress("FunctionName")
    interface Api : com.sun.jna.Library {
        fun SetWinEventHook(min: Int, max: Int, module: Pointer?, proc: WinEventProc, process: Int, thread: Int, flags: Int): Pointer?
        fun UnhookWinEvent(hook: Pointer): Boolean
        fun MsgWaitForMultipleObjects(count: Int, handles: Pointer?, waitAll: Boolean, ms: Int, wake: Int): Int
        fun PeekMessageW(msg: Pointer, hwnd: Pointer?, min: Int, max: Int, remove: Int): Boolean
        fun FindWindowW(className: WString?, title: WString?): Pointer?
        fun FindWindowExW(parent: Pointer?, after: Pointer?, className: WString?, title: WString?): Pointer?
        fun GetWindowRect(hwnd: Pointer, rect: WinDef.RECT): Boolean
        fun GetClassNameW(hwnd: Pointer, name: CharArray, size: Int): Int
        fun MonitorFromWindow(hwnd: Pointer, flags: Int): Pointer?
        fun GetMonitorInfoW(monitor: Pointer, info: WinUser.MONITORINFO): Boolean
        fun WindowFromPoint(point: WinDef.POINT.ByValue): Pointer?
        fun GetAncestor(hwnd: Pointer, flags: Int): Pointer?
        fun SetWindowPos(hwnd: Pointer, after: Pointer?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean
        fun GetWindowLongW(hwnd: Pointer, index: Int): Int
        fun SetWindowLongW(hwnd: Pointer, index: Int, value: Int): Int
    }

    interface WinEventProc : Callback {
        fun invoke(hook: Pointer?, event: Int, hwnd: Pointer?, idObject: Int, idChild: Int, thread: Int, time: Int)
    }

    val api: Api? by lazy { runCatching { Native.load("user32", Api::class.java) }.getOrNull() }

    private val HWND_TOPMOST = Pointer.createConstant(-1L) // the Int overload would cut it to 32 bits
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_NOOWNERZORDER = 0x0200
    private const val SWP_ASYNCWINDOWPOS = 0x4000
    private const val GWL_EXSTYLE = -20
    private const val WS_EX_TOOLWINDOW = 0x00000080
    private const val WS_EX_NOACTIVATE = 0x08000000
    private const val GA_ROOT = 2
    private const val MONITOR_DEFAULTTONEAREST = 2
    private val taskbars = setOf("Shell_TrayWnd", "Shell_SecondaryTrayWnd")

    /** Never activated by a click, and left out of the taskbar and Alt+Tab. */
    fun toolWindow(hwnd: Pointer) {
        val api = api ?: return
        val style = api.GetWindowLongW(hwnd, GWL_EXSTYLE)
        val next = style or WS_EX_TOOLWINDOW or WS_EX_NOACTIVATE
        if (next != style) api.SetWindowLongW(hwnd, GWL_EXSTYLE, next)
    }

    fun regInt(root: WinReg.HKEY, path: String, name: String): Int? = runCatching {
        if (Advapi32Util.registryValueExists(root, path, name)) Advapi32Util.registryGetIntValue(root, path, name) else null
    }.getOrNull()

    private fun rectOf(api: Api, hwnd: Pointer?): Rectangle? {
        hwnd ?: return null
        val r = WinDef.RECT()
        if (!api.GetWindowRect(hwnd, r)) return null
        return Rectangle(r.left, r.top, r.right - r.left, r.bottom - r.top).takeIf { it.width > 0 && it.height > 0 }
    }

    private fun className(api: Api, hwnd: Pointer): String {
        val name = CharArray(256)
        val length = api.GetClassNameW(hwnd, name, name.size)
        return String(name, 0, length.coerceAtLeast(0))
    }

    /**
     * The primary taskbar, in window units. Windows 11 draws its buttons itself, but still keeps
     * the old Start, search and button-list windows where the buttons are, and the tray window
     * where the tray is: their rectangles say what's taken.
     */
    fun geometry(centered: Boolean, widgets: Boolean): TaskbarGeometry? {
        val api = api ?: return null
        val bar = api.FindWindowW(WString("Shell_TrayWnd"), null) ?: return null
        val taskbar = rectOf(api, bar) ?: return null
        val monitor = api.MonitorFromWindow(bar, MONITOR_DEFAULTTONEAREST)?.let { m ->
            val info = WinUser.MONITORINFO()
            if (api.GetMonitorInfoW(m, info)) info.rcMonitor.toRectangle() else null
        } ?: return null
        fun child(name: String) = rectOf(api, api.FindWindowExW(bar, null, WString(name), null))
        val icons = listOfNotNull(child("Start"), child("TrayDummySearchControl"), child("ReBarWindow32"))
            .filter { taskbar.contains(it) }
            .reduceOrNull { a, b -> a.union(b) }
        val scale = windowScale()
        return TaskbarGeometry(
            monitor = monitor.scaled(scale),
            taskbar = taskbar.scaled(scale),
            tray = child("TrayNotifyWnd")?.scaled(scale),
            icons = icons?.scaled(scale),
            centered = centered,
            widgets = widgets,
        )
    }

    /** Screen pixels per window unit on the primary screen (1.25 at 125 %). */
    private fun windowScale(): Double = runCatching {
        GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.defaultTransform.scaleX
    }.getOrDefault(1.0).takeIf { it > 0 } ?: 1.0

    private fun Rectangle.scaled(scale: Double): Rectangle {
        val left = (x / scale).roundToInt()
        val top = (y / scale).roundToInt()
        return Rectangle(left, top, ((x + width) / scale).roundToInt() - left, ((y + height) / scale).roundToInt() - top)
    }

    /**
     * Puts the player back above the taskbar when the taskbar has come over it (it's topmost
     * too, and rises when clicked), or when another window came to the front ([front]).
     */
    fun keepOnTop(hwnd: Pointer, front: Boolean) {
        val api = api ?: return
        val rect = rectOf(api, hwnd) ?: return
        val hit = api.WindowFromPoint(WinDef.POINT.ByValue(rect.x + rect.width / 2, rect.y + rect.height / 2))
        val root = hit?.let { api.GetAncestor(it, GA_ROOT) ?: it }
        if (root == hwnd) return
        if (!front && (root == null || className(api, root) !in taskbars)) return
        api.SetWindowPos(
            hwnd, HWND_TOPMOST, 0, 0, 0, 0,
            SWP_NOMOVE or SWP_NOSIZE or SWP_NOACTIVATE or SWP_NOOWNERZORDER or SWP_ASYNCWINDOWPOS,
        )
    }
}

/**
 * Keeps the player where it is while the taskbar is busy: Windows adds or drops a button with a
 * little animation, and for a moment the free room looks different. A new place (or none) is
 * taken once it has stayed the same for [settleMs]; the first place, and changes marked [offer]'s
 * now, are taken at once.
 */
internal class DockSettle(private val settleMs: Long = 800) {
    var shown: Rectangle? = null
        private set
    private var pending: Rectangle? = null
    private var since = 0L
    var waiting = false
        private set

    fun offer(wanted: Rectangle?, nowMs: Long, now: Boolean = false): Rectangle? {
        when {
            wanted == shown -> waiting = false
            now || shown == null -> {
                shown = wanted
                waiting = false
            }
            !waiting || wanted != pending -> {
                pending = wanted
                since = nowMs
                waiting = true
            }
            nowMs - since >= settleMs -> {
                shown = wanted
                waiting = false
            }
        }
        return shown
    }
}
