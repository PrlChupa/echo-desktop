package dev.echo.desktop

import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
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
    /** Does an action from any source (the window's keys, global hotkeys); true if it was taken. */
    var perform: (KeyAction) -> Boolean = { false }
}

/** The next track's levels are read this long after a track starts, so its start comes first. */
private const val LEVELS_AHEAD_DELAY_MS = 8_000L

sealed interface Screen {
    data object Wave : Screen
    data object Search : Screen
    data object Favorites : Screen
    data object Settings : Screen
    data class PlaylistScreen(val id: String) : Screen
    /** Your profile: avatar, name (see Profile.kt). */
    data object Profile : Screen
    /** One of "Your mixes", by its place in the row (see Mixes.kt). */
    data class Mix(val index: Int) : Screen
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
        val waveFrom by wave.from.collectAsState()
        var waveLoading by remember { mutableStateOf(false) }
        var waveMessage by remember { mutableStateOf<String?>(null) }

        DisposableEffect(shortcuts) {
            fun volume(step: Int) {
                player.setVolume(player.state.value.volume + step)
                scrub.showVolume(player.state.value.volume)
            }
            // The one place an action is done, whichever key asked for it.
            val perform: (KeyAction) -> Boolean = { action ->
                when (action) {
                    // Taken even with nothing playing, so a focused button never gets the space.
                    KeyAction.Toggle -> { if (player.state.value.current != null) player.toggle(); true }
                    KeyAction.Next -> { player.next(); true }
                    KeyAction.Previous -> { player.previous(); true }
                    KeyAction.Louder -> { volume(5); true }
                    KeyAction.Quieter -> { volume(-5); true }
                    KeyAction.Like -> { player.state.value.current?.let(library::toggleFavorite); true }
                    KeyAction.Back -> when {
                        sheet.isOpen -> { sheet.close(); true }
                        queueOpen -> { queueOpen = false; true }
                        else -> false
                    }
                }
            }
            shortcuts?.perform = perform
            shortcuts?.handle = handle@{ event ->
                // A new global hotkey is being picked in settings: every key is for it.
                if (event.type != KeyEventType.KeyDown || GlobalKeys.capturing) return@handle false
                keyAction(event.key, event.isCtrlPressed, TextInput.active)?.let(perform) ?: false
            }
            onDispose {
                shortcuts?.handle = { false }
                shortcuts?.perform = { false }
            }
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
                val fetched = runCatching { withContext(Dispatchers.IO) { wave.nextBatch() } }
                val batch = fetched.getOrDefault(emptyList())
                waveLoading = false
                if (batch.isEmpty()) {
                    wave.stop()
                    // Don't send someone to check a connection that works when YouTube is the one saying no.
                    waveMessage = if (fetched.exceptionOrNull() is ReCaptchaException) S.youtubeLimited else S.waveFailed
                } else {
                    player.play(batch.first(), batch, source = { wave.nextBatch() })
                }
            }
        }

        /** "Волна по треку": [track] now, then an endless run of music like it. */
        fun startTrackWave(track: Track) {
            waveMessage = null
            wave.start(from = track)
            var first = true
            player.play(track, listOf(track), source = {
                val fetched = runCatching { wave.nextBatch() }
                // The track plays already; if nothing like it comes, say why, as "Моя волна" would.
                if (first) {
                    first = false
                    if (fetched.getOrNull().isNullOrEmpty()) {
                        toast = if (fetched.exceptionOrNull() is ReCaptchaException) S.youtubeLimited else S.waveFailed
                    }
                }
                fetched.getOrThrow()
            })
            // Ask for what comes next right away, while the track itself is still being found.
            player.loadMore()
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
            MenuItem(S.waveFromTrack, tag = "menu-track-wave") {
                close()
                startTrackWave(track)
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

        // "Back" from favorites, a playlist or a mix: to the page you came from.
        var backTo by remember { mutableStateOf<Screen>(Screen.Wave) }
        LaunchedEffect(screen) {
            if (screen != Screen.Favorites && screen !is Screen.PlaylistScreen && screen !is Screen.Mix) backTo = screen
        }

        val bottomInset = if (state.current != null) PlayerBarHeight else 0.dp
        val soundOn = state.playing

        VolumeAutoHide(scrub)

        CompositionLocalProvider(LocalHaze provides haze, LocalScrub provides scrub) {
            Box(Modifier.fillMaxSize().background(Ink.Background)) {
                // Your own picture behind the app, if you chose one (see Backdrop.kt).
                Backdrop()
                Row(Modifier.fillMaxSize().scrubFocus().then(if (haze != null) Modifier.hazeSource(haze) else Modifier)) {
                    Sidebar(
                        screen = screen,
                        onSelect = { screen = it },
                        favorites = favorites,
                        playlists = playlists,
                        onNewPlaylist = { dialog = Dialog.NewPlaylist() },
                        bottomInset = bottomInset,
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
                                    // A track's wave isn't "Моя волна": the card offers to start that.
                                    !waveActive || !state.endless || waveFrom != null -> WaveStatus.Idle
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
                                mixes = { MixesRow(library, onOpen = { screen = Screen.Mix(it) }) },
                            )
                            Screen.Settings -> SettingsScreen(bottomInset, player)
                            Screen.Profile -> ProfileScreen(library, bottomInset, cloud, login)
                            is Screen.Mix -> MixScreen(
                                index = s.index,
                                library = library,
                                playingId = playingId,
                                soundOn = soundOn,
                                onBack = { screen = backTo },
                                onPlay = play,
                                menu = trackMenu(null),
                                bottomInset = bottomInset,
                            )
                            Screen.Search -> SearchScreen(search, playingId, play, trackMenu(null), soundOn, bottomInset)
                            Screen.Favorites -> CollectionScreen(
                                title = S.favorites,
                                tracks = favorites,
                                playingId = playingId,
                                soundOn = soundOn,
                                onBack = { screen = backTo },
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
                                    LaunchedEffect(Unit) { screen = backTo }
                                } else {
                                    CollectionScreen(
                                        title = playlist.name,
                                        tracks = playlist.tracks,
                                        playingId = playingId,
                                        soundOn = soundOn,
                                        onBack = { screen = backTo },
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
                        waveFrom = waveFrom.takeIf { waveActive },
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
                        waveFrom = waveFrom.takeIf { waveActive },
                        onWave = ::startTrackWave,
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
                        waveFrom = waveFrom.takeIf { waveActive },
                    )
                }

                UpdateNotice(Modifier.align(Alignment.TopCenter))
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
                        // A Spotify or Yandex link pasted as the name: they meant to import it.
                        if (d.tracks.isEmpty() && ImportLink.parse(name) != null) {
                            dialog = Dialog.Import(name)
                        } else {
                            library.createPlaylist(name, d.tracks)
                            if (d.tracks.isNotEmpty()) toast = S.playlistCreated
                            dialog = null
                        }
                    },
                    onDismiss = { dialog = null },
                    extra = if (d.tracks.isEmpty()) ({ ImportLinkRow { dialog = Dialog.Import() } }) else null,
                )
                is Dialog.Import -> ImportDialog(
                    initialLink = d.link,
                    load = { link -> ImportSources.load(link, http) },
                    search = { query -> dev.echo.player.data.YouTube.search(query).tracks },
                    onCreate = { name, tracks -> library.createPlaylist(name, tracks) },
                    onOpen = { id ->
                        dialog = null
                        screen = Screen.PlaylistScreen(id)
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

/**
 * A narrow rail, the way chat apps keep their servers: the three places as icons, then your favorites and playlists as small covers, one click away.
 * Names show beside the pointer. The selection is a short bar on the edge and a surface step.
 */
@Composable
private fun Sidebar(
    screen: Screen,
    onSelect: (Screen) -> Unit,
    favorites: List<Track>,
    playlists: List<Playlist>,
    onNewPlaylist: () -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp,
) {
    val place = when (screen) {
        Screen.Wave, Screen.Search, Screen.Settings, Screen.Profile -> screen
        else -> null
    }
    Column(
        Modifier
            .width(RailWidth)
            .fillMaxHeight()
            .background(if (BackdropImage.showing) Ink.Raised.copy(alpha = 0.55f) else Ink.Raised)
            .padding(top = 20.dp, bottom = bottomInset + 14.dp)
            .testTag("rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RailIcon(S.navWave, AppIcons.Wave, place == Screen.Wave, "nav-wave") { onSelect(Screen.Wave) }
        RailIcon(S.navSearch, AppIcons.Search, place == Screen.Search, "nav-search") { onSelect(Screen.Search) }
        RailItem(S.settings, place == Screen.Settings, "nav-settings", onClick = { onSelect(Screen.Settings) }) { hovered ->
            Box {
                IconWell(place == Screen.Settings, hovered) { tint -> FadersIcon(tint, active = hovered || place == Screen.Settings) }
                // A new version is out (see UpdatesUi.kt).
                if (updateDot()) UpdateBadge(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp))
            }
        }
        Box(Modifier.padding(vertical = 10.dp).width(28.dp).height(1.dp).background(Ink.Hairline))
        val shelf = androidx.compose.foundation.rememberScrollState()
        Column(
            Modifier.weight(1f).fillMaxWidth().smoothWheel(shelf).verticalScroll(shelf),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            RailItem(S.favorites, screen == Screen.Favorites, "rail-favorites", onClick = { onSelect(Screen.Favorites) }) { hovered ->
                FavoritesTile(screen == Screen.Favorites || hovered)
            }
            for (playlist in playlists) {
                RailItem(
                    playlist.name,
                    (screen as? Screen.PlaylistScreen)?.id == playlist.id,
                    "rail-playlist",
                    onClick = { onSelect(Screen.PlaylistScreen(playlist.id)) },
                ) { Collage(playlist.tracks, RailButton, 12.dp) }
            }
            RailIcon(S.newPlaylist, AppIcons.Add, false, "rail-new", onClick = onNewPlaylist)
        }
        // You, at the foot of the rail: the avatar opens the profile.
        RailItem(S.profile, screen == Screen.Profile, "nav-profile", onClick = { onSelect(Screen.Profile) }) { hovered ->
            ProfileAvatar(RailButton, hovered)
        }
    }
}

/** Favorites as their own mark, not a playlist: a heart on a soft tile that lifts under the pointer. */
@Composable
private fun FavoritesTile(lit: Boolean) {
    val top by animateColorAsState(if (lit) Ink.Text.copy(alpha = 0.22f) else Ink.Text.copy(alpha = 0.14f), Motion.quick(), label = "favTop")
    Box(
        Modifier
            .size(RailButton)
            .clip(RoundedCornerShape(12.dp))
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(top, Ink.Text.copy(alpha = 0.05f)))),
        contentAlignment = Alignment.Center,
    ) { Icon(AppIcons.Heart, null, Modifier.size(20.dp), tint = Ink.Text) }
}

private val RailWidth = 72.dp
private val RailButton = 44.dp

/** One of the places, drawn as an icon in a soft square. */
@Composable
private fun RailIcon(name: String, icon: ImageVector, selected: Boolean, tag: String, onClick: () -> Unit) =
    RailItem(name, selected, tag, onClick) { hovered ->
        IconWell(selected, hovered) { tint -> Icon(icon, null, Modifier.size(20.dp), tint = tint) }
    }

@Composable
private fun IconWell(selected: Boolean, hovered: Boolean, icon: @Composable (Color) -> Unit) {
    val background by animateColorAsState(
        when {
            selected -> Ink.SurfaceHigh
            hovered -> Ink.Hover
            else -> Color.Transparent
        },
        Motion.quick(),
        label = "rail",
    )
    val tint by animateColorAsState(if (selected || hovered) Ink.Text else Ink.Muted, Motion.quick(), label = "railTint")
    Box(
        Modifier.size(RailButton).clip(RoundedCornerShape(12.dp)).background(background),
        contentAlignment = Alignment.Center,
    ) { icon(tint) }
}

/**
 * A rail slot: the edge bar (a dot under the pointer, a tall bar when selected), the content
 * in the middle, and the name in a small glass label beside it while the pointer rests there.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RailItem(
    name: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
    content: @Composable (hovered: Boolean) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered = source.hovered()
    val bar by androidx.compose.animation.core.animateDpAsState(
        when {
            selected -> 24.dp
            hovered -> 8.dp
            else -> 0.dp
        },
        Motion.smooth(),
        label = "railBar",
    )
    androidx.compose.foundation.TooltipArea(
        tooltip = { RailLabel(name) },
        delayMillis = 350,
        tooltipPlacement = androidx.compose.foundation.TooltipPlacement.ComponentRect(
            anchor = Alignment.CenterEnd,
            alignment = Alignment.CenterEnd,
            offset = androidx.compose.ui.unit.DpOffset((-6).dp, 0.dp),
        ),
    ) {
        Box(Modifier.fillMaxWidth().height(RailButton + 8.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(4.dp)
                    .height(bar)
                    .clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
                    .background(Ink.Text),
            )
            Box(
                Modifier
                    .size(RailButton)
                    .testTag(tag)
                    .semantics { contentDescription = name }
                    .tappable(pressed = 0.94f, source = source, onClick = onClick),
                contentAlignment = Alignment.Center,
            ) { content(hovered) }
        }
    }
}

@Composable
private fun RailLabel(name: String) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier
            .padding(8.dp)
            .shadow(12.dp, shape)
            .clip(shape)
            .background(Ink.SurfaceHigh)
            .border(0.75.dp, Ink.Hairline, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Ink.Text, maxLines = 1)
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
