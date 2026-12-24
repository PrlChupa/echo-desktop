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
import androidx.compose.runtime.derivedStateOf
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
class Shortcuts {
    var handle: (KeyEvent) -> Boolean = { false }
    var perform: (KeyAction) -> Boolean = { false }
}

private const val LEVELS_AHEAD_DELAY_MS = 8_000L
sealed interface Screen {
    /** Opened from another page, with a way back to it. */
    val nested: Boolean get() = this is Artist || this is Album || this is Recap || this is SettingsPart

    data object Wave : Screen
    data object Search : Screen
    data object Favorites : Screen
    data object Settings : Screen
    data class PlaylistScreen(val id: String) : Screen
    data object Profile : Screen
    data class Mix(val index: Int) : Screen
    data class Artist(val name: String) : Screen
    data class Album(val album: CatalogAlbum, val artist: String) : Screen
    data object Recap : Screen
    data class SettingsPart(val section: SettingsSection) : Screen
}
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
    catalog: Catalog? = null,
    matches: MatchCache = MatchCache(null),
) {
    EchoTheme {
        val scope = rememberCoroutineScope()
        val search = remember { SearchState(scope, searchHistory) }
        val artists = remember {
            Artists(scope, catalog ?: Catalog(http), search = { dev.echo.player.data.YouTube.search(it).tracks }, known = matches)
        }
        /** The album playing while its songs are still being found: those that come later join the queue. */
        var albumPlaying by remember { mutableStateOf<Long?>(null) }
        var screen by remember { mutableStateOf<Screen>(Screen.Wave) }
        // Pages opened from one another (artist → album → another artist): "back" walks the same way out.
        val trail = remember { androidx.compose.runtime.mutableStateListOf<Screen>() }
        fun goBack() {
            screen = trail.removeLastOrNull() ?: Screen.Wave
        }
        var queueOpen by remember { mutableStateOf(false) }
        val sheet = rememberPlayerSheetState()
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
        var levels by remember { mutableStateOf<Pair<String, Levels>?>(null) }
        val nextId = state.queue.getOrNull(state.index + 1)?.id
        val playingMs = (state.current?.durationSec ?: 0) * 1000
        val next = state.queue.getOrNull(state.index + 1)
        LaunchedEffect(playingId) {
            val id = playingId ?: return@LaunchedEffect
            withContext(Dispatchers.IO) { player.levels(id, playingMs) }?.let { levels = id to it }
        }
        LaunchedEffect(playingId, nextId) {
            val id = nextId ?: return@LaunchedEffect
            delay(LEVELS_AHEAD_DELAY_MS)
            withContext(Dispatchers.IO) { player.levels(id, (next?.durationSec ?: 0) * 1000) }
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
            val perform: (KeyAction) -> Boolean = { action ->
                when (action) {
                    KeyAction.Toggle -> { if (player.state.value.current != null) player.toggle(); true }
                    KeyAction.Next -> { player.next(); true }
                    KeyAction.Previous -> { player.previous(); true }
                    KeyAction.Louder -> { volume(5); true }
                    KeyAction.Quieter -> { volume(-5); true }
                    KeyAction.Like -> { player.state.value.current?.let(library::toggleFavorite); true }
                    KeyAction.Back -> when {
                        sheet.isOpen -> { sheet.close(); true }
                        queueOpen -> { queueOpen = false; true }
                        screen.nested -> { goBack(); true }
                        else -> false
                    }
                }
            }
            shortcuts?.perform = perform
            shortcuts?.handle = handle@{ event ->
                if (event.type != KeyEventType.KeyDown || GlobalKeys.capturing) return@handle false
                keyAction(event.key, event.isCtrlPressed, TextInput.active)?.let(perform) ?: false
            }
            onDispose {
                shortcuts?.handle = { false }
                shortcuts?.perform = { false }
            }
        }
        DisposableEffect(player) {
            player.onLeave = { track, completed, skipped ->
                library.recordListen(track, completed, skipped)
                if (wave.active.value) wave.onListened(track, completed, skipped)
            }
            player.onHeard = library::recordHeard
            onDispose {
                player.onLeave = null
                player.onHeard = null
            }
        }
        val play: (Track, List<Track>) -> Unit = { track, queue ->
            wave.stop()
            albumPlaying = null
            player.play(track, queue)
        }
        val albumTracks = albumPlaying?.let { artists.album(it)?.tracks }
        LaunchedEffect(albumPlaying, albumTracks) {
            val tracks = albumTracks ?: return@LaunchedEffect
            val queued = player.state.value.queue.map { it.id }.toHashSet()
            // Another queue plays by now: leave it alone.
            if (tracks.none { it.id in queued }) { albumPlaying = null; return@LaunchedEffect }
            tracks.filter { it.id !in queued }.forEach(player::addToQueue)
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
                val number = wave.start()
                val fetched = runCatching { withContext(Dispatchers.IO) { wave.nextBatch() } }
                val batch = fetched.getOrDefault(emptyList())
                waveLoading = false
                // Something else was picked while it loaded: that stays, and nothing went wrong.
                if (!wave.isCurrent(number)) return@launch
                if (batch.isEmpty()) {
                    wave.stop()
                    waveMessage = if (fetched.exceptionOrNull() is ReCaptchaException) S.youtubeLimited else S.waveFailed
                } else {
                    player.play(batch.first(), batch, source = { wave.nextBatch() })
                }
            }
        }
        fun startTrackWave(track: Track) {
            waveMessage = null
            val number = wave.start(from = track)
            var first = true
            player.play(track, listOf(track), source = {
                val fetched = runCatching { wave.nextBatch() }
                if (first) {
                    first = false
                    if (fetched.getOrNull().isNullOrEmpty() && wave.isCurrent(number)) {
                        toast = if (fetched.exceptionOrNull() is ReCaptchaException) S.youtubeLimited else S.waveFailed
                    }
                }
                fetched.getOrThrow()
            })
            player.loadMore()
        }

        fun addTo(playlist: Playlist, tracks: List<Track>) {
            val added = library.addToPlaylist(playlist.id, tracks)
            toast = if (added == 0) S.alreadyIn(playlist.name) else S.addedTo(playlist.name)
        }

        // The menu is made before the page it leads to is known.
        var openArtistNow: (String) -> Unit = {}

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
            if (track.artist.isNotBlank()) MenuItem(S.goToArtist, tag = "menu-artist") {
                close()
                openArtistNow(artistToOpen(track))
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
        var backTo by remember { mutableStateOf<Screen>(Screen.Wave) }
        LaunchedEffect(screen) {
            if (screen != Screen.Favorites && screen !is Screen.PlaylistScreen && screen !is Screen.Mix && !screen.nested) backTo = screen
            if (!screen.nested) trail.clear()
        }
        fun openNested(next: Screen) {
            if (screen == next) return
            trail += screen
            screen = next
        }
        fun openArtist(name: String) {
            if (name.isBlank()) return
            sheet.close()
            queueOpen = false
            openNested(Screen.Artist(name))
        }
        openArtistNow = ::openArtist

        val bottomInset = if (state.current != null) PlayerBarHeight else 0.dp
        val soundOn = state.playing

        VolumeAutoHide(scrub)

        // What the player bar blurs. Light graphics have no blur, so nothing is recorded for it.
        val page = rememberHazeState()
        val frost = page.takeUnless { Graphics.lite }

        CompositionLocalProvider(LocalScrub provides scrub) {
            Box(Modifier.fillMaxSize().background(Ink.Background)) {
                SceneClock()
                val covered by remember(sheet) { derivedStateOf { sheet.visible && sheet.offset.value <= 0f } }
                Backdrop(frost, covered)
                Row(Modifier.fillMaxSize().scrubFocus().then(if (frost != null) Modifier.hazeSource(frost) else Modifier)) {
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
                            Screen.Settings -> SettingsScreen(bottomInset, onOpen = { openNested(Screen.SettingsPart(it)) })
                            is Screen.SettingsPart -> SettingsSectionScreen(s.section, state, player, onBack = ::goBack, bottomInset = bottomInset)
                            Screen.Profile -> ProfileScreen(
                                library, bottomInset, cloud, login,
                                onRecap = { openNested(Screen.Recap) },
                                onArtist = ::openArtist,
                            )
                            Screen.Recap -> RecapScreen(
                                library, playingId, soundOn,
                                onBack = ::goBack,
                                onPlay = play,
                                onArtist = ::openArtist,
                                menu = trackMenu(null),
                                bottomInset = bottomInset,
                            )
                            is Screen.Artist -> ArtistScreen(
                                s.name, artists, playingId, soundOn,
                                onBack = ::goBack,
                                onPlay = play,
                                onAlbum = { openNested(Screen.Album(it, artists.page(s.name)?.name ?: s.name)) },
                                menu = trackMenu(null),
                                bottomInset = bottomInset,
                            )
                            is Screen.Album -> AlbumScreen(
                                s.album, s.artist, artists, playingId, soundOn,
                                onBack = ::goBack,
                                onPlay = { track, queue ->
                                    play(track, queue)
                                    albumPlaying = s.album.id
                                },
                                menu = trackMenu(null),
                                bottomInset = bottomInset,
                            )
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
                        frost = frost,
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
                        onOpenArtist = { openArtist(artistToOpen(current)) },
                    )
                }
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
                        onOpenArtist = { openArtist(artistToOpen(it)) },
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

        when (val d = dialog) {
            null -> Unit
            is Dialog.NewPlaylist -> NameDialog(
                title = S.newPlaylist,
                initial = "",
                confirm = S.create,
                onConfirm = { name ->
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
        is Screen.SettingsPart -> Screen.Settings
        else -> null
    }
    Column(
        Modifier
            .width(RailWidth)
            .fillMaxHeight()
            .background(if (BackdropImage.showing || Scenery.shows()) Ink.Raised.copy(alpha = 0.55f) else Ink.Raised)
            .padding(top = 20.dp, bottom = bottomInset + 14.dp)
            .testTag("rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        RailIcon(S.navWave, AppIcons.Wave, place == Screen.Wave, "nav-wave") { onSelect(Screen.Wave) }
        RailIcon(S.navSearch, AppIcons.Search, place == Screen.Search, "nav-search") { onSelect(Screen.Search) }
        RailItem(S.settings, place == Screen.Settings, "nav-settings", onClick = { onSelect(Screen.Settings) }) { hovered ->
            Box {
                IconWell(place == Screen.Settings, hovered) { tint -> FadersIcon(tint, active = hovered || place == Screen.Settings) }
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
        RailItem(S.profile, screen == Screen.Profile, "nav-profile", onClick = { onSelect(Screen.Profile) }) { hovered ->
            ProfileAvatar(RailButton, hovered)
        }
    }
}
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
