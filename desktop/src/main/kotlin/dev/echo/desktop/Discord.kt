package dev.echo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.echo.player.data.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The application ID of "Echo" in the Discord Developer Portal (General Information →
 * Application ID). Not a secret: every Rich Presence client ships its own. Empty: the Discord
 * status is off altogether.
 */
const val DISCORD_APP_ID = "1582793673630941297"

/**
 * The logo, shown small in the corner of the cover and in place of a missing one: Discord takes an
 * https link as readily as the key of an uploaded art asset, so the app icon is linked from the
 * repository rather than uploaded. Empty: no logo.
 */
const val DISCORD_LOGO = "https://raw.githubusercontent.com/TomiRoba/echo-desktop/main/desktop/src/main/resources/icon.png"

/** "Listening to …" on the listener's Discord profile (Rich Presence). See [DiscordPresence]. */
object DiscordStatus {
    /** Shown at all (a setting). */
    var on by mutableStateOf(true)
}

/**
 * Discord's local IPC: frames of a little-endian opcode, a little-endian length and that many
 * bytes of UTF-8 JSON, over the named pipe `\\.\pipe\discord-ipc-N`.
 */
object DiscordIpc {
    const val HANDSHAKE = 0
    const val FRAME = 1
    const val CLOSE = 2
    const val PING = 3
    const val PONG = 4

    /** Longer answers than this are not something Discord sends: the stream has lost its place. */
    private const val MAX_FRAME = 1 shl 20

    fun encode(op: Int, json: String): ByteArray {
        val body = json.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(op).putInt(body.size).put(body).array()
    }

    /** Reads one frame: its opcode and its JSON. */
    fun read(pipe: IpcPipe): Pair<Int, String> {
        val head = ByteArray(8).also(pipe::readFully)
        val buffer = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val op = buffer.int
        val length = buffer.int
        if (length !in 0..MAX_FRAME) throw IOException("Bad Discord frame length $length")
        val body = ByteArray(length).also(pipe::readFully)
        return op to String(body, Charsets.UTF_8)
    }

    /** The pipe of a running Discord, or null: tries discord-ipc-0 … 9, as Discord's own SDK does. */
    fun open(): IpcPipe? {
        if (!com.sun.jna.Platform.isWindows()) return null
        for (n in 0..9) {
            val path = "\\\\.\\pipe\\discord-ipc-$n"
            val file = runCatching { RandomAccessFile(File(path), "rw") }.getOrNull() ?: continue
            return FilePipe(file)
        }
        return null
    }
}

/** Both ends of the IPC pipe; a stream pair in tests. */
interface IpcPipe : Closeable {
    fun write(bytes: ByteArray)
    fun readFully(bytes: ByteArray)
}

/**
 * A named pipe opened as a file. It's a synchronous handle, where a read waiting in one thread
 * would hold up a write from another: so every write is followed by reading its answer, in turn.
 */
private class FilePipe(private val file: RandomAccessFile) : IpcPipe {
    override fun write(bytes: ByteArray) = file.write(bytes)
    override fun readFully(bytes: ByteArray) = file.readFully(bytes)
    override fun close() = file.close()
}

/** Streams as a pipe, for tests. */
class StreamPipe(private val input: InputStream, private val output: OutputStream) : IpcPipe {
    override fun write(bytes: ByteArray) {
        output.write(bytes)
        output.flush()
    }

    override fun readFully(bytes: ByteArray) {
        var at = 0
        while (at < bytes.size) {
            val n = input.read(bytes, at, bytes.size - at)
            if (n < 0) throw EOFException()
            at += n
        }
    }

    override fun close() {
        input.close()
        output.close()
    }
}

/** A handshake-done connection to Discord. Any [IOException] means it's gone. */
class DiscordConnection private constructor(private val pipe: IpcPipe) : Closeable {
    private var nonce = 0L

    /** Sets the activity (null clears it) and waits for Discord's answer. */
    fun setActivity(activity: JSONObject?, pid: Long) {
        val args = JSONObject().put("pid", pid).put("activity", activity ?: JSONObject.NULL)
        val command = JSONObject()
            .put("cmd", "SET_ACTIVITY")
            .put("args", args)
            .put("nonce", (++nonce).toString())
        pipe.write(DiscordIpc.encode(DiscordIpc.FRAME, command.toString()))
        val answer = answer(pipe)
        // Refused (a field Discord didn't like): written down, the connection stays.
        if (answer.optString("evt") == "ERROR") ErrorLog.add("Discord: ${answer.optJSONObject("data")?.optString("message")}")
    }

    override fun close() {
        runCatching { pipe.close() }
    }

    companion object {
        /** Says hello as [appId] and waits for READY; throws when Discord says no. */
        fun handshake(pipe: IpcPipe, appId: String): DiscordConnection {
            try {
                pipe.write(DiscordIpc.encode(DiscordIpc.HANDSHAKE, JSONObject().put("v", 1).put("client_id", appId).toString()))
                val ready = answer(pipe)
                if (ready.optString("evt") != "READY") throw IOException("Discord said ${ready.optString("evt")}")
                return DiscordConnection(pipe)
            } catch (e: Exception) {
                runCatching { pipe.close() }
                throw e as? IOException ?: IOException(e)
            }
        }

        /** The next frame that answers something, answering pings on the way. */
        private fun answer(pipe: IpcPipe): JSONObject {
            while (true) {
                val (op, json) = DiscordIpc.read(pipe)
                when (op) {
                    DiscordIpc.FRAME -> return JSONObject(json)
                    DiscordIpc.PING -> pipe.write(DiscordIpc.encode(DiscordIpc.PONG, json))
                    DiscordIpc.CLOSE -> throw IOException("Discord closed: $json")
                    else -> Unit
                }
            }
        }
    }
}

/** What the status shows: one track, playing from [startMs] (unix ms) to [endMs], if known. */
data class Presence(
    val track: Track,
    val startMs: Long,
    val endMs: Long?,
) {
    /**
     * Worth telling Discord: another track, or the time moved by more than [SEEK_SLACK_MS] —
     * a seek. Playing on doesn't move it: the start stays at now − position.
     */
    fun differsFrom(other: Presence?): Boolean {
        if (other == null || other.track.id != track.id || other.track != track) return true
        if (kotlin.math.abs(other.startMs - startMs) > SEEK_SLACK_MS) return true
        if ((other.endMs == null) != (endMs == null)) return true
        return other.endMs != null && endMs != null && kotlin.math.abs(other.endMs - endMs) > SEEK_SLACK_MS
    }

    /** The activity Discord expects: "Listening to", the title, the artist, the cover, the bar. */
    fun toActivity(buttonLabel: String): JSONObject {
        val activity = JSONObject()
            .put("type", 2) // Listening
            .put("status_display_type", 2) // the member list says "Listening to <title>", not "to Echo"
            .put("details", fit(track.title))
        if (track.artist.isNotBlank()) activity.put("state", fit(track.artist))
        activity.put("timestamps", JSONObject().put("start", startMs).apply { if (endMs != null) put("end", endMs) })
        val assets = JSONObject()
        val cover = track.thumbnail?.takeIf { it.startsWith("https://") && it.length <= MAX_IMAGE_URL }
        when {
            cover != null -> {
                assets.put("large_image", cover).put("large_text", fit(track.title))
                if (DISCORD_LOGO.isNotEmpty()) assets.put("small_image", DISCORD_LOGO).put("small_text", "Echo")
            }
            DISCORD_LOGO.isNotEmpty() -> assets.put("large_image", DISCORD_LOGO).put("large_text", fit(track.title))
        }
        if (assets.length() > 0) activity.put("assets", assets)
        activity.put(
            "buttons",
            JSONArray().put(
                JSONObject()
                    .put("label", clip(buttonLabel, MAX_BUTTON))
                    .put("url", "https://music.youtube.com/watch?v=${java.net.URLEncoder.encode(track.id, Charsets.UTF_8)}"),
            ),
        )
        return activity
    }

    companion object {
        /** Bigger jumps than this are a seek; smaller ones, the clock and the player drifting apart. */
        const val SEEK_SLACK_MS = 2_500L
        const val MAX_TEXT = 128
        const val MAX_BUTTON = 32
        const val MAX_IMAGE_URL = 256

        /** What the status should be now; null (none) when nothing plays: paused or stopped. */
        fun of(state: PlayerState, nowMs: Long): Presence? {
            val track = state.current ?: return null
            if (!state.playing) return null
            val start = nowMs - state.positionMs.coerceAtLeast(0)
            val length = state.lengthMs.takeIf { it > 0 } ?: (track.durationSec * 1000).takeIf { it > 0 }
            return Presence(track, start, length?.let { start + it })
        }

        /** Discord wants 2 to 128 characters: a one-letter title gets an invisible second one. */
        fun fit(text: String): String {
            val clipped = clip(text.trim(), MAX_TEXT)
            return if (clipped.codePointCount(0, clipped.length) < 2) clipped + "⠀" else clipped
        }

        /** At most [max] characters, an ellipsis at the end if cut; surrogate pairs stay whole. */
        fun clip(text: String, max: Int): String {
            if (text.length <= max) return text
            var end = max - 1
            if (Character.isHighSurrogate(text[end - 1])) end--
            return text.substring(0, end) + "…"
        }
    }
}

/**
 * Discord takes about five updates in twenty seconds: no closer than [minGapMs] apart and at most
 * [maxInWindow] within [windowMs].
 */
class RateGate(
    private val minGapMs: Long = 2_000,
    private val windowMs: Long = 20_000,
    private val maxInWindow: Int = 5,
) {
    private val sent = ArrayDeque<Long>()

    /** How long to wait from [nowMs] before the next update may go; 0: now. */
    fun waitMs(nowMs: Long): Long {
        while (sent.isNotEmpty() && nowMs - sent.first() >= windowMs) sent.removeFirst()
        var wait = 0L
        sent.lastOrNull()?.let { wait = maxOf(wait, it + minGapMs - nowMs) }
        if (sent.size >= maxInWindow) wait = maxOf(wait, sent.first() + windowMs - nowMs)
        return wait.coerceAtLeast(0)
    }

    fun sent(nowMs: Long) {
        sent.addLast(nowMs)
    }
}

/**
 * Keeps the Discord status in step with the player: the track while it plays, nothing while
 * paused. Discord not running, closed or started later is normal: it is looked for again every
 * [retryMs], quietly. Runs blocking I/O: give it a thread of its own.
 */
class DiscordPresence(
    private val appId: String = DISCORD_APP_ID,
    private val enabled: () -> Boolean = { DiscordStatus.on },
    private val buttonLabel: () -> String = { S.discordButton },
    private val open: () -> IpcPipe? = DiscordIpc::open,
    private val now: () -> Long = System::currentTimeMillis,
    private val retryMs: Long = 20_000,
    private val tickMs: Long = 500,
) {
    private val pid = ProcessHandle.current().pid()
    private val gate = RateGate()
    private var connection: DiscordConnection? = null
    private var nextTry = 0L
    /** What Discord shows now, as far as we know: null with [cleared], nothing. */
    private var shown: Presence? = null
    private var cleared = true

    suspend fun run(state: StateFlow<PlayerState>) {
        if (appId.isBlank()) return
        try {
            while (true) {
                step(state.value)
                delay(tickMs)
            }
        } finally {
            disconnect()
        }
    }

    /** One look at the player: connects, updates or lets go of Discord as needed. */
    fun step(state: PlayerState) {
        if (appId.isBlank()) return
        if (!enabled()) {
            // Turned off: the status goes at once, and so does the connection.
            connection?.let { runCatching { it.setActivity(null, pid) } }
            disconnect()
            return
        }
        val time = now()
        val wanted = Presence.of(state, time)
        val changed = if (wanted == null) !cleared else wanted.differsFrom(shown)
        if (!changed) return
        val conn = connection ?: connect(time) ?: return
        if (gate.waitMs(time) > 0) return // the next tick sends the newest state
        try {
            conn.setActivity(wanted?.toActivity(buttonLabel()), pid)
            gate.sent(time)
            shown = wanted
            cleared = wanted == null
        } catch (_: IOException) {
            disconnect()
        }
    }

    private fun connect(time: Long): DiscordConnection? {
        if (time < nextTry) return null
        nextTry = time + retryMs
        val pipe = runCatching { open() }.getOrNull() ?: return null
        return runCatching { DiscordConnection.handshake(pipe, appId) }.getOrNull()?.also {
            connection = it
            // A fresh connection shows nothing yet.
            shown = null
            cleared = true
        }
    }

    private fun disconnect() {
        connection?.close()
        connection = null
        shown = null
        cleared = true
    }
}
