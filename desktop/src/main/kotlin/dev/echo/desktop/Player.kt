package dev.echo.desktop

import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    /** An endless queue is fetching its next batch right now. */
    val growing: Boolean = false,
    /** Upcoming tracks are in random order; turning it off restores the original order. */
    val shuffle: Boolean = false,
    /** A finite queue (a playlist, an album) goes round by default; an endless one never repeats. */
    val repeat: Repeat = Repeat.All,
    /** 0–100, as VLC counts it. 0 is silence. */
    val volume: Int = 100,
) {
    val current: Track? get() = queue.getOrNull(index)
}

enum class Repeat { Off, All, One }

/** More tracks for an endless queue; an empty list means "nothing more right now". */
typealias QueueSource = suspend () -> List<Track>

/**
 * Plays YouTube audio through libVLC. Needs VLC 3 (64-bit) installed.
 * [resolve] turns a track id into the URL VLC opens: the cache server's, or YouTube's own.
 */
class Player private constructor(
    private val factory: MediaPlayerFactory,
    private val muted: Boolean,
    private val resolve: (String) -> String,
) {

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
    /** Tracks in a row that failed to start: a few are passed over, then playback stops. */
    @Volatile private var failuresInRow = 0
    /** Track that actually started playing; only those count as listened or skipped. */
    @Volatile private var startedId: String? = null

    @Volatile private var source: QueueSource? = null
    private var extendJob: Job? = null
    /** The queue ran out while more tracks were on their way: play them as soon as they arrive. */
    @Volatile private var waitingForMore = false
    /** The queue as it was before shuffling, to put it back in order. */
    private var unshuffled: List<Track>? = null

    /**
     * Called when playback leaves a track that was playing. [completed]: it played to the end
     * or past 60%; [skipped]: left within the first 30 seconds.
     */
    var onLeave: ((track: Track, completed: Boolean, skipped: Boolean) -> Unit)? = null

    init {
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                if (muted) mediaPlayer.audio().setMute(true)
                // Some audio outputs start each new stream at their own level: put ours back.
                mediaPlayer.audio().setVolume(_state.value.volume)
                retriedId = null
                failuresInRow = 0
                startedId = _state.value.current?.id
                _state.update { it.copy(playing = true, loading = false, error = null) }
            }

            override fun paused(mediaPlayer: MediaPlayer) = _state.update { it.copy(playing = false) }

            // VLC tells the time many times a second; each change redraws the player bar (and the
            // glass over it). Full graphics take every one. Light graphics a few a second, which
            // is all the bar needs on a weak computer: what must move smoothly (the equalizer)
            // counts on from the last report by itself.
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                val shown = _state.value.positionMs
                if (!Graphics.lite || newTime < shown || newTime - shown >= TIME_STEP_MS) {
                    _state.update { it.copy(positionMs = newTime) }
                }
            }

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
                    passOver(S.cantPlay)
                }
            }
        })
    }

    /** Plays [track] with [queue] around it. With a [source] the queue never ends: it asks for more as it runs low. */
    fun play(track: Track, queue: List<Track>, source: QueueSource? = null) {
        val list = queue.ifEmpty { listOf(track) }.distinctBy { it.id }
        this.source = source
        extendJob?.cancel()
        waitingForMore = false
        val index = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        if (_state.value.shuffle) {
            unshuffled = list
            jump(shuffleAfter(list, index), index, auto = false)
        } else {
            unshuffled = null
            jump(list, index, auto = false)
        }
    }

    /** Puts [track] right after the current one; starts playing it if nothing plays. */
    fun playNext(track: Track) = insert(track) { queue, index -> index + 1 }

    /** Puts [track] at the end of the queue; starts playing it if nothing plays. */
    fun addToQueue(track: Track) = insert(track) { queue, _ -> queue.size }

    private fun insert(track: Track, position: (List<Track>, Int) -> Int) {
        if (_state.value.current == null) return play(track, listOf(track))
        _state.update { st ->
            val queue = st.queue.toMutableList()
            var index = st.index
            val existing = queue.indexOfFirst { it.id == track.id }
            if (existing == index) return@update st // it's playing already
            if (existing >= 0) {
                queue.removeAt(existing)
                if (existing < index) index--
            }
            queue.add(position(queue, index).coerceIn(index + 1, queue.size), track)
            st.copy(queue = queue, index = index)
        }
        unshuffled = unshuffled?.let { list -> list.filterNot { it.id == track.id } + track }
    }

    /** Jumps to the track at [index] of the queue. */
    fun skipTo(index: Int) {
        val s = _state.value
        if (index in s.queue.indices && index != s.index) jump(s.queue, index, auto = false)
    }

    /** Removes the track at [index]; removing the playing one moves on to the next. */
    fun remove(index: Int) {
        val s = _state.value
        if (index !in s.queue.indices) return
        val removed = s.queue[index]
        unshuffled = unshuffled?.filterNot { it.id == removed.id }
        val queue = s.queue.filterIndexed { i, _ -> i != index }
        when {
            index < s.index -> _state.update { it.copy(queue = queue, index = it.index - 1) }
            index > s.index -> _state.update { it.copy(queue = queue) }
            queue.isEmpty() -> clear()
            else -> jump(queue, index.coerceAtMost(queue.lastIndex), auto = false)
        }
    }

    /** Stops and empties the queue. Shuffle and repeat stay as they are. */
    fun clear() {
        reportLeave(auto = false)
        source = null
        unshuffled = null
        extendJob?.cancel()
        loadJob?.cancel()
        waitingForMore = false
        native { player.controls().stop() }
        // A fresh state for a fresh start, but the listener's settings carry over.
        _state.update { PlayerState(shuffle = it.shuffle, repeat = it.repeat, volume = it.volume) }
    }

    fun toggleShuffle() {
        val s = _state.value
        if (!s.shuffle) {
            unshuffled = s.queue
            _state.update { it.copy(queue = shuffleAfter(it.queue, it.index), shuffle = true) }
        } else {
            val order = unshuffled.orEmpty().withIndex().associate { (i, t) -> t.id to i }
            unshuffled = null
            _state.update { st ->
                // Tracks added while shuffled keep their place relative to each other, at the end.
                val queue = st.queue.sortedBy { order[it.id] ?: Int.MAX_VALUE }
                st.copy(queue = queue, index = queue.indexOfFirst { it.id == st.current?.id }, shuffle = false)
            }
        }
    }

    fun cycleRepeat() = _state.update {
        it.copy(repeat = when (it.repeat) {
            Repeat.Off -> Repeat.All
            Repeat.All -> Repeat.One
            Repeat.One -> Repeat.Off
        })
    }

    /** Sets the repeat mode outright, e.g. the one remembered from the last launch. */
    fun setRepeat(repeat: Repeat) = _state.update { it.copy(repeat = repeat) }

    /** Keeps everything up to [index] and shuffles the rest. */
    private fun shuffleAfter(queue: List<Track>, index: Int): List<Track> =
        queue.take(index + 1) + queue.drop(index + 1).shuffled()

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
        _state.update {
            PlayerState(
                queue = queue,
                index = index,
                loading = true,
                lengthMs = track.durationSec * 1000,
                endless = source != null,
                // Settings carry over from track to track; without this the volume fell back to
                // the default 100 on every new track, and VLC was set to it as the track began.
                shuffle = it.shuffle,
                repeat = it.repeat,
                volume = it.volume,
            )
        }
        loadJob?.cancel()
        loadJob = scope.launch {
            val url = runCatching { resolve(track.id) }.getOrElse { e ->
                if (isActive) passOver(if (e is ReCaptchaException) S.youtubeLimited else S.error(e.message))
                return@launch
            }
            // The URL lookup blocks and ignores cancellation, so check again before touching VLC.
            native { if (isActive) player.media().play(url, ":http-user-agent=${OkHttpDownloader.USER_AGENT}", ":no-video") }
        }
        extendIfLow()
    }

    /**
     * The current track won't play (removed from YouTube, blocked in this country, a stream that
     * won't open). Like a radio, go on to the next one instead of standing still; after
     * [MAX_FAILURES_IN_ROW] in a row something bigger is wrong (no internet, YouTube limiting us),
     * so stop and say [message].
     */
    private fun passOver(message: String) {
        val s = _state.value
        val somewhereToGo = s.index + 1 < s.queue.size || source != null ||
            (s.repeat == Repeat.All && s.queue.size > 1)
        if (somewhereToGo && failuresInRow < MAX_FAILURES_IN_ROW) {
            failuresInRow++
            retriedId = null
            native { player.submit { advance(auto = false) } }
        } else {
            failuresInRow = 0
            _state.update { it.copy(playing = false, loading = false, error = message) }
        }
    }

    /** Keeps a few tracks queued ahead while the queue is endless. */
    private fun extendIfLow() {
        val s = _state.value
        if (s.queue.size - 1 - s.index > PREFETCH_AHEAD) return
        grow()
    }

    /**
     * The next batch of an endless queue now, however many tracks are still ahead: the list was
     * scrolled to its end, and the listener wants to see what comes next. At most
     * [MAX_AHEAD] wait ahead, so a long scroll doesn't fetch forever.
     */
    fun loadMore() {
        val s = _state.value
        if (s.queue.size - 1 - s.index >= MAX_AHEAD) return
        grow()
    }

    private fun grow() {
        val source = source ?: return
        if (extendJob?.isActive == true) return
        _state.update { it.copy(growing = true) }
        extendJob = scope.launch {
            try {
                val fetched = runCatching { source() }
                val more = fetched.getOrDefault(emptyList())
                if (this@Player.source !== source) return@launch // another queue started meanwhile
                if (more.isEmpty()) {
                    if (waitingForMore) {
                        waitingForMore = false
                        val limited = fetched.exceptionOrNull() is ReCaptchaException
                        _state.update { it.copy(loading = false, error = if (limited) S.youtubeLimited else S.cantFindMore) }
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
            } finally {
                _state.update { it.copy(growing = false) }
            }
        }
    }

    /** The version of VLC doing the playing, for problem reports. */
    val vlcVersion: String? by lazy { native { factory.application().version() }?.let { "$it (${BundledVlc.origin})" } }

    /** Plays on from where it paused; nothing if it plays already or there's no track. */
    fun resume() {
        val s = _state.value
        if (!s.playing && s.current != null) toggle()
    }

    /** Pauses if it plays; otherwise nothing. */
    fun pause() {
        if (_state.value.playing) native { player.controls().setPause(true) }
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
        val repeat = if (source != null) Repeat.Off else s.repeat // an endless queue never repeats
        when {
            auto && repeat == Repeat.One -> jump(s.queue, s.index, auto)
            s.index + 1 < s.queue.size -> jump(s.queue, s.index + 1, auto)
            repeat == Repeat.All && s.queue.isNotEmpty() -> jump(s.queue, 0, auto)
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

    /** Back to the start of the track, or to the one before; a looping queue goes from the first to the last. */
    fun previous() {
        val s = _state.value
        val wraps = s.index == 0 && source == null && s.repeat == Repeat.All && s.queue.size > 1
        when {
            s.positionMs > 3000 -> seek(0)
            wraps -> jump(s.queue, s.queue.lastIndex, auto = false)
            s.index == 0 -> seek(0)
            else -> jump(s.queue, s.index - 1, auto = false)
        }
    }

    /** Sets the loudness, 0–100; takes effect at once, even mid-track. */
    fun setVolume(volume: Int) {
        val v = volume.coerceIn(0, 100)
        if (v > 0) unmutedVolume = v
        _state.update { it.copy(volume = v) }
        native { player.audio().setVolume(v) }
    }

    /** Silence, and back to the level it had before. */
    fun toggleMute() = setVolume(if (_state.value.volume > 0) 0 else unmutedVolume)

    /** The level to come back to after muting. */
    @Volatile private var unmutedVolume = 100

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
    private val levelCache = object : LinkedHashMap<String, Levels>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Levels>) = size > 6
    }

    /**
     * The equalizer levels of a track (see [Levels]); null if it couldn't be read. Blocks while
     * a second, silent libVLC player turns the track into a WAV file, which goes faster than
     * playing it (the audio comes from the local cache), then reads it. The player itself and
     * what you hear are left alone.
     */
    fun levels(trackId: String): Levels? {
        synchronized(levelCache) { levelCache[trackId] }?.let { return it }
        val url = runCatching { resolve(trackId) }.getOrNull() ?: return null
        val wav = File.createTempFile("echo-levels-", ".wav")
        try {
            val done = CountDownLatch(1)
            val analyzer = native { factory.mediaPlayers().newMediaPlayer() } ?: return null
            try {
                analyzer.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
                    override fun finished(mediaPlayer: MediaPlayer) = done.countDown()
                    override fun stopped(mediaPlayer: MediaPlayer) = done.countDown()
                    override fun error(mediaPlayer: MediaPlayer) = done.countDown()
                })
                val dst = wav.absolutePath.replace('\\', '/')
                val sout = ":sout=#transcode{acodec=s16l,channels=1,samplerate=${Levels.RATE}}" +
                    ":std{access=file,mux=wav,dst='$dst'}"
                native { analyzer.media().play(url, sout, ":no-sout-video", ":http-user-agent=${OkHttpDownloader.USER_AGENT}") }
                if (!done.await(3, TimeUnit.MINUTES)) return null
            } finally {
                native { analyzer.controls().stop(); analyzer.release() }
            }
            val levels = Levels.of(Levels.readWav(wav)).takeIf { it.frames > 0 } ?: return null
            synchronized(levelCache) { levelCache[trackId] = levels }
            return levels
        } catch (e: Exception) {
            return null
        } finally {
            wav.delete()
        }
    }

    /** The level VLC's audio output really has; -1 while there is none. For tests. */
    internal fun outputVolume(): Int = native { player.audio().volume() } ?: -1

    private inline fun <T> native(block: () -> T): T? = synchronized(nativeLock) { if (released) null else block() }

    companion object {
        /** Leaving a track before this counts as skipping it. */
        const val SKIP_MS = 30_000L
        /** An endless queue asks for more once this few tracks are left ahead. */
        const val PREFETCH_AHEAD = 3
        /** Scrolling to the end of an endless queue fetches more until this many wait ahead. */
        const val MAX_AHEAD = 300
        /** Broken tracks passed over in a row before playback gives up and says why. */
        const val MAX_FAILURES_IN_ROW = 3
        /** With light graphics the position on screen moves on in steps this long (see timeChanged). */
        const val TIME_STEP_MS = 200L

        /** Null when libVLC was not found on this computer. [muted] is for tests. */
        fun create(muted: Boolean = false, resolve: (String) -> String = YouTube::audioUrl): Player? {
            BundledVlc.prefer()
            if (!NativeDiscovery().discover()) return null
            BundledVlc.refreshPluginList { args -> MediaPlayerFactory(*args).let { f -> AutoCloseable { f.release() } } }
            return Player(MediaPlayerFactory("--quiet", "--no-video"), muted, resolve)
        }
    }
}
