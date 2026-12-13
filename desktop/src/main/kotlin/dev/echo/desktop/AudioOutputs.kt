package dev.echo.desktop

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** The sound outputs Windows has right now: the default one, and every one that works. */
data class OutputSnapshot(val defaultId: String?, val activeIds: Set<String>)

/**
 * True when the output the music was going to has gone: headphones unplugged, Bluetooth
 * headphones disconnected or switched off. Windows then moves the sound to the speakers, which is
 * when the music should stop, like on a phone. A new device appearing, or picking another output
 * by hand while the old one still works, doesn't count.
 */
fun outputLost(before: OutputSnapshot, after: OutputSnapshot): Boolean {
    val was = before.defaultId ?: return false
    return was !in after.activeIds
}

/**
 * True when the output lost earlier ([lostId]) works again and Windows plays through it: the same
 * headphones plugged back in, or Bluetooth reconnected.
 */
fun outputBack(lostId: String, now: OutputSnapshot): Boolean = lostId in now.activeIds && now.defaultId == lostId

/**
 * Whether the music stopped because its output went away, so it can come back with it. Starting
 * the music any other way in between (on the speakers, another track) forgets it.
 */
class UnplugPause {
    @Volatile private var waiting = false

    /** The output went away: true if the music should pause. */
    fun lost(playing: Boolean): Boolean {
        if (playing) waiting = true
        return playing
    }

    /** The output is back: true if the music should play again. */
    fun back(playing: Boolean): Boolean {
        val resume = waiting && !playing
        waiting = false
        return resume
    }

    /** The music started playing. */
    fun played() {
        waiting = false
    }
}

/**
 * Watches Windows' sound outputs (Core Audio, through JNA by hand like [MediaControls]) and calls
 * [onLost] when the one in use goes away, [onBack] when that one returns. Windows reports each change at once; a slow check every
 * few seconds covers anything it doesn't. If any of it fails, the app runs without the watch.
 */
object AudioOutputs {

    /**
     * Starts watching on a background thread of its own; does nothing off Windows. [onWatching]
     * says the watch is set up with Windows, [onError] why it couldn't be.
     */
    fun watch(
        onLost: () -> Unit,
        onBack: () -> Unit = {},
        onWatching: () -> Unit = {},
        onError: (Throwable) -> Unit = { System.err.println("Наушники не отслеживаются: ${it.message}") },
    ) {
        if (!Platform.isWindows()) return
        Thread({ runCatching { run(onLost, onBack, onWatching) }.onFailure(onError) }, "audio-outputs")
            .apply { isDaemon = true }.start()
    }

    /** What the outputs are now; null if Windows can't say. For tests and the watch. */
    fun snapshot(): OutputSnapshot? {
        if (!Platform.isWindows()) return null
        initCom()
        return runCatching { withEnumerator(::snapshotOf) }.getOrNull()
    }

    private fun run(onLost: () -> Unit, onBack: () -> Unit, onWatching: () -> Unit) {
        initCom()
        val enumerator = createEnumerator()
        val changes = LinkedBlockingQueue<Unit>()
        val client = NotificationClient { changes.offer(Unit) }
        check(invoke(enumerator, ENUM_REGISTER_CALLBACK, client.self)) { "RegisterEndpointNotificationCallback" }
        var last = snapshotOf(enumerator)
        var lost: String? = null
        onWatching()
        while (true) {
            // Woken by Windows on any change; otherwise looks again every few seconds anyway.
            changes.poll(RECHECK_SECONDS, TimeUnit.SECONDS)
            // Changes come in bursts (one device leaving changes the default too): let them settle.
            Thread.sleep(SETTLE_MS)
            changes.clear()
            val now = runCatching { snapshotOf(enumerator) }.getOrNull() ?: continue
            val gone = lost
            if (outputLost(last, now)) {
                lost = last.defaultId
                runCatching(onLost)
            } else if (gone != null && outputBack(gone, now)) {
                lost = null
                runCatching(onBack)
            }
            last = now
            client.hashCode() // kept alive for as long as Windows may call it
        }
    }

    private fun snapshotOf(enumerator: Pointer): OutputSnapshot {
        val default = runCatching {
            val device = callOut(enumerator, ENUM_GET_DEFAULT, E_RENDER, E_CONSOLE)
            try { idOf(device) } finally { release(device) }
        }.getOrNull()
        val active = HashSet<String>()
        val collection = callOut(enumerator, ENUM_ENDPOINTS, E_RENDER, DEVICE_STATE_ACTIVE)
        try {
            val count = IntByReference()
            check(invoke(collection, COLLECTION_GET_COUNT, count))
            for (i in 0 until count.value) {
                val device = callOut(collection, COLLECTION_ITEM, i)
                try { active += idOf(device) } finally { release(device) }
            }
        } finally {
            release(collection)
        }
        return OutputSnapshot(default, active)
    }

    private fun idOf(device: Pointer): String {
        val out = PointerByReference()
        check(invoke(device, DEVICE_GET_ID, out))
        try {
            return out.value.getWideString(0)
        } finally {
            ole32.getFunction("CoTaskMemFree").invokeVoid(arrayOf(out.value))
        }
    }

    private fun <T> withEnumerator(block: (Pointer) -> T): T {
        val enumerator = createEnumerator()
        try { return block(enumerator) } finally { release(enumerator) }
    }

    private fun createEnumerator(): Pointer {
        val out = PointerByReference()
        val hr = ole32.getFunction("CoCreateInstance").invokeInt(
            arrayOf(CLSID_ENUMERATOR.pointer(), Pointer.NULL, CLSCTX_ALL, IID_ENUMERATOR.pointer(), out),
        )
        check(hr >= 0 && out.value != null) { "CoCreateInstance(MMDeviceEnumerator): 0x%08x".format(hr) }
        return out.value
    }

    /** Multithreaded COM on this thread; "already initialized" is fine too. */
    private fun initCom() {
        ole32.getFunction("CoInitializeEx").invokeInt(arrayOf(Pointer.NULL, 0 /* COINIT_MULTITHREADED */))
    }

    /**
     * IMMNotificationClient: Windows calls it on its own threads, where little may be done, so
     * every method just wakes the watch.
     */
    private class NotificationClient(wake: () -> Unit) {
        interface QueryInterface : Callback { fun invoke(self: Pointer, iid: Pointer, out: Pointer): Int }
        interface RefCount : Callback { fun invoke(self: Pointer): Int }
        interface OneString : Callback { fun invoke(self: Pointer, id: Pointer?): Int }
        interface StringAndInt : Callback { fun invoke(self: Pointer, id: Pointer?, state: Int): Int }
        interface DefaultChanged : Callback { fun invoke(self: Pointer, flow: Int, role: Int, id: Pointer?): Int }
        interface PropertyChanged : Callback { fun invoke(self: Pointer, id: Pointer?, key: Pointer?): Int }

        private val queryInterface = object : QueryInterface {
            override fun invoke(self: Pointer, iid: Pointer, out: Pointer): Int {
                val asked = GUID(iid)
                return if (asked == IID_UNKNOWN || asked == IID_NOTIFICATION_CLIENT) {
                    out.setPointer(0, self)
                    S_OK
                } else {
                    out.setPointer(0, Pointer.NULL)
                    E_NOINTERFACE
                }
            }
        }
        private val addRef = object : RefCount { override fun invoke(self: Pointer) = 2 }
        private val release = object : RefCount { override fun invoke(self: Pointer) = 1 }
        private val stateChanged = object : StringAndInt { override fun invoke(self: Pointer, id: Pointer?, state: Int): Int { wake(); return S_OK } }
        private val added = object : OneString { override fun invoke(self: Pointer, id: Pointer?): Int { wake(); return S_OK } }
        private val removed = object : OneString { override fun invoke(self: Pointer, id: Pointer?): Int { wake(); return S_OK } }
        private val defaultChanged = object : DefaultChanged { override fun invoke(self: Pointer, flow: Int, role: Int, id: Pointer?): Int { wake(); return S_OK } }
        // Volume and name changes come here, often: nothing to do with outputs coming and going.
        private val propertyChanged = object : PropertyChanged { override fun invoke(self: Pointer, id: Pointer?, key: Pointer?) = S_OK }

        private val table = Memory(8L * Native.POINTER_SIZE).apply {
            listOf(queryInterface, addRef, release, stateChanged, added, removed, defaultChanged, propertyChanged)
                .forEachIndexed { i, cb -> setPointer(i.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(cb)) }
        }
        /** The object itself: just a pointer to [table]. */
        val self = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, table) }
    }

    // ---- COM plumbing

    private val ole32 by lazy { NativeLibrary.getInstance("ole32") }

    private fun vtable(obj: Pointer, slot: Int): Function =
        Function.getFunction(obj.getPointer(0).getPointer(slot.toLong() * Native.POINTER_SIZE))

    private fun invoke(obj: Pointer, slot: Int, vararg args: Any): Boolean =
        vtable(obj, slot).invokeInt(arrayOf(obj, *args)) >= 0

    private fun callOut(obj: Pointer, slot: Int, vararg args: Any): Pointer {
        val out = PointerByReference()
        val hr = vtable(obj, slot).invokeInt(arrayOf(obj, *args, out))
        check(hr >= 0 && out.value != null) { "slot $slot: 0x%08x".format(hr) }
        return out.value
    }

    private fun release(obj: Pointer) {
        vtable(obj, 2).invokeInt(arrayOf(obj))
    }

    private fun GUID.pointer(): Pointer {
        write()
        return getPointer()
    }

    private const val S_OK = 0
    private const val E_NOINTERFACE = 0x80004002.toInt()
    private const val CLSCTX_ALL = 0x17
    private const val E_RENDER = 0
    private const val E_CONSOLE = 0
    private const val DEVICE_STATE_ACTIVE = 1

    // IMMDeviceEnumerator, IMMDeviceCollection, IMMDevice: slots after IUnknown's three.
    private const val ENUM_ENDPOINTS = 3
    private const val ENUM_GET_DEFAULT = 4
    private const val ENUM_REGISTER_CALLBACK = 6
    private const val COLLECTION_GET_COUNT = 3
    private const val COLLECTION_ITEM = 4
    private const val DEVICE_GET_ID = 5

    private const val RECHECK_SECONDS = 3L
    private const val SETTLE_MS = 150L

    private val CLSID_ENUMERATOR = GUID("{BCDE0395-E52F-467C-8E3D-C4579291692E}")
    private val IID_ENUMERATOR = GUID("{A95664D2-9614-4F35-A746-DE8DB63617E6}")
    private val IID_NOTIFICATION_CLIENT = GUID("{7991EEC9-7E89-4D85-8390-6C703CEC60C0}")
    private val IID_UNKNOWN = GUID("{00000000-0000-0000-C000-000000000046}")
}
