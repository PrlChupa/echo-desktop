package dev.echo.desktop

import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter

data class PlayerState(
    val queue: List<Track> = emptyList(),
    val index: Int = -1,
    val playing: Boolean = false,
    val loading: Boolean = false,
    val positionMs: Long = 0,
    val lengthMs: Long = 0,
    val error: String? = null,
    /** The queue tops itself up as it runs low ("My wave"). */
    val endless: Boolean = false,
) {
    val current: Track? get() = queue.getOrNull(index)
}

/** More tracks for an endless queue; an empty list means "nothing more right now". */
typealias QueueSource = suspend () -> List<Track>

/** Plays YouTube audio through libVLC. Needs VLC 3 (64-bit) installed. */
class Player private constructor(private val factory: MediaPlayerFactory, private val muted: Boolean) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val player: MediaPlayer = factory.mediaPlayers().newMediaPlayer()
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private var loadJob: Job? = null

    /** Guards native calls against [release]: libVLC crashes the JVM if used after it's freed. */
    private val nativeLock = Any()
    @Volatile private var released = false

    /** Track already retried after an error, so a broken one doesn't loop forever. */
    @Volatile private var retriedId: String? = null
    /** Track that actually started playing; only those count as listened or skipped. */
    @Volatile private var startedId: String? = null

    @Volatile private var source: QueueSource? = null
    private var extendJob: Job? = null
    /** The queue ran out while more tracks were on their way: play them as soon as they arrive. */
    @Volatile private var waitingForMore = false

    /**
     * Called when playback leaves a track that was playing. [completed]: it played to the end
     * or past 60%; [skipped]: left within the first 30 seconds.
     */
    var onLeave: ((track: Track, completed: Boolean, skipped: Boolean) -> Unit)? = null

    init {
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                if (muted) mediaPlayer.audio().setMute(true)
                retriedId = null
                startedId = _state.value.current?.id
                _state.update { it.copy(playing = true, loading = false, error = null) }
            }

            override fun paused(mediaPlayer: MediaPlayer) = _state.update { it.copy(playing = false) }

            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) =
                _state.update { it.copy(positionMs = newTime) }

            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) =
                _state.update { it.copy(lengthMs = newLength) }

            // libVLC forbids calling the player from its own callback thread, hence submit().
            override fun finished(mediaPlayer: MediaPlayer) = mediaPlayer.submit { advance(auto = true) }

            // Now and then VLC can't open a stream URL; a fresh one usually works.
            override fun error(mediaPlayer: MediaPlayer) {
                val s = _state.value
                val track = s.current ?: return
                YouTube.invalidate(track.id)
                if (retriedId != track.id) {
                    retriedId = track.id
                    load(s.queue, s.index)
                } else {
                    _state.update { it.copy(playing = false, loading = false, error = "Не удалось воспроизвести трек") }
                }
            }
        })
    }

    /** Plays [track] with [queue] around it. With a [source] the queue never ends: it asks for more as it runs low. */
    fun play(track: Track, queue: List<Track>, source: QueueSource? = null) {
        val list = queue.ifEmpty { listOf(track) }
        this.source = source
        extendJob?.cancel()
        waitingForMore = false
        jump(list, list.indexOfFirst { it.id == track.id }.coerceAtLeast(0), auto = false)
    }

    /** Leaves the current track (reporting how it went) and starts the one at [index]. */
    private fun jump(queue: List<Track>, index: Int, auto: Boolean) {
        reportLeave(auto)
        load(queue, index)
    }

    private fun reportLeave(auto: Boolean) {
        val s = _state.value
        val track = s.current ?: return
        if (startedId != track.id) return
        startedId = null
        val length = s.lengthMs.takeIf { it > 0 } ?: (track.durationSec * 1000)
        val completed = auto || (length > 0 && s.positionMs >= length * 6 / 10)
        val skipped = !completed && s.positionMs < SKIP_MS
        onLeave?.invoke(track, completed, skipped)
    }

    private fun load(queue: List<Track>, index: Int) {
        val track = queue.getOrNull(index) ?: return
        _state.value = PlayerState(
            queue = queue,
            index = index,
            loading = true,
            lengthMs = track.durationSec * 1000,
            endless = source != null,
        )
        loadJob?.cancel()
        loadJob = scope.launch {
            val url = runCatching { YouTube.audioUrl(track.id) }.getOrElse { e ->
                _state.update { it.copy(loading = false, error = "Ошибка: ${e.message}") }
                return@launch
            }
            // The URL lookup blocks and ignores cancellation, so check again before touching VLC.
            native { if (isActive) player.media().play(url, ":http-user-agent=${OkHttpDownloader.USER_AGENT}", ":no-video") }
        }
        extendIfLow()
    }

    /** Keeps a few tracks queued ahead while the queue is endless. */
    private fun extendIfLow() {
        val source = source ?: return
        val s = _state.value
        if (s.queue.size - 1 - s.index > PREFETCH_AHEAD) return
        if (extendJob?.isActive == true) return
        extendJob = scope.launch {
            val more = runCatching { source() }.getOrDefault(emptyList())
            if (this@Player.source !== source) return@launch // another queue started meanwhile
            if (more.isEmpty()) {
                if (waitingForMore) {
                    waitingForMore = false
                    _state.update { it.copy(loading = false, error = "Не получилось подобрать ещё. Проверь интернет") }
                }
                return@launch
            }
            _state.update { st ->
                val present = st.queue.map { it.id }.toHashSet()
                st.copy(queue = st.queue + more.filter { it.id !in present })
            }
            if (waitingForMore) {
                waitingForMore = false
                val st = _state.value
                load(st.queue, st.index + 1)
            }
        }
    }

    fun toggle() {
        val s = _state.value
        when {
            s.current == null -> Unit
            s.playing -> native { player.controls().pause() }
            (native { player.status().length() } ?: 0L) > 0 -> native { player.controls().play() }
            else -> load(s.queue, s.index)
        }
    }

    fun next() = advance(auto = false)

    private fun advance(auto: Boolean) {
        val s = _state.value
        when {
            s.index + 1 < s.queue.size -> jump(s.queue, s.index + 1, auto)
            source != null -> {
                // The end of an endless queue: wait for the next batch.
                reportLeave(auto)
                waitingForMore = true
                native { player.controls().stop() }
                _state.update { it.copy(playing = false, loading = true) }
                extendIfLow()
            }
            else -> {
                reportLeave(auto)
                native { player.controls().stop() }
                _state.update { it.copy(playing = false) }
            }
        }
    }

    fun previous() {
        val s = _state.value
        if (s.positionMs > 3000 || s.index == 0) seek(0) else jump(s.queue, s.index - 1, auto = false)
    }

    fun seek(ms: Long) {
        native { player.controls().setTime(ms) }
        _state.update { it.copy(positionMs = ms) }
    }

    /** Reports the track playing now, e.g. before the app quits. */
    fun reportCurrent() = reportLeave(auto = false)

    fun release() {
        synchronized(nativeLock) {
            if (released) return
            released = true
            scope.cancel()
            player.release()
            factory.release()
        }
    }

    /** Runs [block] on the native player unless it has been released; null if it was. */
    private inline fun <T> native(block: () -> T): T? = synchronized(nativeLock) { if (released) null else block() }

    companion object {
        /** Leaving a track before this counts as skipping it. */
        const val SKIP_MS = 30_000L
        /** An endless queue asks for more once this few tracks are left ahead. */
        const val PREFETCH_AHEAD = 3

        /** Null when libVLC was not found on this computer. [muted] is for tests. */
        fun create(muted: Boolean = false): Player? {
            if (!NativeDiscovery().discover()) return null
            return Player(MediaPlayerFactory("--quiet", "--no-video"), muted)
        }
    }
}
