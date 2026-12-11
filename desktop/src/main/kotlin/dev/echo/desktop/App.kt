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
import kotlinx.coroutines.delay

sealed interface Screen {
    data object Search : Screen
    data object Mine : Screen
    data object Favorites : Screen
    data class PlaylistScreen(val id: String) : Screen
}

/** The whole window: tabs on top, the current screen, the player bar at the bottom. */
@Composable
fun App(library: Library, player: Player) {
    EchoTheme {
        val scope = rememberCoroutineScope()
        val search = remember { SearchState(scope) }
        var screen by remember { mutableStateOf<Screen>(Screen.Search) }
        var dialog by remember { mutableStateOf<Dialog?>(null) }
        var toast by remember { mutableStateOf<String?>(null) }
        val state by player.state.collectAsState()
        val favorites by library.favorites.collectAsState()
        val playlists by library.playlists.collectAsState()
        val favoriteIds = remember(favorites) { favorites.map { it.id }.toHashSet() }
        val playingId = state.current?.id

        fun addTo(playlist: Playlist, tracks: List<Track>) {
            val added = library.addToPlaylist(playlist.id, tracks)
            toast = if (added == 0) "Уже есть в «${playlist.name}»" else "Добавлено в «${playlist.name}»"
        }

        /** Menu of a track row; [playlist] adds "Убрать из плейлиста" when the row is inside one. */
        fun trackMenu(playlist: Playlist?): @Composable ColumnScope.(Track, () -> Unit) -> Unit = { track, close ->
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
                    Tab("Поиск", screen == Screen.Search) { screen = Screen.Search }
                    Tab("Моё", screen != Screen.Search) { screen = Screen.Mine }
                }
                Box(Modifier.weight(1f)) {
                    when (val s = screen) {
                        Screen.Search -> SearchScreen(search, playingId, player::play, trackMenu(null))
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
                            onPlay = player::play,
                            menu = trackMenu(null),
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
                                    onPlay = player::play,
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
