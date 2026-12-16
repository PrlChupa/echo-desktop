package dev.echo.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.echo.player.data.Track

/**
 * The island: a small black player at the top of the screen while Echo is in the background,
 * like the one on a phone. It rests as a small pill, shows the new track for a moment when one
 * starts, and opens under the mouse with the controls.
 */
object Island {
    /** Shown at all (a setting). */
    var on by mutableStateOf(true)
}

/** The island's three sizes, smallest first. */
enum class IslandShape(val width: Dp, val height: Dp, val corner: Dp) {
    /** At rest: the cover and the moving bars. */
    Rest(196.dp, 36.dp, 18.dp),
    /** A new track: its name for a few seconds. */
    Peek(320.dp, 44.dp, 22.dp),
    /** Under the mouse: the cover, the name, progress and the buttons. */
    Open(380.dp, 148.dp, 30.dp),
}

/** Which size the island takes: open under the mouse, else peeking at a new track, else at rest. */
fun islandShape(hovered: Boolean, peeking: Boolean): IslandShape = when {
    hovered -> IslandShape.Open
    peeking -> IslandShape.Peek
    else -> IslandShape.Rest
}

// The island is black in either theme, so its colours are its own, not the theme's.
private val IslandInk = Color.White
private val IslandMuted = Color.White.copy(alpha = 0.55f)
private val IslandEdge = Color.White.copy(alpha = 0.08f)
private val IslandHover = Color.White.copy(alpha = 0.10f)
private val IslandTrack = Color.White.copy(alpha = 0.15f)
private val IslandCoverBack = Color.White.copy(alpha = 0.12f)

/**
 * The island itself, drawn at [width] × [height] (animated by the caller between the sizes of
 * [IslandShape]) with the content of [shape]. Always black, whatever the theme.
 */
@Composable
fun IslandPill(
    state: PlayerState,
    player: Player?,
    shape: IslandShape,
    width: Dp,
    height: Dp,
    corner: Dp,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val outline = RoundedCornerShape(corner)
    Box(
        modifier
            .size(width, height)
            .clip(outline)
            .background(Color.Black)
            .border(0.75.dp, IslandEdge, outline),
    ) {
        val track = state.current ?: return@Box
        // Each shape's content is laid out at its own final size, pinned to the top centre, and
        // the pill clips it: while the caller animates the size nothing reflows, it is only
        // uncovered. The shapes cross-fade into each other.
        AnimatedContent(
            targetState = shape,
            transitionSpec = { (fadeIn(Motion.quick()) togetherWith fadeOut(Motion.quick())) using null },
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier.fillMaxSize().wrapContentSize(Alignment.TopCenter, unbounded = true),
            label = "island",
        ) { s ->
            val content = Modifier.size(s.width, s.height)
            when (s) {
                IslandShape.Rest -> RestContent(state, track, content.testTag("island-rest"))
                IslandShape.Peek -> PeekContent(state, track, player, content.testTag("island-peek"))
                IslandShape.Open -> OpenContent(state, track, player, onOpen, content.testTag("island-open"))
            }
        }
    }
}

/** At rest: the cover in a circle and the bars, nothing to read. */
@Composable
private fun RestContent(state: PlayerState, track: Track, modifier: Modifier) {
    Row(modifier.padding(start = 7.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        IslandCover(track.thumbnail, 22.dp, corner = 11.dp)
        Spacer(Modifier.weight(1f))
        IslandMeter(state.playing)
    }
}

/** A new track: cover, "Title · Artist" on one line, play/pause. */
@Composable
private fun PeekContent(state: PlayerState, track: Track, player: Player?, modifier: Modifier) {
    Row(modifier.padding(start = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IslandCover(track.thumbnail, 28.dp, corner = 6.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = IslandInk, fontWeight = FontWeight.Medium)) { append(track.title) }
                if (track.artist.isNotBlank()) {
                    withStyle(SpanStyle(color = IslandMuted)) { append(" · ${track.artist}") }
                }
            },
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        IslandButton(size = 32.dp, onClick = { player?.toggle() }) {
            PlayPauseGlyph(state, 18.dp, tint = IslandInk)
        }
    }
}

/** Under the mouse: the cover and name, progress, and the buttons. */
@Composable
private fun OpenContent(state: PlayerState, track: Track, player: Player?, onOpen: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IslandCover(track.thumbnail, 52.dp, corner = 10.dp, modifier = Modifier.tappable(onClick = onOpen))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    track.title,
                    color = IslandInk,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IslandSubtitle(state, track)
            }
            Spacer(Modifier.width(8.dp))
            IslandIcon(AppIcons.Wave, S.openEcho, size = 32.dp, iconSize = 18.dp, tint = IslandMuted, onClick = onOpen)
        }
        IslandProgress(state, track, player)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            IslandIcon(AppIcons.Previous, S.previous, size = 36.dp, iconSize = 22.dp) { player?.previous() }
            Spacer(Modifier.width(16.dp))
            val source = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(40.dp)
                    .tappable(pressed = 0.86f, source = source) { player?.toggle() }
                    .clip(CircleShape)
                    .background(IslandInk),
                contentAlignment = Alignment.Center,
            ) {
                PlayPauseGlyph(state, 22.dp, tint = Color.Black)
            }
            Spacer(Modifier.width(16.dp))
            IslandIcon(AppIcons.Next, S.next, size = 36.dp, iconSize = 22.dp) { player?.next() }
        }
    }
}

/**
 * Under the name: the line being sung, if the track has timed words, else the artist. Lines take
 * each other's place sliding up; one too long for the pill scrolls by once it has been read a moment.
 */
@Composable
private fun IslandSubtitle(state: PlayerState, track: Track) {
    val lines = syncedLinesOf(track)
    val sung = lines?.let { l -> l.getOrNull(rememberLyricIndex(l, state))?.text?.takeIf { it.isNotBlank() } }
    val text = sung ?: track.artist
    if (text.isBlank()) return
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (slideInVertically(Motion.smooth()) { it } + fadeIn(Motion.smooth())) togetherWith
                (slideOutVertically(Motion.smooth()) { -it } + fadeOut(Motion.quick()))
        },
        label = "islandLine",
    ) { shown ->
        val isLine = shown == sung
        Text(
            shown,
            color = if (isLine) IslandInk.copy(alpha = 0.85f) else IslandMuted,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = if (isLine && !Graphics.lite) TextOverflow.Clip else TextOverflow.Ellipsis,
            modifier = Modifier
                .testTag(if (isLine) "island-lyric" else "island-artist")
                .then(
                    if (isLine && !Graphics.lite) {
                        Modifier.basicMarquee(iterations = 1, initialDelayMillis = 1200, velocity = 40.dp)
                    } else {
                        Modifier
                    },
                ),
        )
    }
}

/** Elapsed, a thin bar to click or drag along, total. */
@Composable
private fun IslandProgress(state: PlayerState, track: Track, player: Player?) {
    val lengthMs = if (state.lengthMs > 0) state.lengthMs else track.durationSec * 1000
    var dragged by remember { mutableStateOf<Float?>(null) }
    val fraction = dragged ?: if (lengthMs > 0) (state.positionMs.toFloat() / lengthMs).coerceIn(0f, 1f) else 0f
    val shownMs = dragged?.let { (it * lengthMs).toLong() } ?: state.positionMs
    val figures = TextStyle(fontFeatureSettings = "tnum", fontSize = 11.sp, color = IslandMuted)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(formatTime(shownMs / 1000), style = figures, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Canvas(
            Modifier
                .weight(1f)
                .height(14.dp)
                .testTag("island-progress")
                .pointerInput(player, lengthMs) {
                    if (lengthMs <= 0) return@pointerInput
                    fun at(x: Float) = (x / size.width).coerceIn(0f, 1f)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        dragged = at(down.position.x)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            dragged = at(change.position.x)
                            change.consume()
                        }
                        dragged?.let { player?.seek((it * lengthMs).toLong()) }
                        dragged = null
                    }
                },
        ) {
            val h = 3.dp.toPx()
            val top = (size.height - h) / 2
            val r = CornerRadius(h / 2)
            drawRoundRect(IslandTrack, Offset(0f, top), Size(size.width, h), r)
            if (fraction > 0f) drawRoundRect(IslandInk, Offset(0f, top), Size(size.width * fraction, h), r)
        }
        Spacer(Modifier.width(10.dp))
        Text(formatTime(lengthMs / 1000), style = figures, maxLines = 1)
    }
}

/** A cover in black and white; on the black island it waits on a faint grey, whatever the theme. */
@Composable
private fun IslandCover(url: String?, size: Dp, corner: Dp, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        colorFilter = Grayscale,
        modifier = modifier.size(size).clip(RoundedCornerShape(corner)).background(IslandCoverBack),
    )
}

/** A round button for the black island: a faint white disc under the mouse. */
@Composable
private fun IslandButton(size: Dp, onClick: () -> Unit, content: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val disc by animateColorAsState(if (source.hovered()) IslandHover else Color.Transparent, Motion.quick(), label = "disc")
    Box(
        Modifier
            .size(size)
            .tappable(pressed = 0.86f, source = source, onClick = onClick)
            .clip(CircleShape)
            .background(disc),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun IslandIcon(
    icon: ImageVector,
    description: String,
    size: Dp,
    iconSize: Dp,
    tint: Color = IslandInk,
    onClick: () -> Unit,
) = IslandButton(size, onClick) { Icon(icon, description, Modifier.size(iconSize), tint = tint) }

private val IslandResting = floatArrayOf(0.45f, 1f, 0.7f, 0.55f)
private val IslandPeriods = intArrayOf(520, 380, 450, 610)

/**
 * Four thin bars: they bob while music plays and keep a still shape of their own when it
 * doesn't. Light graphics keep them still too, so the island never redraws on its own.
 */
@Composable
private fun IslandMeter(playing: Boolean, modifier: Modifier = Modifier) {
    val moving = playing && !Graphics.lite
    var ms by remember { mutableLongStateOf(0L) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        // Paused under test, like every endless animation.
        while (true) withInfiniteAnimationFrameNanos { ms = it / 1_000_000 }
    }
    Canvas(modifier.size(19.dp, 14.dp)) {
        val bar = 3.dp.toPx()
        val gap = (size.width - 4 * bar) / 3
        for (i in 0 until 4) {
            val level = if (moving) bob(ms + i * 90L, IslandPeriods[i]) else IslandResting[i]
            val h = size.height * level
            drawRoundRect(
                color = IslandInk,
                topLeft = Offset(i * (bar + gap), (size.height - h) / 2),
                size = Size(bar, h),
                cornerRadius = CornerRadius(bar / 2),
            )
        }
    }
}
