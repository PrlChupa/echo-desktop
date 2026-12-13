package dev.echo.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import dev.echo.player.data.Library
import dev.echo.player.data.Playlist
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The window's keys, seen before anything focused gets them (see [keyAction]): so a space
 * typed into search stays text, and a space never presses the button clicked last.
 */
class Shortcuts {
    var handle: (KeyEvent) -> Boolean = { false }
}

/** The next track's levels are read this long after a track starts, so its start comes first. */
private const val LEVELS_AHEAD_DELAY_MS = 8_000L

sealed interface Screen {
    data object Wave : Screen
    data object Search : Screen
    data object Mine : Screen
    data object Favorites : Screen
    data object Settings : Screen
    data class PlaylistScreen(val id: String) : Screen
}

/**
 * The whole window: the sidebar, the page, and over them the glass player bar,
 * the queue panel and the full-screen player.
 */
@Composable
fun App(
    library: Library,
    player: Player,
    wave: Wave,
    searchHistory: File? = null,
    shortcuts: Shortcuts? = null,
    showWaveHint: Boolean = true,
    cloud: dev.echo.player.sync.CloudSync? = null,
    login: Login? = null,
) {
    EchoTheme {
        val scope = rememberCoroutineScope()
        val search = remember { SearchState(scope, searchHistory) }
        var screen by remember { mutableStateOf<Screen>(Screen.Wave) }
        var queueOpen by remember { mutableStateOf(false) }
        val sheet = rememberPlayerSheetState()
        // Light graphics: no blur at all, so nothing needs to be recorded for it either.
        val hazeState = rememberHazeState()
        val haze = hazeState.takeUnless { Graphics.lite }
        val scrub = remember { ScrubState() }
        var dialog by remember { mutableStateOf<Dialog?>(null) }
        var toast by remember { mutableStateOf<String?>(null) }
        val state by player.state.collectAsState()
        val favorites by library.favorites.collectAsState()
        val playlists by library.playlists.collectAsState()
        val stats by library.stats.collectAsState()
        val recent = remember(stats) { recentTracks(stats) }
        val favoriteIds = remember(favorites) { favorites.map { it.id }.toHashSet() }
        val playingId = state.current?.id
        // The equalizer's levels of the track playing now; the next one is read ahead of time.
        var levels by remember { mutableStateOf<Pair<String, Levels>?>(null) }
        val nextId = state.queue.getOrNull(state.index + 1)?.id
        LaunchedEffect(playingId) {
            val id = playingId ?: return@LaunchedEffect
            withContext(Dispatchers.IO) { player.levels(id) }?.let { levels = id to it }
        }
        LaunchedEffect(playingId, nextId) {
            val id = nextId ?: return@LaunchedEffect
            delay(LEVELS_AHEAD_DELAY_MS)
            withContext(Dispatchers.IO) { player.levels(id) }
        }
        val waveActive by wave.active.collectAsState()
        var waveLoading by remember { mutableStateOf(false) }
        var waveMessage by remember { mutableStateOf<String?>(null) }

        DisposableEffect(shortcuts) {
            shortcuts?.handle = handle@{ event ->
                if (event.type != KeyEventType.KeyDown) return@handle false
                fun volume(step: Int) {
                    player.setVolume(player.state.value.volume + step)
                    scrub.showVolume(player.state.value.volume)
                }
                when (keyAction(event.key, event.isCtrlPressed, TextInput.active)) {
                    // Taken even with nothing playing, so a focused button never gets the space.
                    KeyAction.Toggle -> { if (player.state.value.current != null) player.toggle(); true }
                    KeyAction.Next -> { player.next(); true }
                    KeyAction.Previous -> { player.previous(); true }
                    KeyAction.Louder -> { volume(5); true }
                    KeyAction.Quieter -> { volume(-5); true }
                    KeyAction.Back -> when {
                        sheet.isOpen -> { sheet.close(); true }
                        queueOpen -> { queueOpen = false; true }
                        else -> false
                    }
                    null -> false
                }
            }
            onDispose { shortcuts?.handle = { false } }
        }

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
                waveMessage = S.waveNeedsHistory
                return
            }
            waveLoading = true
            scope.launch {
                wave.start()
                val batch = runCatching { withContext(Dispatchers.IO) { wave.nextBatch() } }.getOrDefault(emptyList())
                waveLoading = false
                if (batch.isEmpty()) {
                    wave.stop()
                    waveMessage = S.waveFailed
                } else {
                    player.play(batch.first(), batch, source = { wave.nextBatch() })
                }
            }
        }

        fun addTo(playlist: Playlist, tracks: List<Track>) {
            val added = library.addToPlaylist(playlist.id, tracks)
            toast = if (added == 0) S.alreadyIn(playlist.name) else S.addedTo(playlist.name)
        }

        /** Menu of a track row; [playlist] adds "Убрать из плейлиста" when the row is inside one. */
        fun trackMenu(playlist: Playlist?): @Composable ColumnScope.(Track, () -> Unit) -> Unit = { track, close ->
            MenuItem(S.playNext) {
                close()
                player.playNext(track)
                toast = S.willPlayNext
            }
            MenuItem(S.addToQueue) {
                close()
                player.addToQueue(track)
                toast = S.addedToQueue
            }
            MenuItem(if (track.id in favoriteIds) S.removeFavorite else S.addFavorite) {
                close()
                library.toggleFavorite(track)
            }
            MenuItem(S.addToPlaylistMenu) {
                close()
                dialog = Dialog.AddTo(listOf(track))
            }
            if (playlist != null) {
                MenuItem(S.removeFromPlaylist, Ink.Error) {
                    close()
                    library.removeFromPlaylist(playlist.id, track.id)
                }
            }
        }

        val playlistMenu: @Composable ColumnScope.(Playlist, () -> Unit) -> Unit = { playlist, close ->
            MenuItem(S.rename) { close(); dialog = Dialog.Rename(playlist) }
            MenuItem(S.deletePlaylist, Ink.Error) { close(); dialog = Dialog.Delete(playlist) }
        }

        val bottomInset = if (state.current != null) PlayerBarHeight else 0.dp
        val soundOn = state.playing

        VolumeAutoHide(scrub)

        CompositionLocalProvider(LocalHaze provides haze, LocalScrub provides scrub) {
            Box(Modifier.fillMaxSize().background(Ink.Background)) {
                Row(Modifier.fillMaxSize().scrubFocus().then(if (haze != null) Modifier.hazeSource(haze) else Modifier)) {
                    Sidebar(
                        selected = when (screen) {
                            Screen.Wave -> Screen.Wave
                            Screen.Search -> Screen.Search
                            Screen.Settings -> Screen.Settings
                            else -> Screen.Mine
                        },
                        onSelect = { screen = it },
                        bottomInset = bottomInset,
                        soundOn = soundOn,
                    )
                    AnimatedContent(
                        targetState = screen,
                        transitionSpec = {
                            (fadeIn(Motion.smooth()) + slideInVertically(Motion.smooth()) { 24 }) togetherWith
                                fadeOut(Motion.quick())
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        label = "screen",
                    ) { s ->
                        when (s) {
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
                                onPlayRecent = play,
                                bottomInset = bottomInset,
                                sounding = state.playing,
                                positionMs = state.positionMs,
                                levels = levels?.takeIf { it.first == playingId }?.second,
                                showHint = showWaveHint,
                            )
                            Screen.Settings -> SettingsScreen(bottomInset, player, cloud, login)
                            Screen.Search -> SearchScreen(search, playingId, play, trackMenu(null), soundOn, bottomInset)
                            Screen.Mine -> MineScreen(
                                favorites = favorites,
                                playlists = playlists,
                                onOpenFavorites = { screen = Screen.Favorites },
                                onOpenPlaylist = { screen = Screen.PlaylistScreen(it.id) },
                                onNewPlaylist = { dialog = Dialog.NewPlaylist() },
                                playlistMenu = playlistMenu,
                                bottomInset = bottomInset,
                            )
                            Screen.Favorites -> CollectionScreen(
                                title = S.favorites,
                                tracks = favorites,
                                playingId = playingId,
                                soundOn = soundOn,
                                onBack = { screen = Screen.Mine },
                                onPlay = play,
                                menu = trackMenu(null),
                                emptyIcon = AppIcons.Heart,
                                bottomInset = bottomInset,
                                onMove = library::moveFavorite,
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
                                        soundOn = soundOn,
                                        onBack = { screen = Screen.Mine },
                                        onPlay = play,
                                        menu = trackMenu(playlist),
                                        headerMenu = { close -> playlistMenu(playlist, close) },
                                        bottomInset = bottomInset,
                                        onMove = { from, to -> library.moveInPlaylist(playlist.id, from, to) },
                                    )
                                }
                            }
                        }
                    }
                }

                state.current?.let { current ->
                    PlayerBar(
                        state = state,
                        player = player,
                        isFavorite = current.id in favoriteIds,
                        queueOpen = queueOpen,
                        onToggleFavorite = { library.toggleFavorite(current) },
                        onAddToPlaylist = { dialog = Dialog.AddTo(listOf(current)) },
                        onOpenQueue = { queueOpen = !queueOpen },
                        onOpenPlayer = { sheet.open() },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }

                // The queue slides in from the edge it lives at and leaves the same way.
                AnimatedVisibility(
                    queueOpen,
                    modifier = Modifier.align(Alignment.TopEnd),
                    enter = slideInHorizontally(Motion.sheet()) { it } + fadeIn(Motion.quick()),
                    exit = slideOutHorizontally(Motion.smooth()) { it } + fadeOut(Motion.quick()),
                ) {
                    QueuePanel(
                        state = state,
                        player = player,
                        bottomInset = bottomInset,
                        onClose = { queueOpen = false },
                        onClear = {
                            wave.stop()
                            player.clear()
                        },
                    )
                }

                // The large time while scrubbing from the bar, over the blurred page (the full
                // player shows its own over the cover).
                if (!sheet.visible) ScrubReadout(Modifier.fillMaxSize().padding(bottom = bottomInset))

                if (sheet.visible && state.current != null) {
                    FullPlayer(
                        state = state,
                        player = player,
                        sheet = sheet,
                        isFavorite = state.current?.id in favoriteIds,
                        onToggleFavorite = { state.current?.let(library::toggleFavorite) },
                        onAddToPlaylist = { state.current?.let { dialog = Dialog.AddTo(listOf(it)) } },
                        onOpenQueue = {
                            sheet.close()
                            queueOpen = true
                        },
                    )
                }

                Toast(toast, Modifier.align(Alignment.TopCenter))
            }
        }
        toast?.let { text ->
            LaunchedEffect(text) {
                delay(2000)
                toast = null
            }
        }

        // Dialogs float over the page as glass: they blur what the window shows.
        CompositionLocalProvider(LocalHaze provides haze) {
            when (val d = dialog) {
                null -> Unit
                is Dialog.NewPlaylist -> NameDialog(
                    title = S.newPlaylist,
                    initial = "",
                    confirm = S.create,
                    onConfirm = { name ->
                        library.createPlaylist(name, d.tracks)
                        if (d.tracks.isNotEmpty()) toast = S.playlistCreated
                        dialog = null
                    },
                    onDismiss = { dialog = null },
                )
                is Dialog.Rename -> NameDialog(
                    title = S.rename,
                    initial = d.playlist.name,
                    confirm = S.save,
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
}

/** Wordmark (its bars move while music plays) and the three places. The selection is a quiet surface step, not a color. */
@Composable
private fun Sidebar(selected: Screen, onSelect: (Screen) -> Unit, bottomInset: androidx.compose.ui.unit.Dp, soundOn: Boolean) {
    Column(
        Modifier
            .width(232.dp)
            .fillMaxHeight()
            .background(Ink.Raised)
            .padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = bottomInset + 16.dp),
    ) {
        Row(Modifier.padding(start = 12.dp, bottom = 28.dp), verticalAlignment = Alignment.CenterVertically) {
            LevelMeter(playing = soundOn, color = Ink.Text)
            Spacer(Modifier.width(10.dp))
            Text("Echo", style = MaterialTheme.typography.titleLarge, color = Ink.Text)
        }
        NavItem(S.navWave, AppIcons.Wave, selected == Screen.Wave) { onSelect(Screen.Wave) }
        NavItem(S.navSearch, AppIcons.Search, selected == Screen.Search) { onSelect(Screen.Search) }
        NavItem(S.navMine, AppIcons.Library, selected == Screen.Mine) { onSelect(Screen.Mine) }
        Spacer(Modifier.weight(1f))
        NavItem(S.settings, selected = selected == Screen.Settings, tag = "nav-settings", onClick = { onSelect(Screen.Settings) }) { tint, hovered ->
            FadersIcon(tint, active = hovered || selected == Screen.Settings)
        }
    }
}

@Composable
private fun NavItem(text: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) =
    NavItem(text, selected, onClick = onClick) { tint, _ -> Icon(icon, null, Modifier.size(18.dp), tint = tint) }

@Composable
private fun NavItem(
    text: String,
    selected: Boolean,
    tag: String? = null,
    onClick: () -> Unit,
    icon: @Composable (tint: Color, hovered: Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered = source.hovered()
    val background by animateColorAsState(
        when {
            selected -> Ink.SurfaceHigh
            hovered -> Ink.Hover
            else -> Color.Transparent
        },
        Motion.quick(),
        label = "nav",
    )
    val content by animateColorAsState(if (selected) Ink.Text else Ink.Muted, Motion.quick(), label = "navText")
    Row(
        Modifier
            .padding(vertical = 2.dp)
            .fillMaxWidth()
            .height(36.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .tappable(pressed = 0.98f, source = source, onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon(content, hovered)
        Spacer(Modifier.width(12.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = content,
        )
    }
}

/** A capsule that drops in from the top edge and rises back out. */
@Composable
private fun Toast(text: String?, modifier: Modifier) {
    var last by remember { mutableStateOf("") }
    if (text != null) last = text
    AnimatedVisibility(
        text != null,
        modifier = modifier.padding(top = 16.dp),
        enter = slideInVertically(Motion.lively()) { -it * 2 } + fadeIn(Motion.quick()),
        exit = slideOutVertically(Motion.smooth()) { -it * 2 } + fadeOut(Motion.quick()),
    ) {
        Text(
            last,
            style = MaterialTheme.typography.titleSmall,
            color = Ink.Text,
            modifier = Modifier
                .shadow(16.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                .glass(CircleShape)
                .padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}
