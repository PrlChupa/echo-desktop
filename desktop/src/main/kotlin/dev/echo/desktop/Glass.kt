package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.chrisbanes.haze.blur.hazeBlur

/** The content layer that glass surfaces blur. */
val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

private fun glassStyle(p: Palette) = HazeBlurStyle {
    blurRadius(28.dp)
    backgroundColor(p.background)
    colorEffects(listOf(HazeColorEffect.tint(p.glassTint)))
    noiseFactor(0.04f)
}

/** Light catching the top edge of the material, fading toward the bottom. */
private fun rimOf(p: Palette) = if (p.light) {
    Brush.verticalGradient(listOf(Color.White, Color.Black.copy(alpha = 0.08f)))
} else {
    Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.05f)))
}

/**
 * The sheen of liquid glass: a soft light pooled along the top of the material and gone by its
 * middle, so the surface reads as a thick, curved piece of glass rather than a flat tint.
 */
private fun sheenOf(p: Palette) = Brush.verticalGradient(
    0f to Color.White.copy(alpha = if (p.light) 0.55f else 0.07f),
    0.5f to Color.Transparent,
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
    val clipped = clip(shape)
    val material = if (haze != null) {
        clipped.hazeBlur(input = HazeInput.Sources(haze), style = style)
    } else {
        clipped.background(palette.glassSolid)
    }
    val lit = material.background(sheen)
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
