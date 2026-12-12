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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.asin
import kotlinx.coroutines.delay

/** What the "My wave" card shows. */
enum class WaveStatus { Idle, Loading, Playing, Paused }

/**
 * Echo's own mark set going: a dot in the middle sending arcs of sound out to both sides. Each
 * arc grows, flattens as it travels and fades at the edge while the next one leaves the dot, so
 * the picture loops without a seam. Slow at rest, quicker and brighter while the wave plays.
 */
@Composable
private fun WaveLines(playing: Boolean, modifier: Modifier = Modifier) {
    // Position in the loop, 0 until 1; one arc leaves the dot every 1/ARCS of it.
    var cycle by remember { mutableFloatStateOf(0f) }
    val energy by animateFloatAsState(if (playing) 1f else 0f, Motion.smooth(), label = "energy")
    val currentEnergy by rememberUpdatedState(energy)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            // Paused under test, like every endless animation.
            withInfiniteAnimationFrameNanos { now ->
                if (last != 0L) {
                    val perSecond = IDLE_LOOPS + (PLAYING_LOOPS - IDLE_LOOPS) * currentEnergy
                    cycle = (cycle + (now - last) / 1_000_000_000f * perSecond) % 1f
                }
                last = now
            }
            // About 30 frames a second: arcs this slow look the same at 60 or 144, and between
            // frames the window is not even asked to wake up.
            delay(FRAME_GAP_MS)
        }
    }
    Canvas(modifier) {
        val center = Offset(size.width / 2, size.height / 2)
        val reach = size.width / 2
        // Arcs never grow taller than this, so far out they flatten into gentle curves.
        val maxHalfHeight = size.height * 0.42f
        val dot = 7.dp.toPx()
        val thick = 3.dp.toPx()
        val thin = 1.dp.toPx()
        val brightness = 0.75f + 0.25f * energy
        for (k in 0 until ARCS) {
            val p = (cycle + k / ARCS.toFloat()) % 1f // 0 at the dot, 1 at the edge
            val r = dot * 2.2f + (reach - dot * 2.2f) * p
            // Eases in as it leaves the dot, fades out towards the edge.
            val alpha = brightness * (p / 0.08f).coerceAtMost(1f) * (1f - p) * (1f - p)
            if (alpha <= 0.01f) continue
            val half = Math.toDegrees(asin((maxHalfHeight / r).coerceAtMost(1f)).toDouble()).toFloat().coerceAtMost(MAX_HALF_SWEEP)
            val stroke = Stroke(width = thick + (thin - thick) * p, cap = StrokeCap.Round)
            val topLeft = Offset(center.x - r, center.y - r)
            val arcSize = Size(r * 2, r * 2)
            val color = Color.White.copy(alpha = alpha)
            drawArc(color, -half, half * 2, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
            drawArc(color, 180f - half, half * 2, useCenter = false, topLeft = topLeft, size = arcSize, style = stroke)
        }
        // The dot swells a little each time an arc leaves it.
        val sinceEmit = (cycle * ARCS) % 1f
        val pulse = 1f + (0.12f + 0.12f * energy) * (1f - sinceEmit).let { it * it * it }
        drawCircle(Color.White, radius = dot * pulse, center = center)
    }
}

private const val ARCS = 7
private const val MAX_HALF_SWEEP = 52f
private const val IDLE_LOOPS = 0.07f // a full loop in ~14 s at rest
private const val PLAYING_LOOPS = 0.14f
private const val FRAME_GAP_MS = 25L // plus the wait for the next screen refresh, ~1/30 s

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
