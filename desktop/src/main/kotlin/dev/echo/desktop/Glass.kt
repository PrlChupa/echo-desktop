package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.blur.hazeBlur

/** The content layer that glass surfaces blur. */
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

/**
 * On light the blur is smaller and the tint thinner: frosted white over a white page is just
 * white, so the covers underneath have to keep their shapes to show there is glass at all.
 */
private fun glassStyle(p: Palette) = HazeBlurStyle {
    blurRadius(if (p.light) 14.dp else 28.dp)
    backgroundColor(p.background)
    colorEffects(listOf(HazeColorEffect.tint(p.glassTint)))
    noiseFactor(0.04f)
}

/**
 * The outer edge. On dark it is light catching the top edge and fading down; on light it is the
 * same edge in ink: darkest along the top, fading down, so the capsule is outlined like on dark.
 */
private fun rimOf(p: Palette) = if (p.light) {
    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Black.copy(alpha = 0.16f)))
} else {
    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.05f)))
}

/** The specular line just inside the edge: bright along the top, gone by the middle. */
private fun highlightOf(p: Palette) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (p.light) 1f else 0.22f),
    0.55f to Color.Transparent,
)

/**
 * The body of liquid glass: light pooled along the top, a faint shade at the bottom, so the
 * surface reads as a thick, curved piece of glass rather than a flat tint.
 */
private fun sheenOf(p: Palette) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (p.light) 0.55f else 0.07f),
    0.4f to Color.Transparent,
    1f to Color.Black.copy(alpha = if (p.light) 0.06f else 0.18f),
)

/**
 * Frosted glass over whatever scrolls underneath. Without a haze source (tests, previews)
 * it falls back to a dense tint. [rim] draws the bright edge; bars that touch the window edge skip it.
 * The mouse never passes through it to what lies underneath.
 */
@Composable
fun Modifier.glass(shape: Shape = RectangleShape, rim: Boolean = true): Modifier {
    val haze = LocalHaze.current
    val palette = Ink.palette
    val style = remember(palette) { glassStyle(palette) }
    val rimBrush = remember(palette) { rimOf(palette) }
    val sheen = remember(palette) { sheenOf(palette) }
    val highlight = remember(palette) { highlightOf(palette) }
    val clipped = clip(shape)
    val material = if (haze != null) {
        // Balanced blurs a smaller copy of what's underneath and scales it up: a blur hides the
        // lost detail anyway, and the video card does a fraction of the work.
        clipped.hazeBlur(input = HazeInput.Sources(haze), style = style, performanceMode = HazePerformanceMode.Balanced)
    } else {
        clipped.background(palette.glassSolid)
    }
    val lit = material.background(sheen).drawWithCache {
        // A second, inner outline, one step in from the edge: the light inside the glass.
        val inset = 1.5.dp.toPx()
        val outline = shape.createOutline(Size(size.width - inset * 2, size.height - inset * 2), layoutDirection, this)
        val stroke = Stroke(1.dp.toPx())
        onDrawBehind { translate(inset, inset) { drawOutline(outline, highlight, style = stroke) } }
    }
    val edged = if (rim) lit.border(1.dp, rimBrush, shape) else lit
    return edged.solidToPointer()
}

/**
 * The glass looks see-through but must not be to the mouse: without this, a click or hover on
 * an empty spot of the player bar reached the cover under it and started that track.
 * Taking the pointer here stops it at this layer; the buttons inside still get it first.
 */
fun Modifier.solidToPointer(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope { while (true) awaitPointerEvent() }
}
