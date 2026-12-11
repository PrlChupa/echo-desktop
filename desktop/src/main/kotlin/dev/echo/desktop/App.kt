package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Library
import dev.echo.player.data.Playlist
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Wave : Screen
    data object Search : Screen
    data object Mine : Screen
    data object Favorites : Screen
    data object Queue : Screen
    data class PlaylistScreen(val id: String) : Screen
}

/** The whole window: tabs on top, the current screen, the player bar at the bottom. */
@Composable
fun App(library: Library, player: Player, wave: Wave, searchHistory: File? = null) {
    EchoTheme {
        val scope = rememberCoroutineScope()
        val search = remember { SearchState(scope, searchHistory) }
        var screen by remember { mutableStateOf<Screen>(Screen.Wave) }
        /** Where "Назад" leads from the queue. */
        var previousScreen by remember { mutableStateOf<Screen>(Screen.Wave) }
        var dialog by remember { mutableStateOf<Dialog?>(null) }
        var toast by remember { mutableStateOf<String?>(null) }
        val state by player.state.collectAsState()
        val favorites by library.favorites.collectAsState()
        val playlists by library.playlists.collectAsState()
        val stats by library.stats.collectAsState()
        val recent = remember(stats) { recentTracks(stats) }
        val artists = remember(favorites, stats) { topArtists(favorites, stats) }
        val favoriteIds = remember(favorites) { favorites.map { it.id }.toHashSet() }
        val playingId = state.current?.id
        val waveActive by wave.active.collectAsState()
        var waveLoading by remember { mutableStateOf(false) }
        var waveMessage by remember { mutableStateOf<String?>(null) }

        // Every finished or skipped track teaches the library (and the wave, while it plays).
        DisposableEffect(player) {
            player.onLeave = { track, completed, skipped ->
                library.recordListen(track, completed, skipped)
                if (wave.active.value) wave.onListened(track, completed, skipped)
            }
            onDispose { player.onLeave = null }
        }

        /** Plays an ordinary list; that ends the wave. */
        val play: (Track, List<Track>) -> Unit = { track, queue ->
            wave.stop()
            player.play(track, queue)
        }

        fun startWave() {
            if (waveLoading) return
            waveMessage = null
            if (!wave.hasSeeds()) {
                waveMessage = "Добавь пару треков в избранное или послушай что-нибудь — волна подстроится"
                return
            }
            waveLoading = true
            scope.launch {
                wave.start()
                val batch = runCatching { withContext(Dispatchers.IO) { wave.nextBatch() } }.getOrDefault(emptyList())
                waveLoading = false
                if (batch.isEmpty()) {
                    wave.stop()
                    waveMessage = "Не получилось собрать волну. Проверь интернет"
                } else {
                    player.play(batch.first(), batch, source = { wave.nextBatch() })
                }
            }
        }

        fun addTo(playlist: Playlist, tracks: List<Track>) {
            val added = library.addToPlaylist(playlist.id, tracks)
            toast = if (added == 0) "Уже есть в «${playlist.name}»" else "Добавлено в «${playlist.name}»"
        }

        /** Menu of a track row; [playlist] adds "Убрать из плейлиста" when the row is inside one. */
        fun trackMenu(playlist: Playlist?): @Composable ColumnScope.(Track, () -> Unit) -> Unit = { track, close ->
            MenuItem("Играть следующим") {
                close()
                player.playNext(track)
                toast = "Будет следующим"
            }
            MenuItem("В очередь") {
                close()
                player.addToQueue(track)
                toast = "Добавлено в очередь"
            }
            MenuItem(if (track.id in favoriteIds) "Убрать из избранного" else "В избранное") {
                close()
                library.toggleFavorite(track)
            }
            MenuItem("В плейлист…") {
                close()
                dialog = Dialog.AddTo(listOf(track))
            }
            if (playlist != null) {
                MenuItem("Убрать из плейлиста", Ink.Error) {
                    close()
                    library.removeFromPlaylist(playlist.id, track.id)
                }
            }
        }

        val playlistMenu: @Composable ColumnScope.(Playlist, () -> Unit) -> Unit = { playlist, close ->
            MenuItem("Переименовать") { close(); dialog = Dialog.Rename(playlist) }
            MenuItem("Удалить плейлист", Ink.Error) { close(); dialog = Dialog.Delete(playlist) }
        }

        Box(Modifier.fillMaxSize().background(Ink.Background)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tab("Волна", screen == Screen.Wave) { screen = Screen.Wave }
                    Tab("Поиск", screen == Screen.Search) { screen = Screen.Search }
                    Tab("Моё", screen == Screen.Mine || screen == Screen.Favorites || screen is Screen.PlaylistScreen) {
                        screen = Screen.Mine
                    }
                }
                Box(Modifier.weight(1f)) {
                    when (val s = screen) {
                        Screen.Wave -> WaveScreen(
                            status = when {
                                waveLoading -> WaveStatus.Loading
                                !waveActive || !state.endless -> WaveStatus.Idle
                                state.playing || state.loading -> WaveStatus.Playing
                                else -> WaveStatus.Paused
                            },
                            message = waveMessage,
                            onStart = ::startWave,
                            onToggle = player::toggle,
                            recent = recent,
                            artists = artists,
                            onPlayRecent = play,
                        )
                        Screen.Search -> SearchScreen(search, playingId, play, trackMenu(null))
                        Screen.Mine -> MineScreen(
                            favorites = favorites,
                            playlists = playlists,
                            onOpenFavorites = { screen = Screen.Favorites },
                            onOpenPlaylist = { screen = Screen.PlaylistScreen(it.id) },
                            onNewPlaylist = { dialog = Dialog.NewPlaylist() },
                            playlistMenu = playlistMenu,
                        )
                        Screen.Favorites -> CollectionScreen(
                            title = "Избранное",
                            tracks = favorites,
                            playingId = playingId,
                            onBack = { screen = Screen.Mine },
                            onPlay = play,
                            menu = trackMenu(null),
                        )
                        Screen.Queue -> QueueScreen(
                            state = state,
                            player = player,
                            onBack = { screen = previousScreen },
                            onClear = {
                                wave.stop()
                                player.clear()
                            },
                        )
                        is Screen.PlaylistScreen -> {
                            val playlist = playlists.find { it.id == s.id }
                            if (playlist == null) {
                                // Deleted while open.
                                LaunchedEffect(Unit) { screen = Screen.Mine }
                            } else {
                                CollectionScreen(
                                    title = playlist.name,
                                    tracks = playlist.tracks,
                                    playingId = playingId,
                                    onBack = { screen = Screen.Mine },
                                    onPlay = play,
                                    menu = trackMenu(playlist),
                                    headerMenu = { MoreMenu { close -> playlistMenu(playlist, close) } },
                                )
                            }
                        }
                    }
                }
                state.current?.let { current ->
                    PlayerBar(
                        state = state,
                        player = player,
                        isFavorite = current.id in favoriteIds,
                        onToggleFavorite = { library.toggleFavorite(current) },
                        onAddToPlaylist = { dialog = Dialog.AddTo(listOf(current)) },
                        onOpenQueue = {
                            if (screen != Screen.Queue) {
                                previousScreen = screen
                                screen = Screen.Queue
                            }
                        },
                    )
                }
            }

            toast?.let { text ->
                LaunchedEffect(text) {
                    delay(2000)
                    toast = null
                }
                Text(
                    text,
                    color = Ink.Background,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Ink.Text)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }

        when (val d = dialog) {
            null -> Unit
            is Dialog.NewPlaylist -> NameDialog(
                title = "Новый плейлист",
                initial = "",
                confirm = "Создать",
                onConfirm = { name ->
                    library.createPlaylist(name, d.tracks)
                    if (d.tracks.isNotEmpty()) toast = "Плейлист создан"
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
            is Dialog.Rename -> NameDialog(
                title = "Переименовать",
                initial = d.playlist.name,
                confirm = "Сохранить",
                onConfirm = { name ->
                    library.renamePlaylist(d.playlist.id, name)
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
            is Dialog.Delete -> DeleteDialog(
                d.playlist,
                onConfirm = {
                    library.deletePlaylist(d.playlist.id)
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
            is Dialog.AddTo -> AddToPlaylistDialog(
                playlists = playlists,
                onPick = { playlist ->
                    addTo(playlist, d.tracks)
                    dialog = null
                },
                onNew = { dialog = Dialog.NewPlaylist(d.tracks) },
                onDismiss = { dialog = null },
            )
        }
    }
}

@Composable
private fun Tab(text: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(
            text,
            color = if (selected) Ink.Text else Ink.Muted,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
