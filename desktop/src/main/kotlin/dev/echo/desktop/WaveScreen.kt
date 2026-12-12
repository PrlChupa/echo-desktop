package dev.echo.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What the "My wave" card shows. */
enum class WaveStatus { Idle, Loading, Playing, Paused }

/** Strands of light turning like a whisk: slowly at rest, faster and wider while the wave plays. */
@Composable
private fun WaveLines(playing: Boolean, modifier: Modifier = Modifier) {
    var phase by remember { mutableFloatStateOf(0f) }
    // Always alive, like a looping picture: a slow turn at rest, livelier and taller while
    // music plays. Speed eases between the two instead of jumping.
    val amplitude by animateFloatAsState(if (playing) 1f else 0.85f, Motion.smooth(), label = "amp")
    val speed by animateFloatAsState(if (playing) 1.8f else 0.8f, Motion.smooth(), label = "speed")
    val currentSpeed by rememberUpdatedState(speed)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            // Paused under test, like every endless animation.
            withInfiniteAnimationFrameNanos { now ->
                // At most 60 frames a second: a slow turn looks the same at 144, for less than half
                // the work. Frames in between change nothing, so nothing is redrawn.
                if (last == 0L) {
                    last = now
                } else if (now - last >= FRAME_NANOS) {
                    // Everything drawn depends on the phase only through whole turns, so wrapping
                    // it keeps the loop seamless and the floats precise however long Echo runs.
                    phase = (phase + (now - last) / 1_000_000_000f * currentSpeed) % TURN
                    last = now
                }
            }
        }
    }
    // One path per shade instead of a call per segment: a strand's segments are sorted by how
    // much they face you, and each shade is stroked once.
    val paths = remember { Array(SHADES) { Path() } }
    Canvas(modifier) {
        // A whisk seen from the side: strands wound around the horizontal axis, pinched at
        // both ends, the whole thing turning. Each strand is a 3D helix projected flat; the
        // part facing you is bright and thick, the part turned away fades and thins, so the
        // turning reads as depth rather than as lines sliding sideways.
        paths.forEach { it.reset() }
        val mid = size.height / 2
        val radius = size.height * 0.36f * amplitude
        for (i in 0 until STRANDS) {
            val offset = i * TURN / STRANDS
            var shade = -1
            var px = 0f
            var py = mid
            for (step in 1..STEPS) {
                val t = step / STEPS.toFloat()
                // Pinched at the ends, full in the middle; breathes a little as it turns.
                val envelope = sin(PI.toFloat() * t)
                val r = radius * envelope * (1f + 0.12f * sin(t * 6f + phase + i))
                val angle = TWIST * (t - 0.5f) + phase + offset
                val x = t * size.width
                val y = mid + r * cos(angle)
                val depth = (sin(angle) + 1f) / 2f // 0 = far side, 1 = facing you
                val s = (depth * SHADES).toInt().coerceAtMost(SHADES - 1)
                if (s != shade) {
                    paths[s].moveTo(px, py)
                    shade = s
                }
                paths[s].lineTo(x, y)
                px = x
                py = y
            }
        }
        val thick = 2.6f.dp.toPx()
        val thin = 0.8f.dp.toPx()
        for (s in 0 until SHADES) {
            val depth = (s + 0.5f) / SHADES
            drawPath(
                paths[s],
                Color.White.copy(alpha = 0.08f + 0.92f * depth * depth),
                style = Stroke(width = thin + (thick - thin) * depth, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}

private const val TURN = 2 * PI.toFloat()
private const val TWIST = 1.7f * PI.toFloat() // how far a strand winds from one end to the other
private const val STRANDS = 6
private const val STEPS = 72
private const val SHADES = 8
private const val FRAME_NANOS = 16_000_000L

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WaveScreen(
    status: WaveStatus,
    message: String?,
    onStart: () -> Unit,
    onToggle: () -> Unit,
    recent: List<Track>,
    artists: List<String>,
    onPlayRecent: (Track, List<Track>) -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp),
    ) {
        Column(Modifier.widthIn(max = PageMaxWidth)) {
            Spacer(Modifier.height(32.dp))
            WaveCard(status, onStart, onToggle)
            message?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted, modifier = Modifier.padding(top = 16.dp))
            }

        }

        if (recent.isNotEmpty()) {
            SectionTitle("Недавно")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp), contentPadding = PaddingValues(end = 8.dp)) {
                items(recent, key = { it.id }) { track -> RecentTile(track) { onPlayRecent(track, recent) } }
            }
        }

        Column(Modifier.widthIn(max = PageMaxWidth)) {
            if (artists.isNotEmpty()) {
                SectionTitle("Твои исполнители")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    artists.forEach {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Ink.Text,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Ink.Surface)
                                .border(0.75.dp, Ink.Hairline, CircleShape)
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

/** The hero: lines that breathe with the music, what the wave is, one action. */
@Composable
private fun WaveCard(status: WaveStatus, onStart: () -> Unit, onToggle: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Ink.Raised)
            .border(0.75.dp, Ink.Hairline, shape),
    ) {
        WaveLines(
            playing = status == WaveStatus.Playing,
            modifier = Modifier.fillMaxWidth().height(200.dp).padding(horizontal = 8.dp),
        )
        Column(Modifier.padding(start = 32.dp, end = 32.dp, bottom = 32.dp)) {
            Text("Моя волна", style = MaterialTheme.typography.headlineLarge, color = Ink.Text)
            Spacer(Modifier.height(8.dp))
            Text(
                "Похожее на то, что ты дослушиваешь. Пропущенное сразу больше не попадётся",
                style = MaterialTheme.typography.bodyLarge,
                color = Ink.Muted,
                modifier = Modifier.widthIn(max = 640.dp),
            )
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when (status) {
                    WaveStatus.Idle -> CapsuleButton("Слушать", AppIcons.Play, primary = true, onClick = onStart)
                    WaveStatus.Loading -> {
                        CapsuleButton("Подбираю", AppIcons.Play, primary = true, enabled = false) {}
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Ink.Muted)
                    }
                    WaveStatus.Playing -> {
                        CapsuleButton("Пауза", AppIcons.Pause, primary = true, onClick = onToggle)
                        CapsuleButton("Заново", onClick = onStart)
                    }
                    WaveStatus.Paused -> {
                        CapsuleButton("Продолжить", AppIcons.Play, primary = true, onClick = onToggle)
                        CapsuleButton("Заново", onClick = onStart)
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
