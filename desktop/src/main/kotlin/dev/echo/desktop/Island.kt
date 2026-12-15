package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The island: a small black player at the top of the screen while Echo is in the background,
 * like the one on a phone. It rests as a small pill, shows the new track for a moment when one
 * starts, and opens under the mouse with the controls.
 */
object Island {
    /** Shown at all (a setting). */
    var on by mutableStateOf(true)
}

/** The island's three sizes, smallest first. */
enum class IslandShape(val width: Dp, val height: Dp, val corner: Dp) {
    /** At rest: the cover and the moving bars. */
    Rest(196.dp, 36.dp, 18.dp),
    /** A new track: its name for a few seconds. */
    Peek(320.dp, 44.dp, 22.dp),
    /** Under the mouse: the cover, the name, progress and the buttons. */
    Open(380.dp, 148.dp, 30.dp),
}

/** Which size the island takes: open under the mouse, else peeking at a new track, else at rest. */
fun islandShape(hovered: Boolean, peeking: Boolean): IslandShape = when {
    hovered -> IslandShape.Open
    peeking -> IslandShape.Peek
    else -> IslandShape.Rest
}

/**
 * The island itself, drawn at [width] × [height] (animated by the caller between the sizes of
 * [IslandShape]) with the content of [shape]. Always black, whatever the theme.
 */
@Composable
fun IslandPill(
    state: PlayerState,
    player: Player?,
    shape: IslandShape,
    width: Dp,
    height: Dp,
    corner: Dp,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Stub: the real content comes in its own change.
    Box(modifier.size(width, height).clip(RoundedCornerShape(corner)).background(Color.Black))
}
