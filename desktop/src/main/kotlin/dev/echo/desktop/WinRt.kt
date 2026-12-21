package dev.echo.desktop

import com.sun.jna.Function
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.ptr.ByteByReference
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

/**
 * Bare WinRT through JNA: interface pointers, vtable slots and HSTRINGs. A slot is the method's
 * place in its interface, counting IInspectable's six methods first. Every call fails with an
 * exception rather than a crash where it can; callers wrap them in runCatching.
 */
internal object WinRt {
    private val combase by lazy { NativeLibrary.getInstance("combase") }

    /** Joins this thread to the multithreaded apartment; "already joined" is fine too. */
    fun initThread() {
        combase.getFunction("RoInitialize").invokeInt(arrayOf(1))
    }

    fun activationFactory(className: String, iid: GUID): Pointer = withHString(className) { name ->
        val out = PointerByReference()
        val hr = combase.getFunction("RoGetActivationFactory").invokeInt(arrayOf(name, iid.pointer(), out))
        check(hr >= 0 && out.value != null) { "RoGetActivationFactory($className): 0x%08x".format(hr) }
        out.value
    }

    fun <T> withHString(text: String, block: (Pointer) -> T): T {
        val out = PointerByReference()
        check(combase.getFunction("WindowsCreateString").invokeInt(arrayOf(WString(text), text.length, out)) >= 0)
        try {
            return block(out.value ?: Pointer.NULL)
        } finally {
            out.value?.let { combase.getFunction("WindowsDeleteString").invokeInt(arrayOf(it)) }
        }
    }

    private fun vtable(obj: Pointer, slot: Int): Function =
        Function.getFunction(obj.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE))

    /** Calls a method returning HRESULT; true on success. */
    fun invoke(obj: Pointer, slot: Int, vararg args: Any): Boolean =
        vtable(obj, slot).invokeInt(arrayOf(obj, *args)) >= 0

    /** Calls a method whose last argument receives an interface pointer; null when it gives none. */
    fun objectOrNull(obj: Pointer, slot: Int, vararg args: Any): Pointer? {
        val out = PointerByReference()
        val hr = vtable(obj, slot).invokeInt(arrayOf(obj, *args, out))
        check(hr >= 0) { "slot $slot: 0x%08x".format(hr) }
        return out.value
    }

    fun obj(obj: Pointer, slot: Int, vararg args: Any): Pointer =
        checkNotNull(objectOrNull(obj, slot, *args)) { "slot $slot: null" }

    fun int(obj: Pointer, slot: Int): Int {
        val out = IntByReference()
        check(invoke(obj, slot, out)) { "slot $slot" }
        return out.value
    }

    /** A WinRT boolean: one byte. */
    fun bool(obj: Pointer, slot: Int): Boolean {
        val out = ByteByReference()
        check(invoke(obj, slot, out)) { "slot $slot" }
        return out.value.toInt() != 0
    }

    /** Reads an HSTRING getter and frees the string. */
    fun string(obj: Pointer, slot: Int): String {
        val handle = objectOrNull(obj, slot) ?: return ""
        try {
            val length = IntByReference()
            val chars = combase.getFunction("WindowsGetStringRawBuffer").invokePointer(arrayOf(handle, length))
                ?: return ""
            return String(chars.getCharArray(0, length.value))
        } finally {
            combase.getFunction("WindowsDeleteString").invokeInt(arrayOf(handle))
        }
    }

    fun queryInterface(obj: Pointer, iid: GUID): Pointer? {
        val out = PointerByReference()
        return if (vtable(obj, 0).invokeInt(arrayOf(obj, iid.pointer(), out)) >= 0) out.value else null
    }

    fun release(obj: Pointer?) {
        if (obj != null) vtable(obj, 2).invokeInt(arrayOf(obj))
    }

    /**
     * Waits for an IAsyncOperation / IAsyncAction to finish, up to [timeoutMs]; true when it
     * completed (not failed, cancelled or still running). Polls, so it needs no callback object.
     */
    fun await(operation: Pointer, timeoutMs: Long): Boolean {
        val info = queryInterface(operation, IID_ASYNC_INFO) ?: return false.also { lastAsyncError = "no IAsyncInfo" }
        try {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            while (true) {
                when (int(info, ASYNC_INFO_STATUS)) {
                    ASYNC_STARTED -> if (System.nanoTime() > deadline) return false else Thread.sleep(2)
                    ASYNC_COMPLETED -> return true
                    else -> {
                        val code = runCatching { int(info, ASYNC_INFO_ERROR_CODE) }.getOrDefault(0)
                        lastAsyncError = "status %d, 0x%08x".format(int(info, ASYNC_INFO_STATUS), code)
                        return false
                    }
                }
            }
        } finally {
            release(info)
        }
    }

    /** Why the last [await] failed, for the log. */
    @Volatile var lastAsyncError: String? = null

    /** IAsyncOperation<T>.GetResults for an interface T. */
    fun results(operation: Pointer): Pointer? = objectOrNull(operation, ASYNC_OPERATION_GET_RESULTS)

    /** The GUID as Windows lays it out in memory (Data1..3 little-endian). */
    private fun GUID.pointer(): Pointer {
        write()
        return getPointer()
    }

    private val IID_ASYNC_INFO = GUID("{00000036-0000-0000-C000-000000000046}")
    private const val ASYNC_INFO_STATUS = 7
    private const val ASYNC_INFO_ERROR_CODE = 8
    private const val ASYNC_OPERATION_GET_RESULTS = 8
    private const val ASYNC_STARTED = 0
    private const val ASYNC_COMPLETED = 1
}
