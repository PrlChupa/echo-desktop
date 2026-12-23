package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.asComposePaint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.unit.Dp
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
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Frosted: titles scroll by right under the bar's own text, so they must melt into soft light.
 * On light the blur is smaller, or a white page under white glass would leave no glass to see.
 */
private fun frostOf(p: Palette) = HazeBlurStyle {
    blurRadius(if (p.light) 20.dp else 28.dp)
    backgroundColor(p.background)
    colorEffects(listOf(HazeColorEffect.tint(p.glassTint)))
    noiseFactor(0.03f)
}

/**
 * The outer edge. On dark it is light catching the top edge and fading down; on light it is the
 * same edge in ink: darkest along the top, fading down, so the capsule is outlined like on dark.
 */
private fun rimOf(p: Palette) = if (p.light) {
    Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.22f), Color.Black.copy(alpha = 0.08f)))
} else {
    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.06f)))
}

/** The specular line just inside the edge: bright along the top, gone by the middle. */
private fun highlightOf(p: Palette) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (p.light) 0.9f else 0.16f),
    0.55f to Color.Transparent,
)

/**
 * Light pooled along the top, a faint shade at the bottom, so the clear pane reads as a curved
 * piece of glass rather than a flat tint. One neutral, no hue.
 */
private fun sheenOf(p: Palette) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (p.light) 0.3f else 0.06f),
    0.45f to Color.Transparent,
    1f to Color.Black.copy(alpha = if (p.light) 0.04f else 0.12f),
)

/**
 * Clear glass, or frosted over [frost] (the content to blur). Clear: what lies underneath stays sharp and shows through a thin tint, enough
 * for the text on it to read over a bright cover. [rim] draws the bright edge; bars that touch
 * the window edge skip it. Light graphics use the dense pane instead.
 * The mouse never passes through it to what lies underneath.
 */
@Composable
fun Modifier.glass(shape: Shape = RectangleShape, rim: Boolean = true, frost: HazeState? = null): Modifier {
    val palette = Ink.palette
    val rimBrush = remember(palette) { rimOf(palette) }
    val sheen = remember(palette) { sheenOf(palette) }
    val highlight = remember(palette) { highlightOf(palette) }
    val style = remember(palette) { frostOf(palette) }
    val pane = when {
        Graphics.lite -> clip(shape).background(palette.glassSolid)
        // Balanced blurs a smaller copy and scales it up: it looks the same and costs a fraction.
        frost != null -> clip(shape).hazeBlur(input = HazeInput.Sources(frost), style = style, performanceMode = HazePerformanceMode.Balanced)
        else -> clip(shape).background(palette.glassTint)
    }
    val lit = pane
        .background(sheen)
        .drawWithCache {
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

/**
 * A shadow under a see-through pane with rounded [corner]s: only outside of it, all the way around.
 * The system's own expects something solid on top and leaves a box without shadow showing at the corners.
 */
fun Modifier.softShadow(corner: Dp, alpha: Float): Modifier = drawWithCache {
    val r = CornerRadius(corner.toPx())
    val pane = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), r)) }
    val drop = 5.dp.toPx()
    val paint = org.jetbrains.skia.Paint().apply {
        isAntiAlias = true
        maskFilter = org.jetbrains.skia.MaskFilter.makeBlur(org.jetbrains.skia.FilterBlurMode.NORMAL, 9.dp.toPx())
    }.asComposePaint().apply { color = Color.Black.copy(alpha = alpha) }
    onDrawBehind {
        clipPath(pane, ClipOp.Difference) {
            drawIntoCanvas { it.drawRoundRect(0f, drop, size.width, size.height + drop, r.x, r.y, paint) }
        }
    }
}
