package dev.echo.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
}

val LocalScrub = staticCompositionLocalOf { ScrubState() }

/** Blurs and dims this layer while the scrubber is dragged; springs back when it's let go. */
@Composable
fun Modifier.scrubFocus(): Modifier {
    val scrubbing = LocalScrub.current.preview != null
    val radius by animateDpAsState(if (scrubbing) 24.dp else 0.dp, Motion.smooth(), label = "scrubBlur")
    val dim by animateFloatAsState(if (scrubbing) 0.45f else 0f, Motion.smooth(), label = "scrubDim")
    return this
        .then(if (radius > 0.5.dp) Modifier.blur(radius) else Modifier)
        .drawWithContent {
            drawContent()
            if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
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
                    "$sign${formatTime(kotlin.math.abs(delta))}  ·  из ${formatTime(length / 1000)}",
                    style = MaterialTheme.typography.titleMedium.merge(Figures),
                    color = Ink.Muted,
                )
            }
        }
    }
}
