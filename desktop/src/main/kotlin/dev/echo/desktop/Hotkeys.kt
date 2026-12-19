package dev.echo.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

/**
 * A key a global hotkey can end with: its name in settings, Java's key code (what the settings
 * page sees when it's pressed) and Windows' virtual-key code (what RegisterHotKey wants).
 * Only keys that type nothing on their own with Ctrl/Alt are here, plus letters and digits.
 */
class HotkeyKey(val name: String, val awt: Int, val vk: Int, val label: String = name)

val HOTKEY_KEYS: List<HotkeyKey> = buildList {
    add(HotkeyKey("Space", 32, 0x20))
    add(HotkeyKey("Enter", 10, 0x0D))
    add(HotkeyKey("Left", 37, 0x25, "←"))
    add(HotkeyKey("Up", 38, 0x26, "↑"))
    add(HotkeyKey("Right", 39, 0x27, "→"))
    add(HotkeyKey("Down", 40, 0x28, "↓"))
    add(HotkeyKey("Home", 36, 0x24))
    add(HotkeyKey("End", 35, 0x23))
    add(HotkeyKey("PageUp", 33, 0x21))
    add(HotkeyKey("PageDown", 34, 0x22))
    add(HotkeyKey("Insert", 155, 0x2D))
    ('A'..'Z').forEach { add(HotkeyKey(it.toString(), it.code, it.code)) }
    ('0'..'9').forEach { add(HotkeyKey(it.toString(), it.code, it.code)) }
    (1..12).forEach { add(HotkeyKey("F$it", 111 + it, 0x6F + it)) }
    (0..9).forEach { add(HotkeyKey("Num$it", 96 + it, 0x60 + it)) }
}

/** A combination like Ctrl+Alt+Space. Written and read back as that text. */
data class KeyCombo(
    val key: String,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val win: Boolean = false,
) {
    private val parts get() = listOfNotNull("Ctrl".takeIf { ctrl }, "Alt".takeIf { alt }, "Shift".takeIf { shift }, "Win".takeIf { win })

    /** As saved: "Ctrl+Alt+Right". */
    override fun toString() = (parts + key).joinToString("+")

    /** As shown: "Ctrl+Alt+→". */
    val label: String get() = (parts + (keyOf(key)?.label ?: key)).joinToString("+")

    /** Shift alone isn't enough: Shift+letter is just a capital letter. */
    val valid: Boolean get() = (ctrl || alt || win) && keyOf(key) != null

    companion object {
        fun keyOf(name: String): HotkeyKey? =
            HOTKEY_KEYS.find { it.name.equals(name, ignoreCase = true) || it.label == name }

        /** "Ctrl+Alt+Space" (any case, any spaces) → a combo; null if it isn't a valid one. */
        fun parse(text: String?): KeyCombo? {
            val parts = text?.split('+')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return null
            if (parts.isEmpty()) return null
            val key = keyOf(parts.last()) ?: return null
            var combo = KeyCombo(key.name)
            for (part in parts.dropLast(1)) {
                combo = when (part.lowercase()) {
                    "ctrl", "control" -> combo.copy(ctrl = true)
                    "alt" -> combo.copy(alt = true)
                    "shift" -> combo.copy(shift = true)
                    "win", "windows", "meta" -> combo.copy(win = true)
                    else -> return null
                }
            }
            return combo.takeIf { it.valid }
        }
    }
}

/**
 * What a global hotkey does, and its key out of the box. All are Ctrl+Alt with a key that types
 * nothing: on Polish, German and many other layouts Ctrl+Alt+letter is AltGr+letter (ł, ę, €),
 * and taking those would stop people from typing them anywhere.
 */
enum class HotkeyAction(val default: KeyCombo, val repeats: Boolean = false) {
    PlayPause(KeyCombo("Space", ctrl = true, alt = true)),
    Next(KeyCombo("Right", ctrl = true, alt = true)),
    Previous(KeyCombo("Left", ctrl = true, alt = true)),
    Louder(KeyCombo("Up", ctrl = true, alt = true), repeats = true),
    Quieter(KeyCombo("Down", ctrl = true, alt = true), repeats = true),
    Like(KeyCombo("Enter", ctrl = true, alt = true)),
    ShowHide(KeyCombo("Home", ctrl = true, alt = true));

    /** The same action from the window's own keys; null for showing and hiding the window. */
    val keyAction: KeyAction?
        get() = when (this) {
            PlayPause -> KeyAction.Toggle
            Next -> KeyAction.Next
            Previous -> KeyAction.Previous
            Louder -> KeyAction.Louder
            Quieter -> KeyAction.Quieter
            Like -> KeyAction.Like
            ShowHide -> null
        }

    val title: String
        get() = when (this) {
            PlayPause -> S.hotkeyPlayPause
            Next -> S.hotkeyNext
            Previous -> S.hotkeyPrevious
            Louder -> S.hotkeyLouder
            Quieter -> S.hotkeyQuieter
            Like -> S.hotkeyLike
            ShowHide -> S.hotkeyShowHide
        }

    companion object {
        val defaults: Map<HotkeyAction, KeyCombo?> get() = entries.associateWith { it.default }
    }
}

/** The global hotkeys of the moment, as the settings page and the registration see them. */
object GlobalKeys {
    /** Working outside the window at all (a setting); on until turned off. */
    var on by mutableStateOf(true)
    /** Each action's combination; null: none. */
    var bindings by mutableStateOf(HotkeyAction.defaults)
    /** Actions whose combination another program holds. */
    var busy by mutableStateOf(emptySet<HotkeyAction>())
    /** The settings page waits for a new combination: the hotkeys step aside so it can see it. */
    var capturing by mutableStateOf(false)
}

/** Gives [action] the combination [combo] (null clears it); null back if another action has it. */
fun Map<HotkeyAction, KeyCombo?>.assign(action: HotkeyAction, combo: KeyCombo?): Map<HotkeyAction, KeyCombo?>? {
    if (combo != null && entries.any { it.key != action && it.value == combo }) return null
    return this + (action to combo)
}

/** The action already holding [combo], other than [action]. */
fun Map<HotkeyAction, KeyCombo?>.holder(combo: KeyCombo, action: HotkeyAction): HotkeyAction? =
    entries.find { it.key != action && it.value == combo }?.key

/** What a key pressed while the settings page waits for a combination means. */
sealed interface Capture {
    data object Cancel : Capture
    data object Clear : Capture
    /** Only a modifier so far: keep waiting. */
    data object Waiting : Capture
    /** A key that can't be a hotkey, or no Ctrl/Alt/Win with it. */
    data object Invalid : Capture
    data class Picked(val combo: KeyCombo) : Capture
}

/** Reads a key pressed in capture: [awtCode] is Java's key code (Compose's `key.nativeKeyCode`). */
fun capture(awtCode: Int, ctrl: Boolean, alt: Boolean, shift: Boolean, win: Boolean): Capture {
    when (awtCode) {
        27 -> return Capture.Cancel // Esc
        8, 127 -> return Capture.Clear // Backspace, Delete
        16, 17, 18, 524, 65406 -> return Capture.Waiting // Shift, Ctrl, Alt, Win, AltGr
    }
    val key = HOTKEY_KEYS.find { it.awt == awtCode } ?: return Capture.Invalid
    val combo = KeyCombo(key.name, ctrl, alt, shift, win)
    return if (combo.valid) Capture.Picked(combo) else Capture.Invalid
}

/** Registers and unregisters system-wide hotkeys. Windows' own one is [WindowsHotkeys]; tests use a fake. */
interface HotkeyRegistrar {
    /** False when another program already holds [combo]. */
    fun register(id: Int, combo: KeyCombo, repeats: Boolean): Boolean
    fun unregister(id: Int)
}

/** Keeps the registered hotkeys in step with the settings. */
class GlobalHotkeys(private val registrar: HotkeyRegistrar) {
    private val registered = mutableSetOf<Int>()

    /** Registers [bindings] (none when not [on]) instead of the last ones; returns the actions another program holds. */
    @Synchronized
    fun apply(bindings: Map<HotkeyAction, KeyCombo?>, on: Boolean): Set<HotkeyAction> {
        registered.forEach(registrar::unregister)
        registered.clear()
        if (!on) return emptySet()
        val busy = mutableSetOf<HotkeyAction>()
        for ((action, combo) in bindings) {
            if (combo == null || !combo.valid) continue
            val id = idOf(action)
            if (registrar.register(id, combo, action.repeats)) registered += id else busy += action
        }
        return busy
    }

    fun close() {
        apply(emptyMap(), on = false)
    }

    companion object {
        fun idOf(action: HotkeyAction) = action.ordinal + 1
        fun actionOf(id: Int): HotkeyAction? = HotkeyAction.entries.getOrNull(id - 1)
    }
}

private interface HotkeyUser32 : com.sun.jna.Library {
    fun RegisterHotKey(hwnd: Pointer?, id: Int, modifiers: Int, vk: Int): Boolean
    fun UnregisterHotKey(hwnd: Pointer?, id: Int): Boolean
    fun GetMessageW(msg: Pointer, hwnd: Pointer?, min: Int, max: Int): Int
    fun PeekMessageW(msg: Pointer, hwnd: Pointer?, min: Int, max: Int, remove: Int): Boolean
    fun PostThreadMessageW(thread: Int, msg: Int, wParam: Pointer?, lParam: Pointer?): Boolean
}

private interface HotkeyKernel32 : com.sun.jna.Library {
    fun GetCurrentThreadId(): Int
}

/**
 * Windows' RegisterHotKey on a thread of its own: hotkeys belong to the thread that registers
 * them, and WM_HOTKEY arrives in its message queue. No keyboard hook: Windows tells us about our
 * combinations only, and nothing else that is typed.
 */
class WindowsHotkeys private constructor(private val onPress: (Int) -> Unit) : HotkeyRegistrar, AutoCloseable {
    private val user32 = Native.load("user32", HotkeyUser32::class.java)
    private val kernel32 = Native.load("kernel32", HotkeyKernel32::class.java)
    private val tasks = LinkedBlockingQueue<Runnable>()
    private val ready = CountDownLatch(1)
    @Volatile private var threadId = 0
    private val thread = Thread(::loop, "global-hotkeys").apply { isDaemon = true }

    private fun loop() {
        // MSG on 64-bit Windows: hwnd 8, message 4 (+4), wParam 8, lParam 8, time 4, pt 8, private 4.
        val msg = Memory(64)
        user32.PeekMessageW(msg, null, 0, 0, 0) // makes the thread's message queue
        threadId = kernel32.GetCurrentThreadId()
        ready.countDown()
        while (user32.GetMessageW(msg, null, 0, 0) > 0) {
            when (msg.getInt(8)) {
                WM_HOTKEY -> runCatching { onPress(msg.getLong(16).toInt()) }
                WM_RUN -> while (true) (tasks.poll() ?: break).run()
            }
        }
        // Leftover calls must not wait forever.
        while (true) (tasks.poll() ?: break).run()
    }

    private fun <T> onThread(block: () -> T): T {
        val task = FutureTask(Callable(block))
        tasks.add(task)
        if (!user32.PostThreadMessageW(threadId, WM_RUN, null, null)) task.run()
        return task.get(5, TimeUnit.SECONDS)
    }

    override fun register(id: Int, combo: KeyCombo, repeats: Boolean): Boolean {
        val vk = KeyCombo.keyOf(combo.key)?.vk ?: return false
        var modifiers = 0
        if (combo.alt) modifiers = modifiers or 0x1
        if (combo.ctrl) modifiers = modifiers or 0x2
        if (combo.shift) modifiers = modifiers or 0x4
        if (combo.win) modifiers = modifiers or 0x8
        if (!repeats) modifiers = modifiers or 0x4000 // MOD_NOREPEAT: holding the keys acts once
        return onThread { user32.RegisterHotKey(null, id, modifiers, vk) }
    }

    override fun unregister(id: Int) {
        onThread { user32.UnregisterHotKey(null, id) }
    }

    /** Ends the thread; Windows drops whatever is still registered with it. */
    override fun close() {
        user32.PostThreadMessageW(threadId, WM_QUIT, null, null)
        thread.join(1000)
    }

    companion object {
        private const val WM_QUIT = 0x0012
        private const val WM_HOTKEY = 0x0312
        private const val WM_RUN = 0x8000 + 1 // WM_APP + 1: run the queued calls

        /** [onPress] gets the id of the pressed hotkey, on the hotkeys' thread. Null off Windows or on failure. */
        fun start(onPress: (Int) -> Unit): WindowsHotkeys? {
            if (!Platform.isWindows()) return null
            return runCatching {
                WindowsHotkeys(onPress).apply {
                    thread.start()
                    check(ready.await(5, TimeUnit.SECONDS))
                }
            }.onFailure { ErrorLog.add("Global hotkeys: ${it.message}") }.getOrNull()
        }
    }
}

/**
 * Global hotkeys for the app's lifetime: registered from [GlobalKeys], again whenever the settings
 * change, and kept in [settings]. A press reaches [onAction] on the UI thread.
 */
@Composable
fun GlobalHotkeysEffect(settings: Settings, onAction: (HotkeyAction) -> Unit) {
    val act by rememberUpdatedState(onAction)
    val windows = remember {
        WindowsHotkeys.start { id ->
            GlobalHotkeys.actionOf(id)?.let { action -> SwingUtilities.invokeLater { act(action) } }
        }
    }
    val hotkeys = remember(windows) { windows?.let(::GlobalHotkeys) }
    DisposableEffect(windows) {
        onDispose {
            hotkeys?.close()
            windows?.close()
        }
    }
    LaunchedEffect(hotkeys) {
        hotkeys ?: return@LaunchedEffect
        snapshotFlow { Triple(GlobalKeys.on, GlobalKeys.capturing, GlobalKeys.bindings) }
            .distinctUntilChanged()
            .collect { (on, capturing, bindings) ->
                val busy = withContext(Dispatchers.IO) { hotkeys.apply(bindings, on && !capturing) }
                // While a new combination is picked they are all off; what was busy stays shown.
                if (!capturing) GlobalKeys.busy = busy
            }
    }
    LaunchedEffect(Unit) { snapshotFlow { GlobalKeys.on }.drop(1).collect { settings.globalHotkeys = it } }
    LaunchedEffect(Unit) { snapshotFlow { GlobalKeys.bindings }.drop(1).collect { settings.hotkeys = it } }
}
