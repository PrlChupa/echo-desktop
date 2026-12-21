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
import androidx.compose.foundation.basicMarquee
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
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
fun taskbarPlayerBounds(g: TaskbarGeometry, side: TaskbarSide, onOtherSide: Boolean = false): Rectangle? {
    // The chosen side first; when it's too crowded (many buttons, a full tray), the other one,
    // rather than the player quietly vanishing. Once moved over, it comes back only with a
    // button's worth to spare: Echo's own button coming and going mustn't toss it to and fro.
    val other = if (side == TaskbarSide.Left) TaskbarSide.Right else TaskbarSide.Left
    val slack = if (onOtherSide) TaskbarFit.BUTTON else 0
    return boundsOn(g, side, slack) ?: boundsOn(g, other)
}

private fun boundsOn(g: TaskbarGeometry, side: TaskbarSide, slack: Int = 0): Rectangle? {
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
    if (room < TaskbarFit.MIN_WIDTH + slack) return null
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
 * The player on the taskbar: a living waveform, which plays along with the music, and the name (a
 * click on either opens Echo), then previous, play/pause and next. Every part has a set width,
 * so the buttons stay put from track to track; a name too long for its room ends in "…" and,
 * under the mouse, slowly runs by. It has no background of its own, the taskbar shows through,
 * so it looks like a part of it. [alignEnd]: against the clock, should there be room to spare.
 *
 * The waveform moves with the track's [levels] at [position] (a guess of its own until they are
 * read), and only while playing, shown ([active]) and with full graphics. Draws nothing
 * without a track.
 *
 * Another app's media ([app], its name) shows the same way, with the app's name after the
 * artist and a calmer waveform (there are no levels to follow); a button the app can't do is dimmed.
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
    app: String? = null,
    canPrevious: Boolean = true,
    canNext: Boolean = true,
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
                    light = light,
                    moving = taskbarMarkMoves(state, active, Graphics.lite),
                    playing = state.playing && !state.loading && !Graphics.lite,
                    loading = state.loading && !Graphics.lite,
                    trackId = track.id,
                    levels = levels,
                    position = position,
                    calm = app != null,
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
                    val second = listOfNotNull(track.artist.takeIf { it.isNotBlank() }, app).joinToString(" · ")
                    if (second.isNotEmpty()) {
                        Text(second, color = ink.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = run)
                    }
                }
            }
            Spacer(Modifier.width(TaskbarLayout.GAP))
            TaskbarButton(AppIcons.Previous, S.previous, button, ink, onPrevious, enabled = canPrevious)
            TaskbarButton(null, null, button, ink, onToggle) { PlayPauseGlyph(state, 18.dp, tint = ink.text) }
            TaskbarButton(AppIcons.Next, S.next, button, ink, onNext, enabled = canNext)
        }
    }
}

/** The taskbar player's fixed parts. At [TaskbarFit.WIDTH] the name block gets exactly [NAME_BLOCK]. */
internal object TaskbarLayout {
    val PADDING = 4.dp
    val GAP = 4.dp
    val BUTTON = 32.dp
    val NAME_BLOCK = (TaskbarFit.WIDTH - 4 * 2 - 32 * 3 - 4).dp
    val MARK = 30.dp
    val MARK_HEIGHT = 24.dp
    val MARK_GAP = 8.dp
}

/** Whether the mark asks for frames: playing or loading, on screen, with full graphics. */
internal fun taskbarMarkMoves(state: PlayerState, active: Boolean, lite: Boolean): Boolean =
    active && !lite && state.current != null && (state.playing || state.loading)

/**
 * A living waveform: thin strokes around a centre line, tall in the middle and flat at both
 * ends, in the taskbar's ink with a soft glow. Playing, the track's levels move it (bass in the
 * middle, treble towards the ends), smoothed so it flows; at rest it is a calm low line; loading,
 * a soft light runs along it. Frames (~20 a second) are asked for only while [moving], and only
 * the drawing reads them, so the rest of the player isn't recomposed.
 */
@Composable
private fun EchoMark(
    color: Color,
    light: Boolean,
    moving: Boolean,
    playing: Boolean,
    loading: Boolean,
    trackId: String,
    levels: Levels?,
    position: () -> Long,
    calm: Boolean = false,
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
    val wave = remember(trackId) { LivingWave() }
    val isPlaying by rememberUpdatedState(playing)
    val current by rememberUpdatedState(levels)
    val where by rememberUpdatedState(position)
    // On a light taskbar the glow is a faint shadow, never a smudge.
    val haze = if (light) WaveGlowLight else WaveGlowDark
    Spacer(
        Modifier.size(TaskbarLayout.MARK, TaskbarLayout.MARK_HEIGHT).testTag("taskbar-mark").drawWithCache {
            // Made once per size: the strokes' path (refilled each frame) and the three pens.
            val n = LivingWave.STROKES
            val pitch = size.width / n
            val stroke = pitch * 0.55f
            val cy = size.height / 2
            val tallest = size.height - stroke * 2.5f // room for the glow at the top and bottom
            val path = Path()
            val pens = Array(3) { Stroke(stroke + pitch * WaveGlowWidth[it], cap = StrokeCap.Round) }
            onDrawBehind {
                val nanos = now.longValue
                val m = music.value
                val g = glow.value
                if (m > 0f) wave.step(nanos, current, clock.at(where(), isPlaying, nanos), dataIn.value, calm)
                val run = ((nanos / 1_000_000_000.0 * 0.7) % 1.6 - 0.3).toFloat() // where the loading light is
                path.reset()
                for (i in 0 until n) {
                    val x = (i + 0.5f) / n
                    val shimmer = if (g > 0f) exp(-((x - run) / 0.16f).let { it * it }) else 0f
                    val v = LivingWave.REST + (wave.level[i] - LivingWave.REST) * m
                    val h = tallest * (LivingWave.taper[i] * v + 0.22f * g * shimmer)
                    val cx = (i + 0.5f) * pitch
                    path.moveTo(cx, cy - h / 2)
                    path.lineTo(cx, cy + h / 2)
                }
                // Glow first (two wide faint passes), then the crisp strokes on top; dimmer while loading.
                val ink = 1f - 0.35f * g
                drawPath(path, color.copy(alpha = ink * haze[0]), style = pens[0])
                drawPath(path, color.copy(alpha = ink * haze[1]), style = pens[1])
                drawPath(path, color.copy(alpha = ink), style = pens[2])
            }
        },
    )
}

/**
 * The waveform's motion, kept apart from the drawing: one smoothed level per stroke, 0..1,
 * pulled towards the music (or, before the levels are read, towards a gentle guess) a bit each
 * frame so it flows rather than jitters.
 */
internal class LivingWave {
    val level = FloatArray(STROKES) { REST }
    private var last = 0L

    /**
     * Moves on to [nanos]: the track at [ms], with [levels] faded in by [dataIn] (0..1).
     * [calm]: no levels will come (another app's media), so the guess is slower and lower.
     */
    fun step(nanos: Long, levels: Levels?, ms: Long, dataIn: Float, calm: Boolean = false) {
        // The first frame only starts the clock: a new track grows out of the calm line.
        val dt = if (last == 0L) 0.0 else (nanos - last) / 1e9
        last = nanos
        if (dt <= 0.0) return
        val pull = (1.0 - exp(-dt.coerceAtMost(0.25) / SMOOTH_SECONDS)).toFloat()
        val t = nanos / 1e9 * (if (calm) 0.6 else 1.0)
        val swing = if (calm) 0.5f else 1f
        for (i in 0 until STROKES) {
            val x = (i + 0.5f) / STROKES
            val guess = (if (calm) 0.4f else 0.5f) +
                swing * (0.28f * sin(t * 2.3 + x * 7).toFloat() + 0.18f * sin(t * 3.7 - x * 11 + 1).toFloat())
            val real = levels?.let { bandsAt(it, ms, i) } ?: guess
            // Never quite flat while playing: a quiet passage is a low ripple, not a dotted line.
            val target = FLOOR + (1f - FLOOR) * (guess + (real - guess) * dataIn).coerceIn(0f, 1f)
            level[i] += (target - level[i]) * pull
        }
    }

    /** Bass in the middle, treble towards the ends; the halves a band apart, so it isn't a mirror. */
    private fun bandsAt(levels: Levels, ms: Long, i: Int): Float {
        val x = (i + 0.5f) / STROKES
        val fromMiddle = kotlin.math.abs(2 * x - 1)
        val band = ((fromMiddle * (Levels.BANDS - 3)).toInt() + if (x > 0.5f) 1 else 0).coerceIn(0, Levels.BANDS - 2)
        return maxOf(levels.at(ms, band), levels.at(ms, band + 1))
    }

    companion object {
        const val STROKES = 13
        /** How calm the line is at rest. */
        const val REST = 0.3f
        private const val FLOOR = 0.12f
        private const val SMOOTH_SECONDS = 0.09

        /** How tall each stroke may be: full in the middle, nearly nothing at the ends. */
        val taper = FloatArray(STROKES) { sin(PI * (it + 0.5) / STROKES).pow(2).toFloat() }
    }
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

// Glow passes: how much wider than a stroke (in stroke pitches) and how strong; the last is the stroke.
private val WaveGlowWidth = floatArrayOf(1.6f, 0.7f, 0f)
private val WaveGlowDark = floatArrayOf(0.10f, 0.22f)
private val WaveGlowLight = floatArrayOf(0.04f, 0.09f)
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
    enabled: Boolean = true,
    content: @Composable () -> Unit = {
        Icon(icon!!, description, Modifier.size(18.dp), tint = if (enabled) ink.text else ink.text.copy(alpha = 0.3f))
    },
) {
    val source = remember { MutableInteractionSource() }
    val hover = source.hovered() && enabled
    val back by animateColorAsState(if (hover) ink.hover else Color.Transparent, Motion.quick(), label = "taskbarButton")
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(back)
            .tappable(pressed = 0.86f, source = source, enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}
