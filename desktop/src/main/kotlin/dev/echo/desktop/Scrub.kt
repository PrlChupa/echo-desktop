package dev.echo.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * Where the time scrubber is being dragged to. While it is, everything behind steps out of
 * focus and the time you'd land on fills the middle, large, so you can aim at a second.
 */
class ScrubState {
    /** 0..1 along the track while dragging; null otherwise. */
    var preview by mutableStateOf<Float?>(null)
    var lengthMs by mutableLongStateOf(0L)
    /** Where playback was when the drag began, to show how far it moves. */
    var fromMs by mutableLongStateOf(0L)

    val targetMs: Long get() = ((preview ?: 0f) * lengthMs).toLong()

    /** The volume level while it's being changed, from any control; null once it settles. */
    var volume by mutableStateOf<Int?>(null)
    /** True while the volume bar is held: the level stays up until it's let go. */
    var volumeHeld by mutableStateOf(false)
    /** Bumped on every change, so the hide timer starts over. */
    var volumeTouch by mutableLongStateOf(0L)

    fun showVolume(level: Int, held: Boolean = false) {
        volume = level
        volumeHeld = held
        volumeTouch++
    }

    /** Anything that takes the page out of focus. */
    val focused: Boolean get() = preview != null || volume != null
}

val LocalScrub = staticCompositionLocalOf { ScrubState() }

/** How long the volume level stays up after the last change. */
private const val VOLUME_LINGER_MS = 900L

/** Puts the volume level away a moment after it stops changing (unless the bar is still held). */
@Composable
fun VolumeAutoHide(scrub: ScrubState) {
    LaunchedEffect(scrub.volumeTouch, scrub.volumeHeld) {
        if (scrub.volume != null && !scrub.volumeHeld) {
            delay(VOLUME_LINGER_MS)
            scrub.volume = null
        }
    }
}

/**
 * Blurs and dims this layer while the scrubber is dragged or the volume changes; springs back after.
 * [overPicture]: something moves behind it, so only what is drawn dims, not the whole rectangle.
 */
@Composable
fun Modifier.scrubFocus(overPicture: Boolean = false): Modifier {
    val scrubbing = LocalScrub.current.focused
    val radius by animateDpAsState(if (scrubbing) 24.dp else 0.dp, Motion.smooth(), label = "scrubBlur")
    val dim by animateFloatAsState(if (scrubbing) 0.45f else 0f, Motion.smooth(), label = "scrubDim")
    if (overPicture) return this
        .then(if (radius > 0.5.dp) Modifier.blur(radius, BlurredEdgeTreatment.Unbounded) else Modifier)
        .then(if (dim > 0f) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier)
        .drawWithContent {
            drawContent()
            if (dim > 0f) drawRect(Ink.Background.copy(alpha = dim), blendMode = BlendMode.SrcAtop)
        }
    return this
        .then(if (radius > 0.5.dp) Modifier.blur(radius) else Modifier)
        .drawWithContent {
            drawContent()
            if (dim > 0f) drawRect(Ink.Background.copy(alpha = dim))
        }
}

/** The large time in the middle while scrubbing: where you'll land, and how far that is. */
@Composable
fun ScrubReadout(modifier: Modifier = Modifier) {
    val scrub = LocalScrub.current
    // Kept while fading out, so the numbers don't blank before they're gone.
    var last by remember { mutableLongStateOf(0L) }
    var from by remember { mutableLongStateOf(0L) }
    var length by remember { mutableLongStateOf(0L) }
    if (scrub.preview != null) {
        last = scrub.targetMs
        from = scrub.fromMs
        length = scrub.lengthMs
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            scrub.preview != null,
            enter = fadeIn(Motion.quick()) + scaleIn(Motion.quick(), initialScale = 0.92f),
            exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.96f),
        ) {
            Column(Modifier.semantics { testTag = "scrub-readout" }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    formatTime(last / 1000),
                    style = MaterialTheme.typography.displayLarge.merge(Figures).copy(
                        fontSize = 112.sp, lineHeight = 112.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-3).sp,
                    ),
                    color = Ink.Text,
                )
                Spacer(Modifier.height(8.dp))
                val delta = (last - from) / 1000
                val sign = if (delta >= 0) "+" else "−"
                Text(
                    "$sign${formatTime(kotlin.math.abs(delta))}  ·  ${S.ofLength(formatTime(length / 1000))}",
                    style = MaterialTheme.typography.titleMedium.merge(Figures),
                    color = Ink.Muted,
                )
            }
        }
        VolumeReadout(scrub)
    }
}

/** The large volume level over the blurred page: the number, and a bar that fills to it. */
@Composable
private fun VolumeReadout(scrub: ScrubState) {
    var last by remember { mutableIntStateOf(0) }
    scrub.volume?.let { last = it }
    AnimatedVisibility(
        scrub.volume != null && scrub.preview == null,
        enter = fadeIn(Motion.quick()) + scaleIn(Motion.quick(), initialScale = 0.92f),
        exit = fadeOut(Motion.quick()) + scaleOut(Motion.quick(), targetScale = 0.96f),
    ) {
        Column(Modifier.semantics { testTag = "volume-readout" }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "$last",
                style = MaterialTheme.typography.displayLarge.merge(Figures).copy(
                    fontSize = 112.sp, lineHeight = 112.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-3).sp,
                ),
                color = if (last == 0) Ink.Muted else Ink.Text,
            )
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when {
                        last == 0 -> AppIcons.VolumeOff
                        last < 50 -> AppIcons.VolumeDown
                        else -> AppIcons.VolumeUp
                    },
                    contentDescription = null,
                    tint = Ink.Muted,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                val level by animateFloatAsState(last / 100f, Motion.quick(), label = "volumeLevel")
                Canvas(Modifier.width(200.dp).height(6.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Ink.Text.copy(alpha = 0.16f), cornerRadius = r)
                    if (level > 0f) drawRoundRect(Ink.Accent, size = Size(size.width * level, size.height), cornerRadius = r)
                }
            }
        }
    }
}
