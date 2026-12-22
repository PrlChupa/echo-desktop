package dev.echo.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track

/** The glass capsule itself, and the gap around it. */
private val BarHeight = 80.dp
private val BarMargin = 12.dp

/** Room the bar takes at the bottom, so lists can scroll under the glass and still end above it. */
val PlayerBarHeight = BarHeight + BarMargin * 2

/**
 * A floating glass capsule over the bottom of the window, like the mini player on Android: the
 * page scrolls on underneath and shows through, blurred. The cover opens the full player.
 */
@Composable
fun PlayerBar(
    state: PlayerState,
    player: Player,
    isFavorite: Boolean,
    queueOpen: Boolean,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    /** The track an endless queue grows from ("Волна по треку"); null for "Моя волна". */
    waveFrom: Track? = null,
    onOpenArtist: (() -> Unit)? = null,
    /** The page under the bar, to blur. */
    frost: dev.chrisbanes.haze.HazeState? = null,
) {
    val track = state.current ?: return
    Row(
        modifier
            .fillMaxWidth()
            .padding(BarMargin)
            .height(BarHeight)
            .shadow(24.dp, BarShape, ambientColor = Color.Black.copy(alpha = if (Ink.palette.light) 0.3f else 0.5f), spotColor = Color.Black.copy(alpha = if (Ink.palette.light) 0.3f else 0.5f))
            .glass(BarShape, frost = frost)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: what plays.
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            // Cover and title together open the full player.
            Row(
                Modifier
                    .weight(1f, fill = false)
                    .tappable(pressed = 0.97f, onClick = onOpenPlayer)
                    .semantics(mergeDescendants = false) { contentDescription = S.openPlayer },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(track.thumbnail, 52.dp, corner = 8.dp)
                Spacer(Modifier.width(12.dp))
                NowPlayingText(
                    track,
                    subtitle = when {
                        state.error != null -> state.error
                        state.loading && state.endless && waveFrom != null -> S.trackWave(waveFrom.title)
                        state.loading -> if (state.endless) S.myWaveLoading else S.loading
                        state.endless -> endlessSubtitle(waveFrom, track.artist)
                        else -> track.artist
                    },
                    big = false,
                    onArtist = onOpenArtist?.takeIf { state.error == null },
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
            FavoriteButton(isFavorite, onToggleFavorite)
        }

        // Center: transport and the scrubber under it.
        Column(Modifier.widthIn(min = 360.dp, max = 560.dp).weight(1.3f), horizontalAlignment = Alignment.CenterHorizontally) {
            Transport(state, player, big = false)
            TimeScrubber(state, player, compact = true)
        }

        // Right: where the track goes next.
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (player.sleep.state.collectAsState().value != SleepState.Off) {
                SleepButton(player)
                Spacer(Modifier.width(4.dp))
            }
            VolumeControl(state.volume, player, sliderWidth = 96.dp)
            Spacer(Modifier.width(12.dp))
            IconAction(AppIcons.PlaylistAdd, S.addToPlaylist, onClick = onAddToPlaylist)
            Spacer(Modifier.width(4.dp))
            IconAction(AppIcons.Queue, S.queue, tint = if (queueOpen) Ink.Text else Ink.Muted, onClick = onOpenQueue)
        }
    }
}

private val BarShape = RoundedCornerShape(24.dp)

/** Shuffle, previous, play/pause, next, repeat. An endless queue has no order to shuffle and no end to repeat. */
@Composable
fun Transport(state: PlayerState, player: Player, big: Boolean) {
    val side = if (big) 44.dp else 32.dp
    val sideIcon = if (big) 22.dp else 18.dp
    val skip = if (big) 56.dp else 36.dp
    val skipIcon = if (big) 34.dp else 24.dp
    val main = if (big) 72.dp else 40.dp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (big) 20.dp else 8.dp)) {
        Box(Modifier.size(side)) {
            if (!state.endless) {
                IconAction(
                    AppIcons.Shuffle, S.shuffle, size = side, iconSize = sideIcon,
                    tint = if (state.shuffle) Ink.Text else Ink.Faint,
                ) { player.toggleShuffle() }
            }
        }
        IconAction(AppIcons.Previous, S.previous, size = skip, iconSize = skipIcon, tint = Ink.Text) { player.previous() }
        PlayButton(state, player, main, big)
        IconAction(AppIcons.Next, S.next, size = skip, iconSize = skipIcon, tint = Ink.Text) { player.next() }
        Box(Modifier.size(side)) {
            if (!state.endless) {
                IconAction(
                    if (state.repeat == Repeat.One) AppIcons.RepeatOne else AppIcons.Repeat,
                    S.repeat, size = side, iconSize = sideIcon,
                    tint = if (state.repeat == Repeat.Off) Ink.Faint else Ink.Text,
                ) { player.cycleRepeat() }
            }
        }
    }
}

/** A white disc in the bar; in the full player just the glyph, large, like Apple Music. */
@Composable
private fun PlayButton(state: PlayerState, player: Player, size: Dp, big: Boolean) {
    val source = remember { MutableInteractionSource() }
    val hover by animateFloatAsState(if (source.hovered()) 1.06f else 1f, Motion.quick(), label = "hover")
    Box(
        Modifier
            .size(size)
            .graphicsLayer { scaleX = hover; scaleY = hover }
            .tappable(pressed = 0.86f, source = source) { player.toggle() }
            .then(if (big) Modifier else Modifier.clip(CircleShape).background(Ink.Accent)),
        contentAlignment = Alignment.Center,
    ) {
        PlayPauseGlyph(state, if (big) 56.dp else 22.dp, tint = if (big) Ink.Accent else Ink.Background)
    }
}

/** Play, pause and loading morph into each other instead of blinking. */
@Composable
fun PlayPauseGlyph(state: PlayerState, size: Dp, tint: Color) {
    val mode = when {
        state.loading && !state.playing -> 2
        state.playing -> 1
        else -> 0
    }
    AnimatedContent(
        targetState = mode,
        transitionSpec = {
            (fadeIn(Motion.quick()) + scaleIn(Motion.lively(), initialScale = 0.6f)) togetherWith
                (fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.6f))
        },
        label = "playPause",
    ) { m ->
        when (m) {
            2 -> CircularProgressIndicator(Modifier.size(size * 0.75f), strokeWidth = 2.dp, color = tint)
            1 -> Icon(AppIcons.Pause, S.pause, Modifier.size(size), tint = tint)
            else -> Icon(AppIcons.Play, S.play, Modifier.size(size), tint = tint)
        }
    }
}

/** Under the title while an endless queue plays: "Моя волна · artist", or the wave's own track. */
fun endlessSubtitle(waveFrom: Track?, artist: String): String =
    if (waveFrom != null) "${S.trackWave(waveFrom.title)} · $artist" else S.myWaveWith(artist)

/** Title and subtitle that roll to the next track instead of blinking. */
@Composable
fun NowPlayingText(
    track: Track,
    subtitle: String,
    big: Boolean,
    modifier: Modifier = Modifier,
    /** A click on the line under the title opens the artist. */
    onArtist: (() -> Unit)? = null,
) {
    AnimatedContent(
        targetState = track,
        contentKey = { it.id },
        transitionSpec = {
            (slideInVertically(Motion.smooth()) { it / 2 } + fadeIn(Motion.smooth())) togetherWith
                (slideOutVertically(Motion.smooth()) { -it / 2 } + fadeOut(Motion.quick()))
        },
        label = "nowPlaying",
        modifier = modifier,
    ) { t ->
        val source = remember { MutableInteractionSource() }
        Column {
            Text(
                t.title,
                style = if (big) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.bodyLarge,
                fontWeight = if (big) FontWeight.SemiBold else FontWeight.Medium,
                color = Ink.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                color = if (onArtist != null && source.hovered()) Ink.Text else Ink.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (onArtist != null) Modifier.tappable(pressed = 0.98f, source = source, onClick = onArtist).testTag("open-artist") else Modifier,
            )
        }
    }
}

/** The heart springs a little when a track is liked; un-liking is quiet. */
@Composable
fun FavoriteButton(isFavorite: Boolean, onToggle: () -> Unit, size: Dp = 36.dp, iconSize: Dp = 20.dp) {
    var pulse by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        if (pulse) 1.25f else 1f,
        Motion.lively(),
        finishedListener = { pulse = false },
        label = "heart",
    )
    Box(Modifier.graphicsLayer { scaleX = scale; scaleY = scale }) {
        IconAction(
            if (isFavorite) AppIcons.Heart else AppIcons.HeartOutline,
            if (isFavorite) S.removeFavorite else S.addFavorite,
            size = size,
            iconSize = iconSize,
            tint = if (isFavorite) Ink.Text else Ink.Muted,
        ) {
            if (!isFavorite) pulse = true
            onToggle()
        }
    }
}

/** Times on both sides of the scrubber; while dragging they follow the finger, not the player. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TimeScrubber(state: PlayerState, player: Player, compact: Boolean) {
    val length = state.lengthMs.coerceAtLeast(1)
    val seek = rememberSeekPreview(state)
    val onPreview: (Float?) -> Unit = seek::show
    val shown = seek.preview?.let { (it * length).toLong() } ?: state.positionMs
    val time = MaterialTheme.typography.labelSmall.merge(Figures)
    val wheel = Modifier.onPointerEvent(PointerEventType.Scroll) { event ->
        val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
        if (seek.wheel(player, dy)) event.changes.forEach { it.consume() }
    }
    if (compact) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TimeLabel(formatTime(shown / 1000), time, Modifier.width(40.dp), Alignment.CenterEnd)
            Scrubber(
                progress = (state.positionMs.toFloat() / length).coerceIn(0f, 1f),
                onPreview = onPreview,
                onSeek = { player.seek((it * length).toLong()) },
                modifier = Modifier.weight(1f).then(wheel).padding(horizontal = 8.dp).testTag("time-scrubber"),
            )
            TimeLabel(formatTime(state.lengthMs / 1000), time, Modifier.width(40.dp), Alignment.CenterStart)
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            Scrubber(
                progress = (state.positionMs.toFloat() / length).coerceIn(0f, 1f),
                onPreview = onPreview,
                onSeek = { player.seek((it * length).toLong()) },
                modifier = Modifier.fillMaxWidth().then(wheel).testTag("time-scrubber-big"),
                thin = 5.dp,
                thick = 10.dp,
            )
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(shown / 1000), style = time, color = Ink.Muted)
                Spacer(Modifier.weight(1f))
                Text("−" + formatTime(((state.lengthMs - shown) / 1000).coerceAtLeast(0)), style = time, color = Ink.Muted)
            }
        }
    }
}

/**
 * Where a time control is being taken to, shown large over the page (see [ScrubState]): the
 * straight bar and the arc around the record share it.
 */
internal class SeekPreview(private val scrub: ScrubState, private val state: () -> PlayerState) {
    var preview by mutableStateOf<Float?>(null)
        private set
    /** Where the wheel has got to; null while it's still. */
    var wheelAt by mutableStateOf<Long?>(null)
    /** Bumped on every notch, so the hide timer starts over. */
    var wheelTouch by mutableStateOf(0)

    fun show(at: Float?) {
        val s = state()
        if (scrub.preview == null && at != null) scrub.fromMs = s.positionMs
        scrub.lengthMs = s.lengthMs.coerceAtLeast(1)
        scrub.preview = at
        preview = at
    }

    /**
     * The mouse wheel steps through the track, like it steps the volume: up is forward, down is
     * back, 5 seconds a notch. The time shows large for a moment, as it does while dragging;
     * quick notches add up from where the last one landed. False: nothing to move.
     */
    fun wheel(player: Player, dy: Float): Boolean {
        val s = state()
        if (dy == 0f || s.lengthMs <= 0 || s.current == null) return false
        val from = wheelAt ?: s.positionMs
        // A fast spin can arrive as one event of several notches: each still counts.
        val notches = kotlin.math.round(dy).toInt().takeIf { it != 0 } ?: (if (dy > 0) 1 else -1)
        val to = (from - notches * WHEEL_SEEK_MS).coerceIn(0L, (s.lengthMs - 1_000).coerceAtLeast(0L))
        if (wheelAt == null) scrub.fromMs = s.positionMs
        wheelAt = to
        show(to.toFloat() / s.lengthMs)
        player.seek(to)
        wheelTouch++
        return true
    }
}

@Composable
internal fun rememberSeekPreview(state: PlayerState): SeekPreview {
    val scrub = LocalScrub.current
    val current = rememberUpdatedState(state)
    val seek = remember(scrub) { SeekPreview(scrub) { current.value } }
    LaunchedEffect(seek.wheelTouch) {
        if (seek.wheelAt == null) return@LaunchedEffect
        delay(WHEEL_SEEK_LINGER_MS)
        seek.wheelAt = null
        seek.show(null)
    }
    return seek
}

/** One notch of the wheel over the time bar. */
internal const val WHEEL_SEEK_MS = 5_000L
/** How long the time stays large after the last notch. */
private const val WHEEL_SEEK_LINGER_MS = 700L

@Composable
private fun TimeLabel(text: String, style: TextStyle, modifier: Modifier, alignment: Alignment) {
    Box(modifier, contentAlignment = alignment) { Text(text, style = style, color = Ink.Faint) }
}

/** Apple-style scrubber: no thumb; the bar thickens under the mouse and follows the drag. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Scrubber(
    progress: Float,
    onPreview: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    thin: Dp = 4.dp,
    thick: Dp = 8.dp,
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var hover by remember { mutableStateOf(false) }
    // The gesture handlers below are set up once and outlive the track they were made for, so
    // they must call today's callbacks: those carry the length of the track playing now.
    val preview by rememberUpdatedState(onPreview)
    val seek by rememberUpdatedState(onSeek)
    val thickness by animateDpAsState(if (drag != null || hover) thick else thin, Motion.quick(), label = "scrub")
    val shown = drag ?: progress

    BoxWithConstraints(
        modifier
            .height(20.dp)
            .onPointerEvent(PointerEventType.Enter) { hover = true }
            .onPointerEvent(PointerEventType.Exit) { hover = false }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        drag = (start.x / size.width).coerceIn(0f, 1f)
                        preview(drag)
                    },
                    onDragEnd = { drag?.let(seek); drag = null; preview(null) },
                    onDragCancel = { drag = null; preview(null) },
                ) { change, _ ->
                    change.consume()
                    // Under the pointer, not summed from deltas: the start already includes the
                    // first move, so adding deltas counted it twice and the bar ran ahead.
                    drag = (change.position.x / size.width).coerceIn(0f, 1f)
                    preview(drag)
                }
            }
            .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(thickness)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Ink.Text.copy(alpha = 0.16f), cornerRadius = r)
            drawRoundRect(
                Ink.Accent.copy(alpha = if (drag != null || hover) 1f else 0.8f),
                topLeft = Offset.Zero,
                size = Size(size.width * shown, size.height),
                cornerRadius = r,
            )
        }
    }
}

/**
 * The speaker toggles silence; the bar beside it sets the level and follows the drag live,
 * so you hear the change as you make it. The mouse wheel over either nudges it by 5.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun VolumeControl(volume: Int, player: Player, sliderWidth: Dp, big: Boolean = false) {
    val current by rememberUpdatedState(volume)
    val scrub = LocalScrub.current
    // Every change shows the level large over the blurred page, the way scrubbing shows the time.
    val set: (Int, Boolean) -> Unit = { level, held ->
        player.setVolume(level)
        scrub.showVolume(player.state.value.volume, held)
    }
    Row(
        Modifier
            .semantics { contentDescription = S.volume }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                if (dy != 0f) set(current - (if (dy > 0) 5 else -5), false)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconAction(
            when {
                volume == 0 -> AppIcons.VolumeOff
                volume < 50 -> AppIcons.VolumeDown
                else -> AppIcons.VolumeUp
            },
            if (volume == 0) S.unmute else S.mute,
            size = if (big) 44.dp else 32.dp,
            iconSize = if (big) 22.dp else 18.dp,
            tint = if (volume == 0) Ink.Faint else Ink.Muted,
        ) {
            player.toggleMute()
            scrub.showVolume(player.state.value.volume)
        }
        Spacer(Modifier.width(4.dp))
        Scrubber(
            progress = volume / 100f,
            onPreview = { f ->
                if (f != null) set((f * 100).toInt(), true) else scrub.volumeHeld = false
            },
            onSeek = { set((it * 100).toInt(), false) },
            modifier = Modifier.width(sliderWidth).testTag("volume-bar"),
        )
    }
}
