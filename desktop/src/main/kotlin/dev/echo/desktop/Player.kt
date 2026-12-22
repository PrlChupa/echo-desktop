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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.Equalizer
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
    /** The player whose track the state shows; during a crossfade, the incoming one. */
    @Volatile private var player: MediaPlayer = factory.mediaPlayers().newMediaPlayer()
    /** Every native player: the main one, and a second once a crossfade has needed it. */
    private val players = mutableListOf(player)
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

    /**
     * How long one track fades into the next when it plays to its end; 0: no fade, the next
     * one starts as the last one ends. Takes effect from the next track that starts.
     */
    @Volatile var crossfadeMs: Long = 0

    /** Stops the music by itself after a while or at the end of the track. */
    val sleep = SleepTimer(scope, quiet = ::fadeOutAndPause)

    /** Listened to: how much of [Track] sounded before playback left it (pauses and jumps not counted). */
    var onHeard: ((track: Track, ms: Long) -> Unit)? = null
    /** What sounded of the track playing now, and where the last report left off. */
    @Volatile private var heardMs = 0L
    @Volatile private var heardAt = -1L

    /** Guards [pending] and [fade]. Never taken inside [native] or from VLC's callbacks. */
    private val fadeLock = Any()
    /** The next track warming up on the second player, paused, until its fade begins. */
    @Volatile private var pending: Pending? = null
    /** The fade under way: the last track going quiet as the next one comes up. */
    @Volatile private var fade: Fade? = null
    /** Each player's own gain, for fading (see [CrossfadeCurve]); none while crossfade is off. */
    private val equalizers = HashMap<MediaPlayer, Equalizer>()
    /** Players whose track began with their gain in place: only those can fade out without a click. */
    private val fadeable = HashSet<MediaPlayer>()
    /** Counts the tracks started, so a crossfade is tried once per track, not on every tick. */
    @Volatile private var started = 0
    @Volatile private var triedFor = -1

    private class Pending(val mp: MediaPlayer, val fromId: String, val track: Track, val fadeMs: Long) {
        /** Opened and paused on its first moment: ready to start without a wait. */
        @Volatile var ready = false
        /** Told to play: its "playing" begins the fade. */
        @Volatile var go = false
    }

    private class Fade(val out: MediaPlayer, val into: MediaPlayer, val ms: Long) {
        var job: Job? = null
    }

    /** Players whose sound output opened and hasn't taken our level yet (see audioDeviceChanged). */
    private val settling: MutableSet<MediaPlayer> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        listen(player)
    }

    private fun listen(mp: MediaPlayer) {
        mp.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                if (muted) mediaPlayer.audio().setMute(true)
                if (mediaPlayer !== player) {
                    val p = pending
                    if (p != null && p.mp === mediaPlayer && p.go) mediaPlayer.submit { beginFade(p) }
                    return
                }
                retriedId = null
                failuresInRow = 0
                startedId = _state.value.current?.id
                _state.update { it.copy(playing = true, loading = false, error = null) }
            }

            // VLC opens a new sound output for every track, a moment after "playing", and it
            // starts at the level Windows keeps for the app. A level set while there was no
            // output (between tracks, after a stop) never reached VLC, and one set as the output
            // opens can be lost too. So once it's there, ours goes on it until it reports ours;
            // later changes (Windows' own volume mixer) are left alone.
            override fun audioDeviceChanged(mediaPlayer: MediaPlayer, audioDevice: String?) {
                settling += mediaPlayer
                applyLevel(mediaPlayer)
            }

            override fun volumeChanged(mediaPlayer: MediaPlayer, volume: Float) {
                when {
                    volume < 0 -> settling += mediaPlayer // the output closed
                    mediaPlayer !in settling -> Unit
                    Math.round(volume * 100) == _state.value.volume -> settling -= mediaPlayer
                    else -> applyLevel(mediaPlayer)
                }
            }

            private fun applyLevel(mediaPlayer: MediaPlayer) {
                runCatching {
                    mediaPlayer.submit {
                        native {
                            mediaPlayer.audio().setVolume(_state.value.volume)
                            if (muted) mediaPlayer.audio().setMute(true)
                        }
                    }
                }
            }

            override fun paused(mediaPlayer: MediaPlayer) {
                if (mediaPlayer === player) return _state.update { it.copy(playing = false) }
                pending?.takeIf { it.mp === mediaPlayer }?.ready = true
            }

            // VLC tells the time many times a second; each change redraws the player bar (and the
            // glass over it). Full graphics take every one. Light graphics a few a second, which
            // is all the bar needs on a weak computer: what must move smoothly (the equalizer)
            // counts on from the last report by itself.
            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) {
                if (mediaPlayer !== player) return
                // Time that passed in small steps was heard; a jump was not.
                val since = newTime - heardAt
                if (heardAt >= 0 && since in 1..HEARD_STEP_MS) heardMs += since
                heardAt = newTime
                if (heardMs >= HEARD_REPORT_MS) {
                    val ms = heardMs
                    heardMs = 0
                    _state.value.current?.let { onHeard?.invoke(it, ms) }
                }
                // Right after a seek the bar shows where it went: a report from before VLC got
                // there would pull it back for a moment.
                val target = seekTo
                if (target >= 0) {
                    if (Math.abs(newTime - target) > SEEK_NEAR_MS && System.nanoTime() - seekAt < SEEK_STALE_NS) return
                    seekTo = -1
                }
                val shown = _state.value.positionMs
                if (!Graphics.lite || newTime < shown || newTime - shown >= TIME_STEP_MS) {
                    _state.update { it.copy(positionMs = newTime) }
                }
                watchTheEnd(mediaPlayer, newTime)
            }

            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) {
                if (mediaPlayer === player) _state.update { it.copy(lengthMs = newLength) }
            }

            // libVLC forbids calling the player from its own callback thread, hence submit().
            override fun finished(mediaPlayer: MediaPlayer) {
                if (mediaPlayer === player) mediaPlayer.submit { advance(auto = true) } else leftBehind(mediaPlayer)
            }

            // Now and then VLC can't open a stream URL; a fresh one usually works.
            override fun error(mediaPlayer: MediaPlayer) {
                if (mediaPlayer !== player) return leftBehind(mediaPlayer)
                if (pending != null || fade != null) {
                    // Ending a fade stops a player: not from VLC's own thread.
                    mediaPlayer.submit { if (mediaPlayer === player) settle(); retry() }
                } else {
                    retry()
                }
            }

            private fun retry() {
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

    /** The second player ended or failed: a fading track is over, a warming one is given up. */
    private fun leftBehind(mp: MediaPlayer) {
        fade?.takeIf { it.out === mp }?.let { f -> mp.submit { endFade(f) } }
        pending?.takeIf { it.mp === mp }?.let { p -> mp.submit { synchronized(fadeLock) { drop(p) } } }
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
        settle()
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
        val heard = heardMs
        heardMs = 0
        heardAt = -1
        if (startedId != track.id) return
        startedId = null
        if (heard > 0) onHeard?.invoke(track, heard)
        val length = s.lengthMs.takeIf { it > 0 } ?: (track.durationSec * 1000)
        val completed = auto || (length > 0 && s.positionMs >= length * 6 / 10)
        val skipped = !completed && s.positionMs < SKIP_MS
        onLeave?.invoke(track, completed, skipped)
    }

    private fun load(queue: List<Track>, index: Int) {
        val track = queue.getOrNull(index) ?: return
        settle()
        started++
        seekTo = -1
        _state.update { fresh(it, queue, index, track) }
        loadJob?.cancel()
        loadJob = scope.launch {
            val url = runCatching { resolve(track.id) }.getOrElse { e ->
                if (isActive) passOver(if (e is ReCaptchaException) S.youtubeLimited else S.error(e.message))
                return@launch
            }
            // The URL lookup blocks and ignores cancellation, so check again before touching VLC.
            native {
                if (isActive) {
                    val mp = player
                    gainFor(mp, crossfadeMs > 0, 0f)
                    mp.media().play(url, ":http-user-agent=${OkHttpDownloader.USER_AGENT}", ":no-video", caching(url))
                }
            }
        }
        extendIfLow()
    }

    /**
     * The audio of [id] is about to be swapped for another stream of it ([swap], e.g. a lighter
     * one for a slow connection). If it's the track playing, VLC lets go of the old stream first
     * (else it would read its end as the track's), then opens the new one where it was, paused
     * if it was paused. Any other track is just swapped. Call off VLC's own threads.
     */
    fun reopen(id: String, swap: () -> Unit) {
        val s = _state.value
        if (s.current?.id != id) return swap()
        settle()
        seekTo = -1
        val wasPaused = !s.playing && !s.loading
        val at = native {
            val ms = player.status().time().takeIf { it > 0 } ?: s.positionMs
            player.controls().stop()
            ms
        } ?: return swap()
        swap()
        if (_state.value.current?.id != id) return // the listener moved on meanwhile
        val url = runCatching { resolve(id) }.getOrNull() ?: return
        if (!wasPaused) _state.update { it.copy(loading = true) }
        native {
            val mp = player
            gainFor(mp, crossfadeMs > 0, 0f)
            val options = mutableListOf(":http-user-agent=${OkHttpDownloader.USER_AGENT}", ":no-video", caching(url))
            if (at > 0) options += ":start-time=${at / 1000.0}"
            if (wasPaused) options += ":start-paused"
            mp.media().play(url, *options.toTypedArray())
        }
    }

    /**
     * How much VLC buffers before it plays. Its default, a second, is for the open internet; our
     * own server on this computer hands the audio over as fast as it has it (and keeps a
     * download running ahead), so a short buffer starts the sound that much sooner.
     */
    private fun caching(url: String): String =
        ":network-caching=" + if (url.startsWith("http://127.0.0.1:")) LOCAL_CACHING_MS else REMOTE_CACHING_MS

    /** The state as [track] at [index] of [queue] begins. */
    private fun fresh(st: PlayerState, queue: List<Track>, index: Int, track: Track) = PlayerState(
        queue = queue,
        index = index,
        loading = true,
        lengthMs = track.durationSec * 1000,
        endless = source != null,
        // Settings carry over from track to track; without this the volume fell back to
        // the default 100 on every new track, and VLC was set to it as the track began.
        shuffle = st.shuffle,
        repeat = st.repeat,
        volume = st.volume,
    )

    /**
     * Before [mp] opens a track: gives it its own gain, at [db], when it may fade, or takes the
     * gain away when it won't (then its sound path is exactly VLC's own). Call inside [native].
     */
    private fun gainFor(mp: MediaPlayer, on: Boolean, db: Float) {
        if (on) {
            val eq = equalizers.getOrPut(mp) { factory.equalizer().newEqualizer() }
            eq.setPreamp(db)
            if (mp.audio().equalizer() !== eq) mp.audio().setEqualizer(eq)
            fadeable += mp
        } else {
            if (equalizers.remove(mp) != null) mp.audio().setEqualizer(null)
            fadeable -= mp
        }
    }

    /** Where a track playing to its end goes next, when that's another track; null otherwise. */
    private fun naturalNext(s: PlayerState): Int? {
        if (sleep.state.value == SleepState.EndOfTrack) return null // the music stops there
        val repeat = if (source != null) Repeat.Off else s.repeat
        return when {
            s.current == null || repeat == Repeat.One -> null
            s.index + 1 < s.queue.size -> s.index + 1
            repeat == Repeat.All && s.queue.size > 1 -> 0
            else -> null
        }
    }

    /**
     * Called as the active track plays: near its end, warms the next track up on the second
     * player, paused, and starts it as the fade is due. Runs on VLC's callback thread, so it
     * only looks and hands the work on.
     */
    private fun watchTheEnd(mp: MediaPlayer, time: Long) {
        val settingMs = crossfadeMs
        if (settingMs <= 0 || fade != null) return
        val s = _state.value
        if (!s.playing || s.lengthMs <= 0) return
        val remaining = s.lengthMs - time
        val p = pending
        if (p == null) {
            if (remaining <= settingMs + PRELOAD_MS && triedFor != started) {
                triedFor = started
                val token = started
                scope.launch { preload(token) }
            }
        } else if (!p.go && remaining <= p.fadeMs) {
            p.go = true
            mp.submit { startIncoming(p) }
        }
    }

    private fun preload(token: Int) {
        val s = _state.value
        val from = s.current ?: return
        val next = naturalNext(s) ?: return
        val track = s.queue[next]
        val fadeMs = CrossfadeCurve.lengthMs(crossfadeMs, s.lengthMs, track.durationSec * 1000L)
        if (fadeMs <= 0 || track.id == from.id) return
        val url = runCatching { resolve(track.id) }.getOrNull() ?: return
        synchronized(fadeLock) {
            if (token != started || pending != null || fade != null) return
            val out = player
            val ok = native {
                if (out !in fadeable) return@native false
                val mp = players.firstOrNull { it !== out } ?: factory.mediaPlayers().newMediaPlayer().also {
                    players += it
                    listen(it)
                }
                // The level and silence it starts at are its own until it plays: give it ours.
                mp.audio().setVolume(s.volume)
                if (muted) mp.audio().setMute(true)
                gainFor(mp, true, CrossfadeCurve.FLOOR_DB)
                pending = Pending(mp, from.id, track, fadeMs)
                mp.media().play(url, ":http-user-agent=${OkHttpDownloader.USER_AGENT}", ":no-video", caching(url), ":start-paused")
                true
            }
            if (ok != true) pending = null
        }
    }

    /** True while [p] still follows what plays: the listener hasn't moved on, paused or changed the queue. */
    private fun stillNext(p: Pending): Boolean {
        val s = _state.value
        if (!s.playing || s.current?.id != p.fromId) return false
        val next = naturalNext(s) ?: return false
        return s.queue[next].id == p.track.id
    }

    private fun startIncoming(p: Pending) {
        synchronized(fadeLock) {
            if (pending !== p) return
            // Not opened in time (a slow network), or turned off meanwhile: the plain way, after this one ends.
            if (!p.ready || crossfadeMs <= 0 || !stillNext(p)) return drop(p)
            native { p.mp.controls().play() }
        }
    }

    /**
     * The next track has begun: from here the state shows it, as a fade begins (as Spotify does),
     * and the last one is counted as played to the end. Then the two cross over.
     */
    private fun beginFade(p: Pending): Unit = synchronized(fadeLock) {
        if (pending !== p) return
        if (!stillNext(p)) return drop(p)
        pending = null
        val s = _state.value
        val next = naturalNext(s)!!
        val remaining = s.lengthMs - s.positionMs
        reportLeave(auto = true)
        val out = player
        player = p.mp
        started++
        seekTo = -1
        val length = native { p.mp.status().length() }?.takeIf { it > 0 } ?: (p.track.durationSec * 1000L)
        val time = native { p.mp.status().time() }?.coerceAtLeast(0) ?: 0
        retriedId = null
        failuresInRow = 0
        startedId = p.track.id
        _state.update {
            fresh(it, it.queue, next, p.track).copy(loading = false, playing = true, lengthMs = length, positionMs = time)
        }
        native { p.mp.audio().setVolume(s.volume) }
        val f = Fade(out, p.mp, remaining.coerceIn(MIN_TAIL_MS, p.fadeMs))
        fade = f
        f.job = scope.launch {
            val begun = System.currentTimeMillis()
            while (isActive) {
                val progress = (System.currentTimeMillis() - begun).toFloat() / f.ms
                if (progress >= 1f) break
                val (outGain, inGain) = CrossfadeCurve.gains(progress)
                native {
                    if (fade !== f) return@native // cut short meanwhile: leave the levels it set
                    equalizers[f.out]?.setPreamp(CrossfadeCurve.preampDb(outGain))
                    equalizers[f.into]?.setPreamp(CrossfadeCurve.preampDb(inGain))
                }
                delay(FADE_TICK_MS)
            }
            endFade(f)
        }
        extendIfLow()
    }

    /** The fade is over (or cut short): the last track stops, the new one is at full level. */
    private fun endFade(f: Fade): Unit = synchronized(fadeLock) {
        if (fade !== f) return
        fade = null
        f.job?.cancel()
        native {
            f.out.controls().stop()
            equalizers[f.out]?.setPreamp(0f)
            equalizers[f.into]?.setPreamp(0f)
        }
    }

    /** Gives up the warming track. Call holding [fadeLock]. */
    private fun drop(p: Pending) {
        if (pending !== p) return
        pending = null
        native { p.mp.controls().stop() }
    }

    /**
     * The listener does something (skips, seeks, pauses): any fade ends at once, with the new
     * track playing on its own at full level, and a track warming up is given up.
     */
    private fun settle() {
        if (pending == null && fade == null) return
        synchronized(fadeLock) {
            pending?.let(::drop)
            fade?.let(::endFade)
        }
    }

    /** A fade is under way. For tests. */
    internal val fading: Boolean get() = fade != null

    /** How many native players are playing right now. For tests. */
    internal fun playingCount(): Int = native { players.count { it.status().isPlaying } } ?: 0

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
        settle()
        if (_state.value.playing) native { player.controls().setPause(true) }
    }

    /** Quieter and quieter over [SLEEP_FADE_MS], then paused; the level is as it was afterwards. */
    private suspend fun fadeOutAndPause() {
        try {
            val steps = (SLEEP_FADE_MS / FADE_TICK_MS).toInt()
            for (i in 1..steps) {
                val s = _state.value
                if (!s.playing && !s.loading) return // paused by hand meanwhile
                val level = (s.volume * (1f - i.toFloat() / steps)).toInt()
                native { players.forEach { it.audio().setVolume(level) } }
                delay(FADE_TICK_MS)
            }
            // A track still opening can't be paused: wait until it begins.
            withTimeoutOrNull(SLEEP_OPEN_WAIT_MS) { _state.first { !it.loading } }
            pause()
            // The level goes back only once the sound has stopped, or its return would be heard.
            withTimeoutOrNull(1_000) { _state.first { !it.playing } }
        } finally {
            native { players.forEach { it.audio().setVolume(_state.value.volume) } }
        }
    }

    fun toggle() {
        settle()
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
        settle()
        val s = _state.value
        val repeat = if (source != null) Repeat.Off else s.repeat // an endless queue never repeats
        when {
            auto && sleep.stopsHere() -> {
                reportLeave(auto)
                native { player.controls().stop() }
                _state.update { it.copy(playing = false, loading = false, positionMs = 0) }
            }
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
        // One audio session for both players, but each keeps the level it starts its next track at.
        native { players.forEach { it.audio().setVolume(v) } }
    }

    /** Silence, and back to the level it had before. */
    fun toggleMute() = setVolume(if (_state.value.volume > 0) 0 else unmutedVolume)

    /** The level to come back to after muting. */
    @Volatile private var unmutedVolume = 100

    fun seek(ms: Long) {
        settle()
        seekAt = System.nanoTime()
        // A track still opening may not take the seek: its times are its own.
        seekTo = if (_state.value.loading) -1 else ms
        native { player.controls().setTime(ms) }
        _state.update { it.copy(positionMs = ms) }
    }

    /** Where the last seek went, until VLC reports a time near it (see timeChanged); -1: none. */
    @Volatile private var seekTo = -1L
    @Volatile private var seekAt = 0L

    /** Reports the track playing now, e.g. before the app quits. */
    fun reportCurrent() = reportLeave(auto = false)

    fun release() {
        synchronized(nativeLock) {
            if (released) return
            released = true
            scope.cancel()
            pending = null
            fade = null
            players.forEach { it.release() }
            factory.release()
        }
    }

    /** Runs [block] on the native player unless it has been released; null if it was. */
    private val levelCache = object : LinkedHashMap<String, Levels>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Levels>) = size > 6
    }

    private val levelsCount = MutableStateFlow(0)

    /** Ticks each time a track's levels are read, for those who only look them up ([cachedLevels]). */
    val levelsRead: StateFlow<Int> = levelsCount

    /** The levels of a track if they are read already; never reads them itself. */
    fun cachedLevels(trackId: String): Levels? = synchronized(levelCache) { levelCache[trackId] }

    /**
     * The equalizer levels of a track (see [Levels]); null if it couldn't be read. Blocks while
     * the track is turned into samples (see [samples]).
     */
    fun levels(trackId: String, durationMs: Long = 0): Levels? {
        synchronized(levelCache) { levelCache[trackId] }?.let { return it }
        val levels = samples(trackId, durationMs)?.let(Levels::of)?.takeIf { it.frames > 0 } ?: return null
        synchronized(levelCache) { levelCache[trackId] = levels }
        levelsCount.update { it + 1 }
        return levels
    }

    /**
     * The whole track as mono samples at [Levels.RATE]; null if it couldn't be read. Blocks while
     * a second, silent libVLC player turns the track into a WAV file, which goes faster than
     * playing it (the audio comes from the local cache), then reads it. The player itself and
     * what you hear are left alone.
     */
    fun samples(trackId: String, durationMs: Long = 0): ShortArray? {
        // A long track would be hundreds of megabytes as a WAV, and in memory: not worth a wave.
        if (durationMs > MAX_LEVELS_MS) return null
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
            // The length a track says it has can be wrong (or unknown): the file says for sure.
            if (wav.length() > MAX_LEVELS_MS / 1000 * Levels.RATE * 2 + 4096) return null
            return Levels.readWav(wav)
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
        /** Tracks longer than this get no levels (see [levels]). */
        const val MAX_LEVELS_MS = 15 * 60_000L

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
        /** After a seek, VLC's times this close to where it went are its own; others are from before. */
        const val SEEK_NEAR_MS = 1_500L
        /** ...unless it hasn't got there in this long (a stream it can't seek in): then they are believed. */
        const val SEEK_STALE_NS = 5_000_000_000L
        /** The next track starts opening this long before its fade is due, so it's ready on time. */
        const val PRELOAD_MS = 10_000L
        /** VLC's buffer for audio from our own server, and from anywhere else (its default). */
        const val LOCAL_CACHING_MS = 300
        const val REMOTE_CACHING_MS = 1000
        /** A fade that begins later than planned still lasts at least this long. */
        const val MIN_TAIL_MS = 300L
        /** How often the levels move during a fade. */
        const val FADE_TICK_MS = 40L
        /** The sleep timer takes this long to go quiet. */
        const val SLEEP_FADE_MS = 6_000L
        const val SLEEP_OPEN_WAIT_MS = 20_000L
        /** Listening is reported this often, so a long mix counts even if the computer loses power. */
        const val HEARD_REPORT_MS = 60_000L
        /** Reports of the time further apart than this are a jump, not listening. */
        const val HEARD_STEP_MS = 3_000L

        /** Null when libVLC was not found on this computer. [muted] is for tests. */
        fun create(muted: Boolean = false, resolve: (String) -> String = { YouTube.audioUrl(it, whole = true) }): Player? {
            BundledVlc.prefer()
            if (!NativeDiscovery().discover()) return null
            BundledVlc.refreshPluginList { args -> MediaPlayerFactory(*args).let { f -> AutoCloseable { f.release() } } }
            return Player(MediaPlayerFactory("--quiet", "--no-video"), muted, resolve)
        }
    }
}
