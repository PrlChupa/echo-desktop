package dev.echo.desktop

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.asin
import kotlinx.coroutines.delay

/** What the "My wave" card shows. */
enum class WaveStatus { Idle, Loading, Playing, Paused }

/**
 * Echo's own mark set going: a dot in the middle sending arcs of sound out to both sides. Each
 * arc grows, flattens as it travels and fades at the edge while the next one leaves the dot, so
 * the picture loops without a seam.
 *
 * When music starts the dot and its arcs drop out of the picture and a wide equalizer rises in its place,
 * bass in the middle and treble towards the edges, moving with the track's own [levels] at the
 * moment playing now. When the music stops the bars sink and the dot and arcs rise back.
 */
@Composable
private fun WaveLines(
    sounding: Boolean,
    positionMs: Long,
    levels: Levels?,
    modifier: Modifier = Modifier,
) {
    // Position in the loop, 0 until 1; one arc leaves the dot every 1/ARCS of it.
    var cycle by remember { mutableFloatStateOf(0f) }
    // Frame time, so the bars are redrawn while they move.
    var now by remember { mutableLongStateOf(0L) }
    // 0: the dot and its arcs; 1: the equalizer. Linear here, the curves are drawn below.
    val music by animateFloatAsState(if (sounding) 1f else 0f, tween(MORPH_MS, easing = LinearEasing), label = "music")
    val dataIn by animateFloatAsState(if (levels != null) 1f else 0f, tween(400), label = "levels")
    val currentMusic by rememberUpdatedState(music)
    val clock = rememberPlaybackClock(positionMs, sounding)
    val onScreen = LocalOnScreen.current
    LaunchedEffect(onScreen) {
        // Minimized or in the tray: no frames at all until the window is back.
        if (!onScreen) return@LaunchedEffect
        var last = 0L
        while (true) {
            // Paused under test, like every endless animation.
            withInfiniteAnimationFrameNanos { frame ->
                if (last != 0L) {
                    cycle = (cycle + (frame - last) / 1_000_000_000f * IDLE_LOOPS) % 1f
                }
                last = frame
                now = System.nanoTime()
            }
            // The bars follow the beat, so they get every other screen refresh; the arcs alone
            // are slow enough for about 30 a second, and the window can sleep in between.
            delay(
                when {
                    Graphics.lite -> if (currentMusic > 0f) EQ_FRAME_GAP_LITE_MS else FRAME_GAP_LITE_MS
                    else -> if (currentMusic > 0f) EQ_FRAME_GAP_MS else FRAME_GAP_MS
                },
            )
        }
    }
    // Clipped, so what falls leaves through the bottom edge instead of crossing the text.
    Canvas(modifier.clipToBounds()) {
        val center = Offset(size.width / 2, size.height / 2)
        val dot = 7.dp.toPx()
        val calm = 1f - music

        // Arcs never grow taller than this, so far out they flatten into gentle curves.
        val maxHalfHeight = size.height * 0.42f
        val thick = 3.dp.toPx()
        // Far enough down for anything here to leave the picture (it's clipped to its bounds).
        val fallTo = size.height / 2 + maxHalfHeight + thick

        // When the music starts the mark drops as one: the dot and its arcs fall together,
        // faster and faster like a weight, the outer arcs a moment after the inner ones. When it
        // stops they rise back the same way.
        fun fall(lag: Float): Float = ((music - lag) / DROP_PART).coerceIn(0f, 1f).let { it * it }

        if (calm > 0f) {
            val reach = size.width / 2
            val thin = 1.dp.toPx()
            for (k in 0 until ARCS) {
                val p = (cycle + k / ARCS.toFloat()) % 1f // 0 at the dot, 1 at the edge
                val dropped = fall(ARC_LAG * p)
                if (dropped >= 1f) continue
                val r = dot * 2.2f + (reach - dot * 2.2f) * p
                // Eases in as it leaves the dot, fades out towards the edge.
                val alpha = 0.75f * (1f - dropped) * (p / 0.08f).coerceAtMost(1f) * (1f - p) * (1f - p)
                if (alpha <= 0.01f) continue
                val half = Math.toDegrees(asin((maxHalfHeight / r).coerceAtMost(1f)).toDouble()).toFloat().coerceAtMost(MAX_HALF_SWEEP)
                val stroke = Stroke(width = thick + (thin - thick) * p, cap = StrokeCap.Round)
                val topLeft = Offset(center.x - r, center.y - r + dropped * fallTo)
                val arcSize = Size(r * 2, r * 2)
                val color = Ink.Text.copy(alpha = alpha)
                drawArc(color, -half, half * 2, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
                drawArc(color, 180f - half, half * 2, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
            }
        }

        val drop = fall(0f)
        if (drop < 1f) {
            val sinceEmit = (cycle * ARCS) % 1f
            val pulse = 1f + 0.12f * (1f - sinceEmit).let { it * it * it } * calm
            drawCircle(Ink.Text.copy(alpha = 1f - drop), radius = dot * pulse, center = Offset(center.x, center.y + drop * fallTo))
        }

        // The equalizer rises once the dot is gone, from the middle out.
        val rise = ((music - DROP_PART * 0.6f) / (1f - DROP_PART * 0.6f)).coerceIn(0f, 1f)
        if (rise > 0f) {
            val bands = Levels.BANDS
            val count = bands * 2
            val span = size.width * 0.86f
            val step = span / count
            val barWidth = step * 0.56f
            val tallest = size.height * 0.9f
            val ms = clock(now)
            val t = now / 1_000_000_000.0
            for (i in 0 until count) {
                // Mirrored: the bass in the middle, the treble at both edges.
                val band = if (i < bands) bands - 1 - i else i - bands
                val fromMiddle = kotlin.math.abs(i - (count - 1) / 2f) / (count / 2f)
                // Bars reach full height from the middle out, a little later towards the edges.
                val grow = ((rise - fromMiddle * 0.35f) / 0.65f).coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) * (1f - it) }
                if (grow <= 0f) continue
                // Until the track's levels are read, a low, slow sway says "listening".
                val waiting = 0.08f + 0.07f * kotlin.math.sin(t * 2.2 + band * 0.7).toFloat()
                val real = levels?.at(ms, band) ?: 0f
                val level = waiting + (real - waiting) * dataIn
                val h = (barWidth + (tallest - barWidth) * level) * grow
                val x = center.x - span / 2 + step * i + (step - barWidth) / 2
                drawRoundRect(
                    Ink.Text.copy(alpha = (0.45f + 0.55f * level) * grow),
                    topLeft = Offset(x, center.y - h / 2),
                    size = Size(barWidth, h.coerceAtLeast(barWidth * grow)),
                    cornerRadius = CornerRadius(barWidth / 2),
                )
            }
        }
    }
}

/**
 * Where the track is right now, between the player's reports: it tells the time a few times a
 * second, the bars need it every frame. Counts on from the last report while [running].
 */
@Composable
private fun rememberPlaybackClock(positionMs: Long, running: Boolean): (nowNanos: Long) -> Long {
    val at = remember { longArrayOf(0L, 0L) } // position, and when it was reported
    if (at[0] != positionMs) {
        at[0] = positionMs
        at[1] = System.nanoTime()
    }
    val isRunning by rememberUpdatedState(running)
    return { nowNanos ->
        if (!isRunning || at[1] == 0L) at[0]
        else at[0] + ((nowNanos - at[1]) / 1_000_000).coerceIn(0L, MAX_EXTRAPOLATE_MS)
    }
}

private const val ARCS = 7
private const val MAX_HALF_SWEEP = 52f
private const val IDLE_LOOPS = 0.07f // a full loop in ~14 s
private const val FRAME_GAP_MS = 25L // plus the wait for the next screen refresh, ~1/30 s
private const val EQ_FRAME_GAP_MS = 4L // ~1/50 s and up
private const val MORPH_MS = 900
// Light graphics: ~20 a second for the arcs, ~30 for the bars.
private const val FRAME_GAP_LITE_MS = 45L
private const val EQ_FRAME_GAP_LITE_MS = 28L
/** Share of the change spent on the fall of the dot and each arc. */
private const val DROP_PART = 0.4f
/** The outermost arc starts falling this much of the change after the dot. */
private const val ARC_LAG = 0.12f
/** The player reports at least this often; past it, the clock waits for the next report. */
private const val MAX_EXTRAPOLATE_MS = 600L

@Composable
fun WaveScreen(
    status: WaveStatus,
    message: String?,
    onStart: () -> Unit,
    onToggle: () -> Unit,
    recent: List<Track>,
    onPlayRecent: (Track, List<Track>) -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
    sounding: Boolean = false,
    positionMs: Long = 0L,
    levels: Levels? = null,
    showHint: Boolean = true,
    /** "Your mixes", under the wave card (see Mixes.kt). */
    mixes: @Composable () -> Unit = {},
) {
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .smoothWheel(scroll)
                .verticalScroll(scroll)
                .padding(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp),
        ) {
            Column(Modifier.widthIn(max = PageMaxWidth)) {
                Spacer(Modifier.height(32.dp))
                WaveCard(status, onStart, onToggle, sounding, positionMs, levels, showHint)
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted, modifier = Modifier.padding(top = 16.dp))
                }

            }

            mixes()

            if (recent.isNotEmpty()) {
                SectionTitle(S.recently)
                val row = rememberLazyListState()
                // Grab a cover and pull the row along; let go and it coasts.
                LazyRow(
                    Modifier.dragToScroll(row).testTag("recent-row"),
                    state = row,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(end = 8.dp),
                ) {
                    items(recent, key = { it.id }) { track -> RecentTile(track) { onPlayRecent(track, recent) } }
                }
                GlassScrollbar(rememberScrollbarAdapter(row), Modifier.padding(top = 6.dp), vertical = false, tag = "recent-scrollbar")
            }

        }
        PageScrollbar(rememberScrollbarAdapter(scroll), bottomInset)
    }
}

/** The hero: lines that breathe with the music, what the wave is, one action. */
@Composable
private fun WaveCard(
    status: WaveStatus,
    onStart: () -> Unit,
    onToggle: () -> Unit,
    sounding: Boolean,
    positionMs: Long,
    levels: Levels?,
    showHint: Boolean,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Ink.Raised)
            .border(0.75.dp, Ink.Hairline, shape),
    ) {
        WaveLines(
            sounding = sounding,
            positionMs = positionMs,
            levels = levels,
            modifier = Modifier.fillMaxWidth().height(200.dp).padding(horizontal = 8.dp),
        )
        Column(Modifier.padding(start = 32.dp, end = 32.dp, bottom = 32.dp)) {
            Text(S.myWave, style = MaterialTheme.typography.headlineLarge, color = Ink.Text)
            // How the wave works, for the first few launches; after that it's known.
            if (showHint) {
                Spacer(Modifier.height(8.dp))
                Text(
                    S.waveHint,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Ink.Muted,
                    modifier = Modifier.widthIn(max = 640.dp),
                )
            }
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (status) {
                    WaveStatus.Idle -> CapsuleButton(S.listen, AppIcons.Play, primary = true, onClick = onStart)
                    WaveStatus.Loading -> {
                        CapsuleButton(S.picking, AppIcons.Play, primary = true, enabled = false) {}
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Ink.Muted)
                    }
                    WaveStatus.Playing -> {
                        CapsuleButton(S.pause, AppIcons.Pause, primary = true, onClick = onToggle)
                        CapsuleButton(S.again, onClick = onStart)
                    }
                    WaveStatus.Paused -> {
                        CapsuleButton(S.resume, AppIcons.Play, primary = true, onClick = onToggle)
                        CapsuleButton(S.again, onClick = onStart)
                    }
                }
            }
        }
    }
}

/** A cover with its title; under the mouse a play disc rises in the corner. */
@Composable
private fun RecentTile(track: Track, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered = source.hovered()
    Column(Modifier.width(168.dp).tappable(pressed = 0.97f, source = source, onClick = onClick)) {
        Box {
            Artwork(track.thumbnail, 168.dp, corner = 12.dp)
            PlayDisc(hovered, Modifier.align(Alignment.BottomEnd).padding(10.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            track.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Ink.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            track.artist,
            style = MaterialTheme.typography.bodySmall,
            color = Ink.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The play disc that rises over a cover under the mouse. */
@Composable
private fun PlayDisc(visible: Boolean, modifier: Modifier) {
    AnimatedVisibility(
        visible,
        modifier = modifier,
        enter = fadeIn(Motion.quick()) + scaleIn(Motion.lively(), initialScale = 0.7f),
        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.7f),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Ink.Text), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Play, null, Modifier.size(22.dp), tint = Ink.Background)
        }
    }
}
