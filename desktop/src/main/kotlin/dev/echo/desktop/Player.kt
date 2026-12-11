package dev.echo.desktop

import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
) {
    val current: Track? get() = queue.getOrNull(index)
}

/** Plays YouTube audio through libVLC. Needs VLC 3 (64-bit) installed. */
class Player private constructor(private val factory: MediaPlayerFactory, private val muted: Boolean) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val player: MediaPlayer = factory.mediaPlayers().newMediaPlayer()
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private var loadJob: Job? = null
    /** Track already retried after an error, so a broken one doesn't loop forever. */
    @Volatile private var retriedId: String? = null

    init {
        player.events().addMediaPlayerEventListener(object : MediaPlayerEventAdapter() {
            override fun playing(mediaPlayer: MediaPlayer) {
                if (muted) mediaPlayer.audio().setMute(true)
                retriedId = null
                _state.update { it.copy(playing = true, loading = false, error = null) }
            }

            override fun paused(mediaPlayer: MediaPlayer) = _state.update { it.copy(playing = false) }

            override fun timeChanged(mediaPlayer: MediaPlayer, newTime: Long) =
                _state.update { it.copy(positionMs = newTime) }

            override fun lengthChanged(mediaPlayer: MediaPlayer, newLength: Long) =
                _state.update { it.copy(lengthMs = newLength) }

            // libVLC forbids calling the player from its own callback thread, hence submit().
            override fun finished(mediaPlayer: MediaPlayer) = mediaPlayer.submit { next() }

            // Now and then VLC can't open a stream URL; a fresh one usually works.
            override fun error(mediaPlayer: MediaPlayer) {
                val s = _state.value
                val track = s.current ?: return
                YouTube.invalidate(track.id)
                if (retriedId != track.id) {
                    retriedId = track.id
                    playAt(s.queue, s.index)
                } else {
                    _state.update { it.copy(playing = false, loading = false, error = "Не удалось воспроизвести трек") }
                }
            }
        })
    }

    fun play(track: Track, queue: List<Track>) {
        val list = queue.ifEmpty { listOf(track) }
        playAt(list, list.indexOfFirst { it.id == track.id }.coerceAtLeast(0))
    }

    private fun playAt(queue: List<Track>, index: Int) {
        val track = queue.getOrNull(index) ?: return
        _state.value = PlayerState(queue = queue, index = index, loading = true, lengthMs = track.durationSec * 1000)
        loadJob?.cancel()
        loadJob = scope.launch {
            val url = runCatching { YouTube.audioUrl(track.id) }.getOrElse { e ->
                _state.update { it.copy(loading = false, error = "Ошибка: ${e.message}") }
                return@launch
            }
            player.media().play(url, ":http-user-agent=${OkHttpDownloader.USER_AGENT}", ":no-video")
        }
    }

    fun toggle() {
        val s = _state.value
        when {
            s.current == null -> Unit
            s.playing -> player.controls().pause()
            player.status().length() > 0 -> player.controls().play()
            else -> playAt(s.queue, s.index)
        }
    }

    fun next() {
        val s = _state.value
        if (s.index + 1 < s.queue.size) playAt(s.queue, s.index + 1) else player.controls().stop()
    }

    fun previous() {
        val s = _state.value
        if (s.positionMs > 3000 || s.index == 0) seek(0) else playAt(s.queue, s.index - 1)
    }

    fun seek(ms: Long) {
        player.controls().setTime(ms)
        _state.update { it.copy(positionMs = ms) }
    }

    fun release() {
        player.release()
        factory.release()
    }

    companion object {
        /** Null when libVLC was not found on this computer. [muted] is for tests. */
        fun create(muted: Boolean = false): Player? {
            if (!NativeDiscovery().discover()) return null
            return Player(MediaPlayerFactory("--quiet", "--no-video"), muted)
        }
    }
}
