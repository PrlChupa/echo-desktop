package dev.echo.desktop

import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinNT
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.IntByReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Another app's media, as Windows' media controls list it: a browser tab, Spotify, a video player. */
data class MediaSession(
    /** Which session: the app's id and, for several from one app, its place among them. */
    val key: String,
    /** The app's AppUserModelId: "Chrome", "MSEdge", "Spotify.exe", "Microsoft.ZuneMusic_…!…". */
    val app: String,
    val title: String,
    val artist: String,
    val playing: Boolean,
    val canPrevious: Boolean = false,
    val canNext: Boolean = false,
) {
    /** A name a person knows the app by. */
    val appName: String get() = appDisplayName(app)
}

/** Every session at one moment, and which one Windows calls current (its key). */
data class MediaSnapshot(val sessions: List<MediaSession>, val current: String? = null)

enum class MediaAction { Toggle, Previous, Next }

/** Where the sessions come from: Windows (WindowsMediaSessions) or, in tests, a fake. */
interface MediaSessions {
    fun read(): MediaSnapshot
    fun control(key: String, action: MediaAction)
    fun close() {}
}

/** What Echo itself is doing, as far as the choice goes. */
data class EchoNow(val playing: Boolean, val title: String? = null, val artist: String? = null)

/** What the taskbar player shows. */
sealed interface TaskbarContent {
    data object Nothing : TaskbarContent
    data object Echo : TaskbarContent
    data class Other(val media: MediaSession) : TaskbarContent
}

/**
 * Echo first while it plays (or loads); otherwise another app's media if there is one to show;
 * otherwise Echo's paused track; otherwise nothing.
 */
fun taskbarContent(echo: PlayerState, other: MediaSession?): TaskbarContent = when {
    echo.current != null && (echo.playing || echo.loading) -> TaskbarContent.Echo
    other != null -> TaskbarContent.Other(other)
    echo.current != null -> TaskbarContent.Echo
    else -> TaskbarContent.Nothing
}

/** The other media being shown, and since when it hasn't played (null: playing). */
data class ShownMedia(val media: MediaSession, val idleSince: Long? = null)

internal object OtherMediaRule {
    /** How long paused media from another app stays on the taskbar. */
    const val HOLD_MS = 60_000L

    /**
     * What to show next from [snapshot], given what was shown. A playing session wins: the one
     * already shown, else Windows' current one, else the first. With nothing playing the shown
     * one stays, paused, for [HOLD_MS] or until it goes away. Echo's own session never counts.
     */
    fun next(snapshot: MediaSnapshot, own: (MediaSession) -> Boolean, shown: ShownMedia?, now: Long): ShownMedia? {
        val others = snapshot.sessions.filterNot(own)
        val playing = others.filter { it.playing }
        val pick = playing.find { it.key == shown?.media?.key }
            ?: playing.find { it.key == snapshot.current }
            ?: playing.firstOrNull()
        if (pick != null) return ShownMedia(pick)
        shown ?: return null
        val still = others.find { it.key == shown.media.key } ?: return null
        val since = shown.idleSince ?: now
        return if (now - since >= HOLD_MS) null else ShownMedia(still, since)
    }

    /** Echo's own entry: by our process' app id, or one showing exactly Echo's track. */
    fun isOwn(session: MediaSession, ownApps: Set<String>, echo: EchoNow): Boolean =
        ownApps.any { it.equals(session.app, ignoreCase = true) } ||
            (echo.title != null && session.title == echo.title && session.artist == (echo.artist ?: ""))
}

/** The ids Windows may give Echo's own media entry: the exe's name ("Echo.exe", "java.exe"). */
internal fun ownMediaApps(): Set<String> {
    val exe = ProcessHandle.current().info().command().orElse(null)?.let { File(it).name }
    return setOfNotNull(exe, exe?.removeSuffix(".exe"), "Echo.exe", "Echo", ShellLinks.APP_ID)
}

/** "Chrome" → Chrome, "Spotify.exe" → Spotify, "Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic" → Media Player. */
internal fun appDisplayName(app: String): String {
    val lower = app.lowercase()
    KNOWN_APPS.entries.find { lower.contains(it.key) }?.let { return it.value }
    // Firefox's id is a hash of where it's installed: 16 hex digits.
    if (app.length == 16 && app.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' }) return "Firefox"
    val base = if ('!' in app) app.substringBefore('_').substringAfterLast('.') else app.substringAfterLast('\\').removeSuffix(".exe").removeSuffix(".EXE")
    return base.replaceFirstChar { it.uppercase() }.ifBlank { app }
}

private val KNOWN_APPS = linkedMapOf(
    "msedge" to "Edge",
    "chrome" to "Chrome",
    "firefox" to "Firefox",
    "opera" to "Opera",
    "brave" to "Brave",
    "vivaldi" to "Vivaldi",
    "yandex" to "Yandex",
    "zunemusic" to "Media Player",
    "zunevideo" to "Movies & TV",
    "spotify" to "Spotify",
    "telegram" to "Telegram",
    "vlc" to "VLC",
    "applemusic" to "Apple Music",
    "itunes" to "iTunes",
)

/**
 * Watches other apps' media on a thread of its own and says which to show ([media]). All WinRT
 * stays on that thread. While Echo plays it doesn't read anything; otherwise it looks once a
 * second. The buttons and a click on the name come in as commands, run on the same thread.
 */
class OtherMediaWatch internal constructor(
    private val open: () -> MediaSessions?,
    private val ownApps: Set<String> = ownMediaApps(),
    private val focus: (MediaSession) -> Unit = AppFocus::bringToFront,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val state = MutableStateFlow<MediaSession?>(null)
    val media: StateFlow<MediaSession?> = state

    @Volatile private var running = false
    private val commands = LinkedBlockingQueue<Any>()
    private var sessions: MediaSessions? = null
    private var shown: ShownMedia? = null
    private var failures = 0

    /** Echo's own state: playing hides other media at once; pausing looks again right away. */
    @Volatile var echo = EchoNow(playing = false)
        set(value) {
            val wake = field.playing != value.playing
            field = value
            if (wake) commands.offer(WAKE)
        }

    fun start() {
        if (running) return
        running = true
        Thread(::loop, "other-media").apply { isDaemon = true }.start()
    }

    /** The thread ends within a second. */
    fun stop() {
        running = false
        commands.offer(WAKE)
    }

    fun toggle() = command(MediaAction.Toggle)
    fun previous() = command(MediaAction.Previous)
    fun next() = command(MediaAction.Next)

    /** Brings the shown media's app to the front, if it can be found. */
    fun focusApp() {
        commands.offer(FOCUS)
    }

    private fun command(action: MediaAction) {
        // Shown at once; the next look corrects it should the app not follow.
        if (action == MediaAction.Toggle) state.value?.let { state.value = it.copy(playing = !it.playing) }
        commands.offer(action)
    }

    private fun loop() {
        try {
            if (Platform.isWindows()) WinRt.initThread()
            var nextLook = 0L
            var tries = 0
            while (running) {
                if (sessions == null) {
                    // Windows can refuse the manager for a while (right after sign-in, after its
                    // media service restarts): asked again soon, then now and then.
                    sessions = runCatching { open() }.getOrNull()
                    if (sessions == null) {
                        commands.poll(if (++tries < 3) RETRY_SOON_MS else RETRY_OPEN_MS, TimeUnit.MILLISECONDS)
                        continue
                    }
                    tries = 0
                }
                val wait = (nextLook - clock()).coerceIn(0L, LOOK_MS)
                val command = commands.poll(wait, TimeUnit.MILLISECONDS)
                if (!running) break
                when (command) {
                    is MediaAction -> {
                        handle(command)
                        nextLook = clock() + AFTER_COMMAND_MS
                    }
                    FOCUS -> state.value?.let { runCatching { focus(it) } }
                    WAKE -> nextLook = 0L
                    else -> {
                        look()
                        nextLook = clock() + LOOK_MS
                    }
                }
            }
        } finally {
            runCatching { sessions?.close() }
            sessions = null
            state.value = null
        }
    }

    /** One look at the sessions; a failed one just shows nothing from other apps. Also for tests. */
    internal fun look() {
        val echoNow = echo
        shown = if (echoNow.playing) {
            null
        } else {
            val read = runCatching { sessions?.read() }
            if (read.isFailure && ++failures >= REOPEN_AFTER) {
                // A manager that keeps failing (its service went away) is dropped and asked for anew.
                runCatching { sessions?.close() }
                sessions = null
                failures = 0
            } else if (read.isSuccess) {
                failures = 0
            }
            val snapshot = read.getOrNull() ?: MediaSnapshot(emptyList())
            OtherMediaRule.next(snapshot, { OtherMediaRule.isOwn(it, ownApps, echoNow) }, shown, clock())
        }
        state.value = shown?.media
    }

    internal fun handle(action: MediaAction) {
        val key = shown?.media?.key ?: return
        runCatching { sessions?.control(key, action) }
    }

    /** For tests: the same as the thread, without it. */
    internal fun attach() {
        sessions = open()
    }

    private companion object {
        const val LOOK_MS = 1000L
        const val RETRY_OPEN_MS = 30_000L
        const val RETRY_SOON_MS = 2_000L
        const val REOPEN_AFTER = 3
        /** Long enough for the app to act on a button, so the look sees the result. */
        const val AFTER_COMMAND_MS = 250L
        val WAKE = Any()
        val FOCUS = Any()
    }
}

/** Other apps' media through Windows.Media.Control (GlobalSystemMediaTransportControlsSessionManager). */
internal class WindowsMediaSessions private constructor(private val manager: Pointer) : MediaSessions {

    override fun read(): MediaSnapshot {
        val current = WinRt.objectOrNull(manager, MANAGER_GET_CURRENT_SESSION)?.let {
            try { WinRt.string(it, SESSION_GET_APP_ID) } finally { WinRt.release(it) }
        }
        val list = mutableListOf<MediaSession>()
        each { key, session -> list += describe(key, session) }
        // Windows names the current one by app only: the first of that app.
        return MediaSnapshot(list, list.firstOrNull { it.app == current }?.key)
    }

    override fun control(key: String, action: MediaAction) {
        each { k, session ->
            if (k != key) return@each
            val slot = when (action) {
                MediaAction.Previous -> SESSION_TRY_SKIP_PREVIOUS
                MediaAction.Next -> SESSION_TRY_SKIP_NEXT
                MediaAction.Toggle -> {
                    val info = WinRt.obj(session, SESSION_GET_PLAYBACK_INFO)
                    val controls = WinRt.obj(info, INFO_GET_CONTROLS)
                    val playing = WinRt.int(info, INFO_GET_STATUS) == STATUS_PLAYING
                    val toggle = runCatching { WinRt.bool(controls, CONTROLS_TOGGLE) }.getOrDefault(true)
                    WinRt.release(controls)
                    WinRt.release(info)
                    when {
                        toggle -> SESSION_TRY_TOGGLE
                        playing -> SESSION_TRY_PAUSE
                        else -> SESSION_TRY_PLAY
                    }
                }
            }
            val op = WinRt.obj(session, slot)
            WinRt.await(op, 1000)
            WinRt.release(op)
        }
    }

    override fun close() = WinRt.release(manager)

    /** Every session with its key; each is released after [block]. */
    private fun each(block: (String, Pointer) -> Unit) {
        val view = WinRt.obj(manager, MANAGER_GET_SESSIONS)
        try {
            val count = WinRt.int(view, VECTOR_SIZE)
            val seen = HashMap<String, Int>()
            for (i in 0 until count) {
                val session = WinRt.objectOrNull(view, VECTOR_GET_AT, i) ?: continue
                try {
                    val app = WinRt.string(session, SESSION_GET_APP_ID)
                    val n = seen.merge(app, 1, Int::plus)!! - 1
                    block("$app#$n", session)
                } finally {
                    WinRt.release(session)
                }
            }
        } finally {
            WinRt.release(view)
        }
    }

    private fun describe(key: String, session: Pointer): MediaSession {
        val app = WinRt.string(session, SESSION_GET_APP_ID)
        val info = WinRt.obj(session, SESSION_GET_PLAYBACK_INFO)
        val playing: Boolean
        val canPrevious: Boolean
        val canNext: Boolean
        try {
            playing = WinRt.int(info, INFO_GET_STATUS) == STATUS_PLAYING
            val controls = WinRt.obj(info, INFO_GET_CONTROLS)
            try {
                canPrevious = WinRt.bool(controls, CONTROLS_PREVIOUS)
                canNext = WinRt.bool(controls, CONTROLS_NEXT)
            } finally {
                WinRt.release(controls)
            }
        } finally {
            WinRt.release(info)
        }
        var title = ""
        var artist = ""
        runCatching {
            val op = WinRt.obj(session, SESSION_TRY_GET_MEDIA_PROPERTIES)
            try {
                if (WinRt.await(op, 500)) {
                    WinRt.results(op)?.let { props ->
                        try {
                            title = WinRt.string(props, PROPS_TITLE)
                            artist = WinRt.string(props, PROPS_ARTIST)
                        } finally {
                            WinRt.release(props)
                        }
                    }
                }
            } finally {
                WinRt.release(op)
            }
        }
        return MediaSession(key, app, title.trim(), artist.trim(), playing, canPrevious, canNext)
    }

    companion object {
        /** The session manager; null where Windows doesn't have one (before Windows 10 1809) or refuses. */
        fun open(): WindowsMediaSessions? = runCatching {
            WinRt.initThread()
            val statics = WinRt.activationFactory(
                "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager", IID_MANAGER_STATICS,
            )
            try {
                val op = WinRt.obj(statics, STATICS_REQUEST_ASYNC)
                try {
                    check(WinRt.await(op, 15_000)) { "RequestAsync: ${WinRt.lastAsyncError}" }
                    WindowsMediaSessions(checkNotNull(WinRt.results(op)))
                } finally {
                    WinRt.release(op)
                }
            } finally {
                WinRt.release(statics)
            }
        }.onFailure { System.err.println("Музыка других приложений недоступна: ${it.message}") }.getOrNull()

        private val IID_MANAGER_STATICS = GUID("{2050C4EE-11A0-57DE-AED7-C97C70338245}")
        private const val STATICS_REQUEST_ASYNC = 6
        // IGlobalSystemMediaTransportControlsSessionManager
        private const val MANAGER_GET_CURRENT_SESSION = 6
        private const val MANAGER_GET_SESSIONS = 7
        // IVectorView<T>
        private const val VECTOR_GET_AT = 6
        private const val VECTOR_SIZE = 7
        // IGlobalSystemMediaTransportControlsSession
        private const val SESSION_GET_APP_ID = 6
        private const val SESSION_TRY_GET_MEDIA_PROPERTIES = 7
        private const val SESSION_GET_PLAYBACK_INFO = 9
        private const val SESSION_TRY_PLAY = 10
        private const val SESSION_TRY_PAUSE = 11
        private const val SESSION_TRY_SKIP_NEXT = 16
        private const val SESSION_TRY_SKIP_PREVIOUS = 17
        private const val SESSION_TRY_TOGGLE = 20
        // ...PlaybackInfo
        private const val INFO_GET_CONTROLS = 6
        private const val INFO_GET_STATUS = 7
        // ...PlaybackControls
        private const val CONTROLS_NEXT = 12
        private const val CONTROLS_PREVIOUS = 13
        private const val CONTROLS_TOGGLE = 16
        // ...MediaProperties
        private const val PROPS_TITLE = 6
        private const val PROPS_ARTIST = 9

        private const val STATUS_PLAYING = 4
    }
}

/** Brings another app's window to the front, found by its media session. Best effort. */
internal object AppFocus {
    private const val SW_RESTORE = 9
    private const val WS_MINIMIZE = 0x20000000
    private const val PROCESS_QUERY_LIMITED_INFORMATION = 0x1000

    fun bringToFront(media: MediaSession) {
        if (!Platform.isWindows()) return
        val app = media.app
        if ('!' in app) {
            // A Store app: asking the shell to open it brings the running one forward.
            ProcessBuilder("explorer.exe", "shell:AppsFolder\\$app").start()
            return
        }
        val exe = exeFor(app) ?: return
        val window = findWindow(exe, media.title) ?: return
        val minimized = User32.INSTANCE.GetWindowLong(window, WinUser.GWL_STYLE) and WS_MINIMIZE != 0
        if (minimized) User32.INSTANCE.ShowWindow(window, SW_RESTORE)
        User32.INSTANCE.SetForegroundWindow(window)
    }

    /** The program behind a session's app id, as a lower-case file name. */
    internal fun exeFor(app: String): String? {
        val lower = app.lowercase()
        return when {
            lower.endsWith(".exe") -> lower.substringAfterLast('\\')
            lower == "chrome" -> "chrome.exe"
            lower == "msedge" -> "msedge.exe"
            app.length == 16 && app.all { it.isDigit() || it.uppercaseChar() in 'A'..'F' } -> "firefox.exe"
            lower.contains("opera") -> "opera.exe"
            lower.contains("brave") -> "brave.exe"
            lower.contains("vivaldi") -> "vivaldi.exe"
            lower.contains("yandex") -> "browser.exe"
            else -> null
        }
    }

    /** A visible top-level window of [exe]; one whose caption has [title] (a browser's tab) first. */
    private fun findWindow(exe: String, title: String): WinDef.HWND? {
        val user32 = User32.INSTANCE
        var best: WinDef.HWND? = null
        var any: WinDef.HWND? = null
        val names = HashMap<Int, String?>()
        user32.EnumWindows({ hwnd, _ ->
            if (user32.IsWindowVisible(hwnd) && user32.GetWindowTextLength(hwnd) > 0 && user32.GetWindow(hwnd, WinDef.DWORD(WinUser.GW_OWNER.toLong())) == null) {
                val pid = IntByReference()
                user32.GetWindowThreadProcessId(hwnd, pid)
                val name = names.getOrPut(pid.value) { processName(pid.value) }
                if (name == exe) {
                    if (any == null) any = hwnd
                    val caption = CharArray(512).let { String(it, 0, user32.GetWindowText(hwnd, it, it.size)) }
                    if (title.isNotBlank() && caption.contains(title, ignoreCase = true)) {
                        best = hwnd
                        return@EnumWindows false
                    }
                }
            }
            true
        }, Pointer.NULL)
        return best ?: any
    }

    private fun processName(pid: Int): String? {
        val handle = Kernel32.INSTANCE.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) ?: return null
        try {
            val buffer = CharArray(WinNT.MAX_PATH * 2)
            val size = IntByReference(buffer.size)
            if (!Kernel32.INSTANCE.QueryFullProcessImageName(handle, 0, buffer, size)) return null
            return File(String(buffer, 0, size.value)).name.lowercase()
        } finally {
            Kernel32.INSTANCE.CloseHandle(handle)
        }
    }
}
