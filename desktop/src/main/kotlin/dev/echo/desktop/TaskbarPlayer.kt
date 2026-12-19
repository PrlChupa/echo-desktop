package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import java.awt.Rectangle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * The taskbar as Echo sees it, in window units (1 dp each, like AWT's): enough to find the
 * empty part where the taskbar player fits without covering Start, the app buttons or the clock.
 */
data class TaskbarGeometry(
    /** The screen the taskbar is on. */
    val monitor: Rectangle,
    val taskbar: Rectangle,
    /** The notification area and the clock at the right end; null: not found. */
    val tray: Rectangle?,
    /** Start, search and the app buttons together; null: not found. */
    val icons: Rectangle?,
    /** The buttons are in the middle (Windows 11's default), not at the left. */
    val centered: Boolean,
    /** The Widgets button (the weather) is on: at the far left with centred buttons. */
    val widgets: Boolean,
)

/** How big the taskbar player is and how far it keeps from its neighbours, in dp. */
object TaskbarFit {
    const val WIDTH = 300
    const val MIN_WIDTH = 200
    const val GAP = 12
    /** What the Widgets button with the weather takes. */
    const val WIDGETS = 176
    /** One taskbar button. */
    const val BUTTON = 48
}

/**
 * Where the taskbar player goes, or null where it shouldn't show: a taskbar at a side of the
 * screen or tucked away (auto-hide), or too little room left.
 *
 * With the buttons in the middle "left" is the empty stretch at the left edge (after the Widgets
 * button) and "right" the one just before the clock. With the buttons at the left there is
 * nothing before them, so both go after them: "left" right after the last button, "right"
 * against the clock.
 */
fun taskbarPlayerBounds(g: TaskbarGeometry, side: TaskbarSide): Rectangle? =
    // The chosen side first; when it's too crowded (many buttons, a full tray), the other one,
    // rather than the player quietly vanishing.
    boundsOn(g, side) ?: boundsOn(g, if (side == TaskbarSide.Left) TaskbarSide.Right else TaskbarSide.Left)

private fun boundsOn(g: TaskbarGeometry, side: TaskbarSide): Rectangle? {
    val bar = g.taskbar
    if (bar.width <= bar.height || bar.height <= 0) return null // at a side of the screen
    if (!g.monitor.contains(bar)) return null // sliding away or tucked under the edge
    val atBottom = bar.y + bar.height >= g.monitor.y + g.monitor.height - 1
    val atTop = bar.y <= g.monitor.y + 1
    if (!atBottom && !atTop) return null

    val barRight = bar.x + bar.width
    val trayLeft = g.tray?.takeIf { it.width > 0 && it.x in bar.x..barRight }?.x ?: barRight
    val found = g.icons?.takeIf { it.width > 0 && it.x >= bar.x && it.x + it.width <= barRight }
    // The old button-list window can lag a button or so behind the real buttons. Centred, they
    // sit evenly around the middle, so Start's left edge mirrored is where the last one ends;
    // at the left, one button more is kept clear.
    val icons = when {
        found == null && g.centered -> Rectangle(bar.x + bar.width / 4, bar.y, bar.width / 2, bar.height)
        found == null -> Rectangle(bar.x, bar.y, bar.width / 3, bar.height)
        g.centered -> {
            val middle = bar.x + bar.width / 2
            val left = minOf(found.x, 2 * middle - (found.x + found.width))
            val right = maxOf(found.x + found.width, 2 * middle - found.x)
            Rectangle(left, bar.y, right - left, bar.height)
        }
        else -> Rectangle(found.x, bar.y, found.width + TaskbarFit.BUTTON, bar.height)
    }
    val widgets = if (g.widgets) TaskbarFit.WIDGETS else 0

    // The free stretch, and whether the player leans to its start or its end.
    val (from, to, atStart) = if (g.centered) {
        when (side) {
            TaskbarSide.Left -> Triple(bar.x + widgets + TaskbarFit.GAP, icons.x - TaskbarFit.GAP, true)
            TaskbarSide.Right -> Triple(icons.x + icons.width + TaskbarFit.GAP, trayLeft - TaskbarFit.GAP, false)
        }
    } else {
        // Widgets sit with the buttons then, or by the tray: kept clear at both ends.
        Triple(icons.x + icons.width + widgets + TaskbarFit.GAP, trayLeft - widgets - TaskbarFit.GAP, side == TaskbarSide.Left)
    }
    val room = to - from
    if (room < TaskbarFit.MIN_WIDTH) return null
    val width = minOf(TaskbarFit.WIDTH, room)
    val x = if (atStart) from else to - width
    return Rectangle(x, bar.y, width, bar.height)
}

/** The taskbar's own ink: white on the dark taskbar, black on the light one. */
private class TaskbarInk(light: Boolean) {
    val text = if (light) Color.Black else Color.White
    val muted = text.copy(alpha = 0.6f)
    val hover = text.copy(alpha = if (light) 0.06f else 0.08f)
}

/**
 * The player on the taskbar: the Echo mark, which plays along with the music, and the name (a
 * click on either opens Echo), then previous, play/pause and next. Every part has a set width,
 * so the buttons stay put from track to track; a name too long for its room ends in "…" and,
 * under the mouse, slowly runs by. It has no background of its own, the taskbar shows through,
 * so it looks like a part of it. [alignEnd]: against the clock, should there be room to spare.
 *
 * The mark moves with the track's [levels] at [position] (a guess of its own until they are
 * read), and only while playing, shown ([active]) and with full graphics. Draws nothing
 * without a track.
 */
@Composable
fun TaskbarPlayer(
    state: PlayerState,
    light: Boolean,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    alignEnd: Boolean = false,
    levels: Levels? = null,
    position: () -> Long = { 0L },
    active: Boolean = true,
) {
    val ink = remember(light) { TaskbarInk(light) }
    // Almost clear, not clear: a see-through pixel would let the click through to the taskbar.
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.01f)).testTag("taskbar-player")) {
        val track = state.current ?: return@BoxWithConstraints
        val button = min(TaskbarLayout.BUTTON, maxHeight - 8.dp)
        // The same width whatever the name: what the three buttons leave, up to [TaskbarLayout.NAME_BLOCK].
        val block = (maxWidth - TaskbarLayout.PADDING * 2 - button * 3 - TaskbarLayout.GAP)
            .coerceIn(0.dp, TaskbarLayout.NAME_BLOCK)
        Row(
            Modifier.fillMaxSize().padding(horizontal = TaskbarLayout.PADDING),
            horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val source = remember { MutableInteractionSource() }
            val hovered = source.hovered()
            val back by animateColorAsState(if (hovered) ink.hover else Color.Transparent, Motion.quick(), label = "taskbarHover")
            Row(
                Modifier
                    .width(block)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(back)
                    .tappable(pressed = 0.98f, source = source, onClick = onOpen)
                    .padding(horizontal = 8.dp)
                    .testTag("taskbar-open"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                EchoMark(
                    color = ink.text,
                    moving = taskbarMarkMoves(state, active, Graphics.lite),
                    playing = state.playing && !state.loading && !Graphics.lite,
                    loading = state.loading && !Graphics.lite,
                    trackId = track.id,
                    levels = levels,
                    position = position,
                )
                Spacer(Modifier.width(TaskbarLayout.MARK_GAP))
                // Runs by only under the mouse, and not at all with light graphics.
                val run = if (hovered && !Graphics.lite) {
                    Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 400, velocity = 28.dp)
                } else {
                    Modifier
                }
                Column(Modifier.weight(1f).testTag("taskbar-name"), verticalArrangement = Arrangement.Center) {
                    Text(
                        track.title,
                        color = ink.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = run,
                    )
                    if (track.artist.isNotBlank()) {
                        Text(track.artist, color = ink.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = run)
                    }
                }
            }
            Spacer(Modifier.width(TaskbarLayout.GAP))
            TaskbarButton(AppIcons.Previous, S.previous, button, ink, onPrevious)
            TaskbarButton(null, null, button, ink, onToggle) { PlayPauseGlyph(state, 18.dp, tint = ink.text) }
            TaskbarButton(AppIcons.Next, S.next, button, ink, onNext)
        }
    }
}

/** The taskbar player's fixed parts. At [TaskbarFit.WIDTH] the name block gets exactly [NAME_BLOCK]. */
internal object TaskbarLayout {
    val PADDING = 4.dp
    val GAP = 4.dp
    val BUTTON = 32.dp
    val NAME_BLOCK = (TaskbarFit.WIDTH - 4 * 2 - 32 * 3 - 4).dp
    val MARK = 18.dp
    val MARK_GAP = 10.dp
}

/** Whether the mark asks for frames: playing or loading, on screen, with full graphics. */
internal fun taskbarMarkMoves(state: PlayerState, active: Boolean, lite: Boolean): Boolean =
    active && !lite && state.current != null && (state.playing || state.loading)

/**
 * Echo's "•)))" as an equalizer: the dot, then three rounded bars that grow and fade outwards
 * like the logo's waves. At rest they keep that shape; playing, bass, mids and treble move them;
 * loading, a soft glow runs out from the dot. Frames (~20 a second) are asked for only while
 * [moving], and only the drawing reads them, so the rest of the player isn't recomposed.
 */
@Composable
private fun EchoMark(
    color: Color,
    moving: Boolean,
    playing: Boolean,
    loading: Boolean,
    trackId: String,
    levels: Levels?,
    position: () -> Long,
) {
    val now = remember { mutableLongStateOf(System.nanoTime()) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        while (true) {
            // Paused under test, like every endless animation.
            withInfiniteAnimationFrameNanos { now.longValue = System.nanoTime() }
            delay(MARK_FRAME_GAP_MS)
        }
    }
    val music = animateFloatAsState(if (playing) 1f else 0f, tween(MARK_SETTLE_MS), label = "markMusic")
    val glow = animateFloatAsState(if (loading) 1f else 0f, tween(MARK_SETTLE_MS), label = "markGlow")
    val dataIn = animateFloatAsState(if (levels != null) 1f else 0f, tween(400), label = "markLevels")
    val clock = remember(trackId) { TrackClock() }
    val shown = remember(trackId) { FloatArray(3) }
    val isPlaying by rememberUpdatedState(playing)
    val current by rememberUpdatedState(levels)
    val where by rememberUpdatedState(position)
    Canvas(Modifier.size(TaskbarLayout.MARK, 20.dp).testTag("taskbar-mark")) {
        val nanos = now.longValue
        val m = music.value
        val g = glow.value
        val unit = size.width / 18f // drawn on an 18-wide grid
        val cy = size.height / 2
        val t = nanos / 1_000_000_000.0
        val ms = if (m > 0f) clock.at(where(), isPlaying, nanos) else 0L
        val bars = current
        for (i in 0 until 3) {
            val rest = MarkRest[i] * unit
            val tallest = MarkMax[i] * unit
            val lowest = 4f * unit
            if (m > 0f) {
                val guess = 0.45f + 0.3f * sin(t * MarkSpeed[i] + i * 1.7).toFloat() + 0.2f * sin(t * MarkSpeed[i] * 1.618 + i).toFloat()
                val real = bars?.let { level(it, ms, i) } ?: guess
                val d = dataIn.value
                shown[i] = (guess + (real - guess) * d).coerceIn(0f, 1f)
            }
            val playingH = lowest + (tallest - lowest) * shown[i]
            val h = rest + (playingH - rest) * m
            val pulse = if (g > 0f) (0.5f + 0.5f * sin(t * 4.0 - i * 0.9).toFloat()) else 1f
            val alpha = MarkAlpha[i] * (1f - g + g * (0.35f + 0.65f * pulse))
            val x = (6.5f + i * 4.5f) * unit
            val w = 2f * unit
            drawRoundRect(
                color.copy(alpha = alpha),
                topLeft = Offset(x - w / 2, cy - h / 2),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2),
            )
        }
        drawCircle(color, radius = 2.2f * unit, center = Offset(2.2f * unit, cy))
    }
}

/** The loudest of the bands a bar stands for: the bass, the mids, the treble. */
private fun level(levels: Levels, ms: Long, bar: Int): Float {
    val (from, to) = MarkBands[bar]
    var top = 0f
    for (b in from..to) top = maxOf(top, levels.at(ms, b))
    return top
}

/** Where the track is now, between the player's reports (a few a second). */
private class TrackClock {
    private var reported = -1L
    private var at = 0L

    fun at(position: Long, playing: Boolean, nanos: Long): Long {
        if (position != reported) {
            reported = position
            at = nanos
        }
        return if (!playing) reported else reported + ((nanos - at) / 1_000_000).coerceIn(0L, 600L)
    }
}

// Heights on an 18-wide grid: at rest like the logo's waves, and the most they reach playing.
private val MarkRest = floatArrayOf(6f, 10f, 14f)
private val MarkMax = floatArrayOf(12f, 16f, 20f)
private val MarkAlpha = floatArrayOf(1f, 0.72f, 0.46f)
private val MarkSpeed = doubleArrayOf(7.1, 9.3, 11.7)
private val MarkBands = arrayOf(0 to 4, 6 to 11, 13 to Levels.BANDS - 1)
private const val MARK_FRAME_GAP_MS = 40L // plus the wait for the next refresh: ~20 a second
private const val MARK_SETTLE_MS = 350

/** A button like the taskbar's own: a faint square under the mouse. */
@Composable
private fun TaskbarButton(
    icon: ImageVector?,
    description: String?,
    size: Dp,
    ink: TaskbarInk,
    onClick: () -> Unit,
    content: @Composable () -> Unit = { Icon(icon!!, description, Modifier.size(18.dp), tint = ink.text) },
) {
    val source = remember { MutableInteractionSource() }
    val back by animateColorAsState(if (source.hovered()) ink.hover else Color.Transparent, Motion.quick(), label = "taskbarButton")
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(back)
            .tappable(pressed = 0.86f, source = source, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}
