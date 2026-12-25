package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.echo.player.data.Library
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Wave
import dev.echo.player.data.YouTube
import okhttp3.OkHttpClient
import androidx.compose.runtime.LaunchedEffect
import com.sun.jna.Native
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.snapshotFlow
import java.io.File
import okio.Path.Companion.toOkioPath
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import java.util.concurrent.TimeUnit

val http: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

/** %APPDATA%\Echo on Windows, ~/.echo elsewhere. */
fun dataDir(): File = System.getenv("APPDATA")?.let { File(it, "Echo") }
    ?: File(System.getProperty("user.home"), ".echo")

/**
 * Shows the playing track in Windows' media controls (volume flyout, lock screen) and lets
 * media keys and headphone buttons drive [player]. COM runs on a thread of its own.
 */
private suspend fun systemMediaControls(window: java.awt.Window, player: Player) {
    val com = Executors.newSingleThreadExecutor { r -> Thread(r, "media-controls").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    com.use {
        withContext(com) {
            val controls = MediaControls.attach(Native.getComponentID(window)) { button ->
                SwingUtilities.invokeLater {
                    val playing = player.state.value.playing
                    when (button) {
                        MediaButton.Play -> if (!playing) player.toggle()
                        MediaButton.Pause -> if (playing) player.toggle()
                        MediaButton.Next -> player.next()
                        MediaButton.Previous -> player.previous()
                    }
                }
            } ?: return@withContext
            player.state.collect { controls.update(it) }
        }
    }
}

/** "Listening to …" in Discord, on a thread of its own: the pipe blocks. See Discord.kt. */
private suspend fun discordStatus(player: Player) {
    if (DISCORD_APP_ID.isBlank()) return
    val ipc = Executors.newSingleThreadExecutor { r -> Thread(r, "discord").apply { isDaemon = true } }
        .asCoroutineDispatcher()
    ipc.use { withContext(ipc) { DiscordPresence().run(player.state) } }
}

/** About the size of a browser window: most of the screen, leaving the desktop visible at the sides. */
private fun startSize(): DpSize {
    val bounds = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val width = (bounds.width * 0.73f).coerceIn(960f, 1600f)
    val height = (bounds.height * 0.94f).coerceIn(640f, 1100f)
    return DpSize(width.dp, height.dp)
}

private interface Dwm : com.sun.jna.Library {
    fun DwmSetWindowAttribute(hwnd: com.sun.jna.Pointer, attribute: Int, value: com.sun.jna.ptr.IntByReference, size: Int): Int
}

/** Asks Windows for a black title bar (Windows 11) or at least a dark one (Windows 10). */
private fun themedTitleBar(window: java.awt.Window, palette: Palette) {
    if (!com.sun.jna.Platform.isWindows()) return
    runCatching {
        val dwm = Native.load("dwmapi", Dwm::class.java)
        val hwnd = com.sun.jna.Pointer(Native.getComponentID(window))
        fun set(attribute: Int, value: Int) = dwm.DwmSetWindowAttribute(hwnd, attribute, com.sun.jna.ptr.IntByReference(value), 4)
        // COLORREF is 0x00BBGGRR.
        fun ref(c: Color) = ((c.blue * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.red * 255).toInt()
        set(20, if (palette.light) 0 else 1) // DWMWA_USE_IMMERSIVE_DARK_MODE: dark caption buttons on dark
        set(35, ref(palette.background)) // DWMWA_CAPTION_COLOR
        set(36, ref(palette.text)) // DWMWA_TEXT_COLOR
        set(34, ref(palette.background)) // DWMWA_BORDER_COLOR
    }
}

private interface UxTheme : com.sun.jna.Library {
    fun SetWindowThemeAttribute(hwnd: com.sun.jna.Pointer, attribute: Int, options: com.sun.jna.Pointer, size: Int): Int
}

/**
 * Leaves the title bar empty: no "Echo" and no icon there, since the sidebar already shows the
 * mark and the name. The taskbar, Alt+Tab and the tray still show both.
 */
private fun blankTitleBar(window: java.awt.Window) {
    if (!com.sun.jna.Platform.isWindows()) return
    runCatching {
        val ux = Native.load("uxtheme", UxTheme::class.java)
        val hwnd = com.sun.jna.Pointer(Native.getComponentID(window))
        val noCaptionNoIcon = 0x1 or 0x2 // WTNCA_NODRAWCAPTION | WTNCA_NODRAWICON
        val options = com.sun.jna.Memory(8).apply {
            setInt(0, noCaptionNoIcon) // dwFlags
            setInt(4, noCaptionNoIcon) // dwMask
        }
        ux.SetWindowThemeAttribute(hwnd, 1 /* WTA_NONCLIENT */, options, 8)
    }
}

/**
 * A window app has no console, so a crash would just close it. Instead the reason goes to
 * %APPDATA%\Echo\crash.log and a message box says where to find it.
 */
private fun reportCrash(e: Throwable) {
    val log = File(dataDir(), "crash.log")
    runCatching {
        log.parentFile.mkdirs()
        log.appendText("${java.time.LocalDateTime.now()}\n${e.stackTraceToString()}\n")
    }
    runCatching {
        javax.swing.JOptionPane.showMessageDialog(
            null,
            S.crashed(e.toString(), log.toString()),
            "Echo",
            javax.swing.JOptionPane.ERROR_MESSAGE,
        )
    }
}

fun main() {
    // Keeps the last errors for a problem report.
    ErrorLog.install()
    // A failure on a background thread is only written down: the app keeps running, as before.
    Thread.setDefaultUncaughtExceptionHandler { _, e ->
        runCatching { File(dataDir(), "crash.log").appendText("${java.time.LocalDateTime.now()}\n${e.stackTraceToString()}\n") }
        e.printStackTrace()
    }
    try {
        start()
    } catch (e: Throwable) {
        reportCrash(e)
        kotlin.system.exitProcess(1)
    }
}

private fun start() {
    // Set by a second launch knocking; read by the window, which then comes forward.
    val showRequests = kotlinx.coroutines.flow.MutableStateFlow(0)
    // Set by the installer before an update; the app then saves and exits.
    val quitRequests = kotlinx.coroutines.flow.MutableStateFlow(0)
    if (!SingleInstance.claim(dataDir(), onQuit = { quitRequests.value++ }) { showRequests.value++ }) return

    EchoContextMenu.install()
    YouTube.init(OkHttpDownloader(http))
    val library = Library(File(dataDir(), "library.json"))
    val wave = Wave(library)
    // What the first search, track and wave would otherwise wait for, asked while the window opens.
    Thread({
        YouTube.warmUp()
        if (wave.hasSeeds()) kotlinx.coroutines.runBlocking { runCatching { wave.prepare() } }
    }, "warm-up").apply { isDaemon = true }.start()
    val settings = Settings(File(dataDir(), "settings.properties"))
    // Light audio on a slow connection, the best on a fast one (see StreamQuality).
    val quality = SoundQuality.stream.apply { mode = settings.audioQuality }
    SoundQuality.mode = quality.mode
    val cache = AudioCache(
        dir = File(dataDir(), "cache/audio"),
        http = http,
        urlFor = YouTube::audioUrl,
        invalidate = YouTube::invalidate,
        userAgent = OkHttpDownloader.USER_AGENT,
        streamQuality = quality,
    )
    val server = AudioServer(cache)
    val player = Player.create(resolve = server::url)
    // A track whose download can't keep up goes on from the light stream, where it was.
    cache.onFellBehind = { id ->
        ErrorLog.add("Slow connection: $id switches to light audio")
        if (player != null) player.reopen(id) { cache.switchToLight(id) } else cache.switchToLight(id)
    }
    // Covers: several at once from one server, giving up on a stuck connection soon (Artwork asks
    // again), and no more than 100 MB of them on disk.
    coil3.SingletonImageLoader.setSafe { context ->
        val client = http.newBuilder()
            .dispatcher(okhttp3.Dispatcher().apply { maxRequestsPerHost = 12 })
            .connectTimeout(6, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS)
            .build()
        coil3.ImageLoader.Builder(context)
            .components { add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { client })) }
            // What isn't on screen any more comes back from the disk quickly enough.
            .memoryCache { coil3.memory.MemoryCache.Builder().maxSizeBytes(24L * 1024 * 1024).build() }
            .diskCache {
                coil3.disk.DiskCache.Builder()
                    .directory(File(dataDir(), "cache/covers").toOkioPath())
                    .maxSizeBytes(100L * 1024 * 1024)
                    .build()
            }
            .build()
    }
    val matches = MatchCache(File(dataDir(), "cache/matches.json"))
    // Song words from LRCLIB and NetEase, remembered beside the audio.
    val lyrics = LyricsSource.create(
        File(dataDir(), "cache/lyrics"), http,
        search = { YouTube.search(it).tracks },
        print = { track -> player?.samples(track.id, track.durationSec * 1000)?.let(SongPrint::of) },
    ).also { LyricsSource.store = it }
    Ink.mode = settings.theme
    Ink.systemLight = windowsAppsAreLight()
    ThemeIcon.choice = settings.appIcon
    Lang.current = settings.language
    Graphics.lite = settings.liteGraphics
    Scenery.on = settings.liveBackground
    PlayerLook.style = settings.playerStyle
    Island.mode = settings.miniPlayer
    Island.taskbarSide = settings.taskbarSide
    Island.otherMedia = settings.otherMedia
    DiscordStatus.on = settings.discord
    TrackFade.seconds = settings.crossfade
    GlobalKeys.on = settings.globalHotkeys
    // New versions from GitHub (see Updates.kt); old downloaded installers are removed.
    Updates.auto = settings.autoUpdates
    Updates.snooze = settings.updateSnooze
    Updates.updater = Updater(
        http = http,
        current = InstalledEcho.version(),
        dir = File(dataDir(), "cache/updates"),
        canInstall = InstalledEcho.canInstall(),
        launch = InstalledEcho::launchInstaller,
    ).also { it.cleanUp() }
    Updates.quit = { quitRequests.value++ }
    GlobalKeys.bindings = settings.hotkeys
    player?.crossfadeMs = TrackFade.seconds * 1000L
    BackdropImage.path = settings.backdrop
    Me.name = settings.profileName
    Me.avatar = settings.avatar
    Me.avatarId = settings.avatarId
    Me.changedAt = settings.profileChangedAt
    // A picture from before profiles synced has no id yet: give it one, so it can go to the account.
    if (Me.avatar != null && Me.avatarId == null) {
        Me.avatarId = java.util.UUID.randomUUID().toString()
        settings.avatarId = Me.avatarId
    }
    player?.setVolume(settings.volume)
    player?.setRepeat(settings.repeat)
    // Headphones unplugged or Bluetooth gone: pause instead of playing on through the speakers,
    // and play on when they're back.
    val unplug = UnplugPause()
    player?.let { p ->
        AudioOutputs.watch(
            onLost = { SwingUtilities.invokeLater { if (unplug.lost(p.state.value.playing)) p.pause() } },
            onBack = { SwingUtilities.invokeLater { if (unplug.back(p.state.value.playing)) p.resume() } },
        )
    }
    // The line under "My wave" explains it to newcomers: shown on the first few launches only.
    val showWaveHint = settings.takeWaveHint()
    // Optional account: signed in, favorites and playlists follow the listener between devices.
    val cloudScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    val supabase = dev.echo.player.sync.Supabase(http)
    val cloud = dev.echo.player.sync.CloudSync(
        library, supabase, dev.echo.player.sync.SessionFile(File(dataDir(), "account.json")), cloudScope,
        profile = DeviceProfile(dataDir()),
    )
    cloud.onError = { ErrorLog.add("Sync: $it") }
    cloud.start()
    val login = Login(cloud, supabase, cloudScope, onSignedIn = { showRequests.value++ })
    val shortcuts = Shortcuts()
    application {
        /** The cross only hides the window: music keeps playing, Echo stays in the tray. */
        var visible by remember { mutableStateOf(true) }
        var toldAboutTray by remember { mutableStateOf(false) }
        /** Echo's window is the one in front: the island then hides, the full player is right there. */
        var mainActive by remember { mutableStateOf(false) }
        var islandAt by remember { mutableStateOf(settings.islandAt) }
        val tray = remember { TrayHandle() }
        val windowState = rememberWindowState(position = WindowPosition(Alignment.Center), size = startSize())
        val state = player?.state?.collectAsState()
        val shows by showRequests.collectAsState()
        val quits by quitRequests.collectAsState()

        fun show() {
            visible = true
            windowState.isMinimized = false
        }

        fun quit() {
            player?.let { settings.volume = it.state.value.volume }
            player?.reportCurrent()
            library.flush()
            player?.release()
            server.stop()
            exitApplication()
        }

        LaunchedEffect(shows) { if (shows > 0) show() }
        // Hotkeys that work from any app, with Echo minimized or in the tray (see Hotkeys.kt).
        GlobalHotkeysEffect(settings) { action ->
            when {
                action != HotkeyAction.ShowHide -> action.keyAction?.let { shortcuts.perform(it) }
                visible && mainActive && !windowState.isMinimized -> visible = false
                // Through the same path as a second launch, so the window also comes to the front.
                else -> showRequests.value++
            }
        }
        LaunchedEffect(quits) { if (quits > 0) quit() }
        // A track that failed goes into the problem report's log too.
        LaunchedEffect(player) {
            player?.state?.map { it.error }?.distinctUntilChanged()?.collect { e -> if (e != null) ErrorLog.add("Player: $e") }
        }
        // The words of a track are looked up as it starts (and the next one's too), ready when shown.
        LaunchedEffect(player) {
            player?.state?.map { it.current to it.queue.getOrNull(it.index + 1) }?.distinctUntilChanged()?.collect { (now, next) ->
                now?.let(lyrics::request)
                next?.let(lyrics::request)
            }
        }
        // The tracks after this one get ready while it plays: their links looked up, and the very
        // next one downloaded once this one is (so the two don't share a slow connection), so
        // pressing "next" or reaching the end starts it at once.
        LaunchedEffect(player) {
            player?.state?.map { s -> s.current to (1..2).mapNotNull { s.queue.getOrNull(s.index + it) } }
                ?.distinctUntilChanged()
                ?.collectLatest { (now, ahead) ->
                    if (now == null || ahead.isEmpty()) return@collectLatest
                    withContext(Dispatchers.IO) {
                        ahead.forEach { runCatching { YouTube.audioUrl(it.id, quality.current(), whole = true) } }
                        delay(1000) // the playing track's own download starts as the player asks for it
                        while (cache.isDownloading(now.id)) delay(1000)
                        cache.prefetch(ahead.first().id)
                    }
                }
        }
        // Music started some other way after the headphones went: they no longer bring it back.
        LaunchedEffect(player) {
            player?.state?.map { it.playing }?.distinctUntilChanged()?.collect { if (it) unplug.played() }
        }
        // The theme and the language are remembered as soon as they're picked.
        LaunchedEffect(Unit) { snapshotFlow { Ink.mode }.drop(1).collect { settings.theme = it } }
        LaunchedEffect(Unit) { snapshotFlow { ThemeIcon.choice }.drop(1).collect { settings.appIcon = it } }
        // The shortcuts get the icon too, once the listener has stopped trying themes on. At every
        // start as well: an update makes them anew.
        LaunchedEffect(Unit) {
            snapshotFlow { ThemeIcon.current }.collectLatest {
                delay(1500)
                withContext(Dispatchers.IO) { ShellLinks.show(it, File(dataDir(), "icons")) }
            }
        }
        LaunchedEffect(Unit) { snapshotFlow { Lang.current }.drop(1).collect { settings.language = it } }
        LaunchedEffect(Unit) { snapshotFlow { Graphics.lite }.drop(1).collect { settings.liteGraphics = it } }
        LaunchedEffect(Unit) { snapshotFlow { Scenery.on }.drop(1).collect { settings.liveBackground = it } }
        LaunchedEffect(Unit) { snapshotFlow { PlayerLook.style }.drop(1).collect { settings.playerStyle = it } }
        LaunchedEffect(Unit) { snapshotFlow { Island.mode }.drop(1).collect { settings.miniPlayer = it } }
        LaunchedEffect(Unit) { snapshotFlow { Island.taskbarSide }.drop(1).collect { settings.taskbarSide = it } }
        LaunchedEffect(Unit) { snapshotFlow { Island.otherMedia }.drop(1).collect { settings.otherMedia = it } }
        LaunchedEffect(Unit) { snapshotFlow { DiscordStatus.on }.drop(1).collect { settings.discord = it } }
        LaunchedEffect(Unit) {
            snapshotFlow { TrackFade.seconds }.drop(1).collect {
                settings.crossfade = it
                player?.crossfadeMs = it * 1000L
            }
        }
        LaunchedEffect(Unit) {
            snapshotFlow { SoundQuality.mode }.drop(1).collect {
                settings.audioQuality = it
                quality.mode = it
            }
        }
        LaunchedEffect(Unit) { snapshotFlow { Updates.auto }.drop(1).collect { settings.autoUpdates = it } }
        LaunchedEffect(Unit) { snapshotFlow { Updates.snooze }.drop(1).collect { settings.updateSnooze = it } }
        // Asks GitHub for a new version in the background, soon after start and every few hours.
        LaunchedEffect(Unit) { Updates.runChecks() }
        LaunchedEffect(Unit) { snapshotFlow { BackdropImage.path }.drop(1).collect { settings.backdrop = it } }
        LaunchedEffect(Unit) { snapshotFlow { Me.name }.drop(1).collect { settings.profileName = it } }
        LaunchedEffect(Unit) { snapshotFlow { Me.avatar }.drop(1).collect { settings.avatar = it } }
        LaunchedEffect(Unit) { snapshotFlow { Me.avatarId }.drop(1).collect { settings.avatarId = it } }
        LaunchedEffect(Unit) { snapshotFlow { Me.changedAt }.drop(1).collect { settings.profileChangedAt = it } }
        // The volume survives a restart; written once it stops changing.
        LaunchedEffect(player) {
            player?.state?.map { it.volume }?.distinctUntilChanged()?.debounce(500)?.collect { settings.volume = it }
        }
        // So does the repeat mode.
        LaunchedEffect(player) {
            player?.state?.map { it.repeat }?.distinctUntilChanged()?.drop(1)?.collect { settings.repeat = it }
        }

        // The tray wants a plain glyph like its neighbours, not the app tile: white on the dark
        // taskbar, black on the light one.
        val trayIcon = remember { EchoMarkPainter(if (windowsTaskbarIsLight()) Color.Black else Color.White) }
        EchoTray(
            icon = trayIcon,
            tooltip = state?.value?.current?.let { "Echo · ${it.title}" } ?: "Echo",
            handle = tray,
            state = state?.value,
            player = player,
            onOpen = ::show,
            onQuit = ::quit,
        )

        // The island at the top of the screen, while Echo is minimized, in the tray or behind another app.
        if (player != null && state != null) {
            IslandWindow(
                player = player,
                state = state.value,
                show = Island.on && !(visible && mainActive && !windowState.isMinimized),
                anchor = islandAt,
                onAnchor = { x, y ->
                    islandAt = x to y
                    settings.islandAt = x to y
                },
                // Through the same path as a second launch, so the window also comes to the front.
                onOpen = { showRequests.value++ },
            )
            // Or the player on the taskbar: part of the taskbar, so there even with Echo in front.
            TaskbarWindow(
                player = player,
                state = state.value,
                show = Island.mode == MiniPlayer.Taskbar,
                side = Island.taskbarSide,
                onOpen = { showRequests.value++ },
                otherMedia = Island.otherMedia,
            )
        }

        Window(
            visible = visible,
            icon = remember { ThemeIconPainter(ThemeIcon.current) },
            onPreviewKeyEvent = { shortcuts.handle(it) },
            onCloseRequest = {
                visible = false
                if (!toldAboutTray) {
                    toldAboutTray = true
                    tray.notify(S.inTrayTitle, S.inTrayText)
                }
            },
            title = "Echo",
            state = windowState,
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = java.awt.Dimension(960, 640)
                blankTitleBar(window)
                withContext(Dispatchers.IO) { ShellLinks.name(window) }
            }
            androidx.compose.runtime.DisposableEffect(window) {
                val listener = object : java.awt.event.WindowAdapter() {
                    override fun windowActivated(e: java.awt.event.WindowEvent) { mainActive = true }
                    override fun windowDeactivated(e: java.awt.event.WindowEvent) { mainActive = false }
                }
                window.addWindowListener(listener)
                mainActive = window.isActive
                onDispose { window.removeWindowListener(listener) }
            }
            // Drawn for each size apart, so it is sharp on the taskbar and in Alt+Tab.
            val icon = ThemeIcon.current
            LaunchedEffect(icon) { window.iconImages = withContext(Dispatchers.Default) { ThemeIcon.images(icon) } }
            // The title bar and the window behind the content follow the theme.
            val palette = Ink.palette
            LaunchedEffect(palette) {
                val bg = palette.background
                window.background = java.awt.Color(bg.red, bg.green, bg.blue)
                themedTitleBar(window, palette)
            }
            // Coming back from the tray (or from a second launch): in front, not behind other windows.
            LaunchedEffect(visible, shows) {
                if (visible) {
                    window.toFront()
                    window.requestFocus()
                }
            }
            if (player == null) {
                Box(Modifier.fillMaxSize().background(Ink.Background).padding(24.dp), Alignment.Center) {
                    Text(S.needVlc, color = Ink.Text)
                }
            } else {
                androidx.compose.runtime.CompositionLocalProvider(LocalOnScreen provides (visible && !windowState.isMinimized)) {
                    App(library, player, wave, File(dataDir(), "search-history.txt"), shortcuts, showWaveHint, cloud, login, matches = matches)
                }
                LaunchedEffect(Unit) { systemMediaControls(window, player) }
                LaunchedEffect(Unit) { discordStatus(player) }
            }
        }
    }
}
