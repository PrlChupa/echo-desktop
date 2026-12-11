package dev.echo.desktop

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Guid.GUID
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference

/** Buttons of the system media controls: media keys, headphones, the volume flyout. */
enum class MediaButton { Play, Pause, Next, Previous }

/**
 * The window's entry in Windows' media controls (SystemMediaTransportControls): the volume flyout
 * shows the track and its cover, and media keys and headphone buttons reach [onButton].
 *
 * WinRT is called through JNA by hand, so everything here is raw COM: interface pointers,
 * vtable slots and HSTRINGs. Each slot number below is the method's position in the interface,
 * counting IInspectable's six methods first. If anything fails, [attach] returns null and the
 * app simply runs without system controls.
 */
class MediaControls private constructor(private val smtc: Pointer, private val handler: ButtonHandler) {

    private val updater: Pointer = call(smtc, SMTC_GET_DISPLAY_UPDATER)
    private val music: Pointer
    private var shownId: String? = null
    private var shownStatus = -1

    init {
        check(invoke(updater, UPDATER_PUT_TYPE, MEDIA_TYPE_MUSIC))
        music = call(updater, UPDATER_GET_MUSIC_PROPERTIES)
        for (slot in listOf(SMTC_PUT_IS_ENABLED, SMTC_PUT_IS_PLAY_ENABLED, SMTC_PUT_IS_PAUSE_ENABLED, SMTC_PUT_IS_NEXT_ENABLED, SMTC_PUT_IS_PREVIOUS_ENABLED)) {
            invoke(smtc, slot, 1)
        }
    }

    /** Shows [state] in the system controls. Cheap to call often: only changes reach Windows. */
    @Synchronized
    fun update(state: PlayerState) {
        val track = state.current
        val status = when {
            track == null -> STATUS_CLOSED
            state.playing -> STATUS_PLAYING
            state.loading -> STATUS_CHANGING
            else -> STATUS_PAUSED
        }
        if (track?.id != shownId) {
            shownId = track?.id
            if (track == null) {
                invoke(updater, UPDATER_CLEAR_ALL)
                invoke(updater, UPDATER_PUT_TYPE, MEDIA_TYPE_MUSIC)
            } else {
                withHString(track.title) { invoke(music, MUSIC_PUT_TITLE, it) }
                withHString(track.artist) { invoke(music, MUSIC_PUT_ARTIST, it) }
                thumbnail(track.thumbnail)
            }
            invoke(updater, UPDATER_UPDATE)
        }
        if (status != shownStatus) {
            shownStatus = status
            invoke(smtc, SMTC_PUT_PLAYBACK_STATUS, status)
        }
    }

    /** The cover, by URL; Windows downloads it itself. Optional: on failure the flyout shows no picture. */
    private fun thumbnail(url: String?) {
        if (url == null) return
        runCatching {
            val uriFactory = activationFactory("Windows.Foundation.Uri", IID_URI_FACTORY)
            val uri = withHString(url) { callOut(uriFactory, URI_CREATE, it) }
            val streams = activationFactory("Windows.Storage.Streams.RandomAccessStreamReference", IID_STREAM_REFERENCE_STATICS)
            val reference = callOut(streams, STREAM_REFERENCE_CREATE_FROM_URI, uri)
            check(invoke(updater, UPDATER_PUT_THUMBNAIL, reference)) { "put_Thumbnail" }
            release(reference)
            release(streams)
            release(uri)
            release(uriFactory)
        }.onFailure { System.err.println("Обложка для системных медиакнопок: ${it.message}") }
    }

    /**
     * The COM object Windows calls on a button press: a TypedEventHandler with
     * QueryInterface, AddRef, Release and Invoke. Kept referenced so the GC can't free the callbacks.
     */
    private class ButtonHandler(private val onButton: (MediaButton) -> Unit) {
        interface QueryInterface : Callback { fun invoke(self: Pointer, iid: Pointer, out: Pointer): Int }
        interface RefCount : Callback { fun invoke(self: Pointer): Int }
        interface Invoke : Callback { fun invoke(self: Pointer, sender: Pointer, args: Pointer): Int }

        private val queryInterface = object : QueryInterface {
            override fun invoke(self: Pointer, iid: Pointer, out: Pointer): Int {
                val asked = GUID(iid)
                return if (asked == IID_UNKNOWN || asked == IID_AGILE || asked == IID_BUTTON_HANDLER) {
                    out.setPointer(0, self)
                    S_OK
                } else {
                    out.setPointer(0, Pointer.NULL)
                    E_NOINTERFACE
                }
            }
        }
        // Lives as long as the app; Windows' reference count doesn't need to free anything.
        private val addRef = object : RefCount { override fun invoke(self: Pointer) = 2 }
        private val release = object : RefCount { override fun invoke(self: Pointer) = 1 }
        private val invoke = object : Invoke {
            override fun invoke(self: Pointer, sender: Pointer, args: Pointer): Int {
                val button = IntByReference()
                if (vtable(args, ARGS_GET_BUTTON).invokeInt(arrayOf(args, button)) >= 0) {
                    when (button.value) {
                        BUTTON_PLAY -> MediaButton.Play
                        BUTTON_PAUSE -> MediaButton.Pause
                        BUTTON_NEXT -> MediaButton.Next
                        BUTTON_PREVIOUS -> MediaButton.Previous
                        else -> null
                    }?.let { runCatching { onButton(it) } }
                }
                return S_OK
            }
        }
        private val table = Memory(4L * Native.POINTER_SIZE).apply {
            listOf(queryInterface, addRef, release, invoke).forEachIndexed { i, cb ->
                setPointer(i.toLong() * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(cb))
            }
        }
        /** The object itself: just a pointer to [table]. */
        val self = Memory(Native.POINTER_SIZE.toLong()).apply { setPointer(0, table) }
    }

    companion object {
        /** Registers [hwnd] with the system media controls; null if Windows refuses or this isn't Windows. */
        fun attach(hwnd: Long, onButton: (MediaButton) -> Unit): MediaControls? {
            if (!Platform.isWindows()) return null
            return runCatching {
                roInitialize()
                val interop = activationFactory("Windows.Media.SystemMediaTransportControls", IID_SMTC_INTEROP)
                val out = PointerByReference()
                val hr = vtable(interop, INTEROP_GET_FOR_WINDOW).invokeInt(arrayOf(interop, Pointer(hwnd), IID_SMTC.pointer(), out))
                release(interop)
                check(hr >= 0) { "GetForWindow: 0x%08x".format(hr) }
                val smtc = out.value
                val handler = ButtonHandler(onButton)
                val token = LongByReference()
                check(vtable(smtc, SMTC_ADD_BUTTON_PRESSED).invokeInt(arrayOf(smtc, handler.self, token)) >= 0)
                MediaControls(smtc, handler)
            }.onFailure { System.err.println("Системные медиакнопки недоступны: ${it.message}") }.getOrNull()
        }

        // ---- COM plumbing

        private val combase = com.sun.jna.NativeLibrary.getInstance("combase")

        private fun roInitialize() {
            // 1 = multithreaded. "Already initialized differently" is fine too.
            combase.getFunction("RoInitialize").invokeInt(arrayOf(1))
        }

        private fun activationFactory(className: String, iid: GUID): Pointer = withHString(className) { name ->
            val out = PointerByReference()
            val hr = combase.getFunction("RoGetActivationFactory").invokeInt(arrayOf(name, iid.pointer(), out))
            check(hr >= 0) { "RoGetActivationFactory($className): 0x%08x".format(hr) }
            out.value
        }

        private fun <T> withHString(text: String, block: (Pointer) -> T): T {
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

        /** Calls a method that takes [args] and returns HRESULT; true on success. */
        private fun invoke(obj: Pointer, slot: Int, vararg args: Any): Boolean =
            vtable(obj, slot).invokeInt(arrayOf(obj, *args)) >= 0

        /** Calls a getter that returns an interface pointer. */
        private fun call(obj: Pointer, slot: Int): Pointer = callOut(obj, slot)

        private fun callOut(obj: Pointer, slot: Int, vararg args: Any): Pointer {
            val out = PointerByReference()
            val hr = vtable(obj, slot).invokeInt(arrayOf(obj, *args, out))
            check(hr >= 0 && out.value != null) { "slot $slot: 0x%08x".format(hr) }
            return out.value
        }

        private fun release(obj: Pointer) {
            vtable(obj, 2).invokeInt(arrayOf(obj))
        }

        /** The GUID as Windows lays it out in memory (Data1..3 little-endian). */
        private fun GUID.pointer(): Pointer {
            write()
            return getPointer()
        }

        private const val S_OK = 0
        private const val E_NOINTERFACE = 0x80004002.toInt()

        private val IID_UNKNOWN = GUID("{00000000-0000-0000-C000-000000000046}")
        private val IID_AGILE = GUID("{94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90}")
        private val IID_SMTC_INTEROP = GUID("{DDB0472D-C911-4A1F-86D9-DC3D71A95F5A}")
        private val IID_SMTC = GUID("{99FA3FF4-1742-42A6-902E-087D41F965EC}")
        /** TypedEventHandler<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>. */
        private val IID_BUTTON_HANDLER = GUID("{0557E996-7B23-5BAE-AA81-EA0D671143A4}")
        private val IID_URI_FACTORY = GUID("{44A9796F-723E-4FDF-A218-033E75B0C084}")
        private val IID_STREAM_REFERENCE_STATICS = GUID("{857309DC-3FBF-4E7D-986F-EF3B1A07A964}")

        // ISystemMediaTransportControlsInterop
        private const val INTEROP_GET_FOR_WINDOW = 6
        // ISystemMediaTransportControls
        private const val SMTC_PUT_PLAYBACK_STATUS = 7
        private const val SMTC_GET_DISPLAY_UPDATER = 8
        private const val SMTC_PUT_IS_ENABLED = 11
        private const val SMTC_PUT_IS_PLAY_ENABLED = 13
        private const val SMTC_PUT_IS_PAUSE_ENABLED = 17
        private const val SMTC_PUT_IS_PREVIOUS_ENABLED = 25
        private const val SMTC_PUT_IS_NEXT_ENABLED = 27
        private const val SMTC_ADD_BUTTON_PRESSED = 32
        // ISystemMediaTransportControlsDisplayUpdater
        private const val UPDATER_PUT_TYPE = 7
        private const val UPDATER_PUT_THUMBNAIL = 11
        private const val UPDATER_GET_MUSIC_PROPERTIES = 12
        private const val UPDATER_CLEAR_ALL = 16
        private const val UPDATER_UPDATE = 17
        // IMusicDisplayProperties
        private const val MUSIC_PUT_TITLE = 7
        private const val MUSIC_PUT_ARTIST = 11
        // ISystemMediaTransportControlsButtonPressedEventArgs
        private const val ARGS_GET_BUTTON = 6
        // IUriRuntimeClassFactory, IRandomAccessStreamReferenceStatics
        private const val URI_CREATE = 6
        private const val STREAM_REFERENCE_CREATE_FROM_URI = 7

        private const val MEDIA_TYPE_MUSIC = 1
        private const val STATUS_CLOSED = 0
        private const val STATUS_CHANGING = 1
        private const val STATUS_PLAYING = 3
        private const val STATUS_PAUSED = 4
        private const val BUTTON_PLAY = 0
        private const val BUTTON_PAUSE = 1
        private const val BUTTON_NEXT = 6
        private const val BUTTON_PREVIOUS = 7
    }
}
