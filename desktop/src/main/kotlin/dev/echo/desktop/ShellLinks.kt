package dev.echo.desktop

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.platform.win32.ShlObj
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File

/**
 * The icon on Echo's shortcuts: the desktop, the Start menu and the taskbar pin. The .exe keeps the
 * icon it was built with, but a shortcut may name any other file. Only shortcuts that start this
 * very Echo are touched, and nothing in them but the icon (and the name of a pin, see below).
 *
 * The taskbar shows the window's own icon only if the window has a name for Windows ([APP_ID]):
 * without one Windows 11 gives it the icon of its .exe. A taskbar pin carries the same name, or it
 * and the open window would be two buttons. The other shortcuts must not: Windows would then take
 * the window's icon from the Start menu, and a change of theme reached the taskbar late or not at all.
 */
object ShellLinks {
    /** Echo's name for Windows (AppUserModelID). */
    const val APP_ID = "TomiRoba.Echo"

    /** Makes [window] Echo's, so the taskbar shows the icon the window has. */
    fun name(window: java.awt.Window) {
        if (!Platform.isWindows()) return
        val hwnd = Pointer(Native.getComponentID(window))
        apartment {
            val out = PointerByReference()
            val hr = NativeLibrary.getInstance("shell32").getFunction("SHGetPropertyStoreForWindow")
                .invokeInt(arrayOf(hwnd, IID_PROPERTY_STORE.bytes(), out))
            check(hr >= 0) { "SHGetPropertyStoreForWindow: 0x%08x".format(hr) }
            try {
                setId(out.value)
            } finally {
                WinRt.release(out.value)
            }
        }
    }

    /** Puts [icon] on the shortcuts of the installed Echo; nothing when run from the sources. */
    fun show(icon: ThemeMode, dir: File) {
        if (!Platform.isWindows()) return
        val exe = ProcessHandle.current().info().command().orElse(null)?.let(::File) ?: return
        if (!exe.name.equals("Echo.exe", ignoreCase = true)) return
        runCatching {
            // The black icon is the one inside the .exe.
            val file = if (icon == ThemeMode.Dark) null else ThemeIcon.file(icon, dir)
            val pins = File(Shell32Util.getFolderPath(ShlObj.CSIDL_APPDATA), "Microsoft\\Internet Explorer\\Quick Launch\\User Pinned\\TaskBar")
            setIcon(places(), pins, exe, file)
        }.onFailure { ErrorLog.add("Shortcut icon: $it") }
    }

    private fun places(): List<File> = listOfNotNull(
        Shell32Util.getFolderPath(ShlObj.CSIDL_DESKTOPDIRECTORY),
        Shell32Util.getFolderPath(ShlObj.CSIDL_PROGRAMS),
        Shell32Util.getFolderPath(ShlObj.CSIDL_PROGRAMS) + "\\Echo",
    ).map(::File)

    /** Gives the shortcuts in [folders] and [pins] that start [exe] the icon in [file] (null: the .exe's own); returns how many changed. */
    internal fun setIcon(folders: List<File>, pins: File, exe: File, file: File?): Int {
        val links = (folders + pins).flatMap { it.listFiles { f -> f.extension.equals("lnk", ignoreCase = true) }.orEmpty().toList() }
        if (links.isEmpty()) return 0
        var changed = 0
        apartment {
            changed = links.count { link ->
                runCatching { setIcon(link, link.parentFile == pins, exe, file) }.onFailure { ErrorLog.add("Shortcut icon, ${link.name}: $it") }.getOrDefault(false)
            }
        }
        return changed
    }

    /** The shell's objects live in a single-threaded apartment: a thread of their own. */
    private fun apartment(block: () -> Unit) {
        val work = Thread({
            val ole = NativeLibrary.getInstance("ole32")
            if (ole.getFunction("CoInitializeEx").invokeInt(arrayOf(Pointer.NULL, 2)) < 0) return@Thread
            try {
                block()
            } catch (e: Throwable) {
                ErrorLog.add("Windows shell: $e")
            } finally {
                ole.getFunction("CoUninitialize").invokeVoid(emptyArray())
            }
        }, "windows-shell")
        work.isDaemon = true
        work.start()
        work.join(10_000)
    }

    private fun getId(store: Pointer): String? {
        val value = Memory(24).apply { clear() }
        call(store, GET_VALUE, idKey(), value)
        try {
            return if (value.getShort(0).toInt() == VT_LPWSTR) value.getPointer(8)?.getWideString(0) else null
        } finally {
            NativeLibrary.getInstance("ole32").getFunction("PropVariantClear").invokeInt(arrayOf(value))
        }
    }

    private fun setId(store: Pointer) {
        val text = Memory((APP_ID.length + 1) * 2L).apply { setWideString(0, APP_ID) }
        val value = Memory(24).apply {
            clear()
            setShort(0, VT_LPWSTR.toShort())
            setPointer(8, text)
        }
        call(store, SET_VALUE, idKey(), value)
        call(store, COMMIT)
    }

    /** PKEY_AppUserModel_ID. */
    private fun idKey(): Pointer = Memory(20).apply {
        write(0, GUID("{9F4C2855-9F79-4B39-A8D0-E1D42DE1D5F3}").bytes().getByteArray(0, 16), 0, 16)
        setInt(16, 5)
    }

    private fun setIcon(link: File, pin: Boolean, exe: File, file: File?): Boolean {
        val out = PointerByReference()
        val made = NativeLibrary.getInstance("ole32").getFunction("CoCreateInstance")
            .invokeInt(arrayOf(CLSID_SHELL_LINK.bytes(), Pointer.NULL, 1, IID_SHELL_LINK.bytes(), out))
        check(made >= 0) { "CoCreateInstance: 0x%08x".format(made) }
        val shell = out.value
        var disk: Pointer? = null
        var store: Pointer? = null
        try {
            call(shell, QUERY_INTERFACE, IID_PERSIST_FILE.bytes(), out)
            disk = out.value
            call(disk, LOAD, WString(link.path), STGM_READWRITE)
            val text = Memory(CHARS * 2L)
            text.clear()
            call(shell, GET_PATH, text, CHARS, Pointer.NULL, 0)
            if (!text.getWideString(0).equals(exe.path, ignoreCase = true)) return false
            val index = IntByReference()
            text.clear()
            call(shell, GET_ICON, text, CHARS, index)
            val wanted = file?.path.orEmpty()
            val now = text.getWideString(0)
            // Without a file of its own a shortcut shows the .exe's icon; naming the .exe is the same.
            val iconFits = now.equals(wanted, ignoreCase = true) || file == null && now.equals(exe.path, ignoreCase = true)
            call(shell, QUERY_INTERFACE, IID_PROPERTY_STORE.bytes(), out)
            store = out.value
            val named = !pin || getId(store) == APP_ID
            if (iconFits && named) return false
            if (!iconFits) call(shell, SET_ICON, WString(wanted), 0)
            if (!named) setId(store)
            call(disk, SAVE, WString(link.path), 1)
        } finally {
            store?.let(WinRt::release)
            disk?.let(WinRt::release)
            WinRt.release(shell)
        }
        // Explorer draws this one shortcut again.
        NativeLibrary.getInstance("shell32").getFunction("SHChangeNotify")
            .invokeVoid(arrayOf(SHCNE_UPDATEITEM, SHCNF_PATH, WString(link.path), Pointer.NULL))
        return true
    }

    private fun call(obj: Pointer, slot: Int, vararg args: Any?) {
        val hr = Function.getFunction(obj.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE)).invokeInt(arrayOf(obj, *args))
        check(hr >= 0) { "slot $slot: 0x%08x".format(hr) }
    }

    private fun GUID.bytes(): Pointer {
        write()
        return pointer
    }

    private val CLSID_SHELL_LINK = GUID("{00021401-0000-0000-C000-000000000046}")
    private val IID_SHELL_LINK = GUID("{000214F9-0000-0000-C000-000000000046}")
    private val IID_PERSIST_FILE = GUID("{0000010B-0000-0000-C000-000000000046}")

    private val IID_PROPERTY_STORE = GUID("{886D8EEB-8CF2-4446-8D02-CDBA1DBDCF99}")

    // Places in the interfaces: IUnknown, then IShellLinkW, IPersistFile and IPropertyStore.
    private const val QUERY_INTERFACE = 0
    private const val GET_PATH = 3
    private const val GET_ICON = 16
    private const val SET_ICON = 17
    private const val LOAD = 5
    private const val SAVE = 6
    private const val GET_VALUE = 5
    private const val SET_VALUE = 6
    private const val COMMIT = 7

    private const val VT_LPWSTR = 31

    private const val CHARS = 1024
    // Opened only for reading, a shortcut refuses to take the app's name.
    private const val STGM_READWRITE = 2
    private const val SHCNE_UPDATEITEM = 0x2000
    private const val SHCNF_PATH = 0x0005
}
