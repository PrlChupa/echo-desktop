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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.awt.Rectangle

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
fun taskbarPlayerBounds(g: TaskbarGeometry, side: TaskbarSide): Rectangle? {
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
    if (room < TaskbarFit.MIN_WIDTH) return null
    val width = minOf(TaskbarFit.WIDTH, room)
    val x = if (atStart) from else to - width
    return Rectangle(x, bar.y, width, bar.height)
}

/** The taskbar's own ink: white on the dark taskbar, black on the light one. */
private class TaskbarInk(light: Boolean) {
    val text = if (light) Color.Black else Color.White
    val muted = text.copy(alpha = 0.6f)
    val hover = text.copy(alpha = if (light) 0.06f else 0.08f)
    val coverBack = text.copy(alpha = 0.12f)
}

/**
 * The player on the taskbar: the cover and the name (a click opens Echo), then previous,
 * play/pause and next. It has no background of its own, the taskbar shows through, so it looks
 * like a part of it. Draws nothing without a track.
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
) {
    val ink = remember(light) { TaskbarInk(light) }
    // Almost clear, not clear: a see-through pixel would let the click through to the taskbar.
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.01f)).testTag("taskbar-player")) {
        val track = state.current ?: return@BoxWithConstraints
        val cover = min(32.dp, maxHeight - 12.dp)
        val button = min(32.dp, maxHeight - 8.dp)
        Row(Modifier.fillMaxSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val source = remember { MutableInteractionSource() }
            val back by animateColorAsState(if (source.hovered()) ink.hover else Color.Transparent, Motion.quick(), label = "taskbarHover")
            Row(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(back)
                    .tappable(pressed = 0.98f, source = source, onClick = onOpen)
                    .padding(horizontal = 6.dp)
                    .testTag("taskbar-open"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AsyncImage(
                    model = track.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = Grayscale,
                    modifier = Modifier.size(cover).clip(RoundedCornerShape(6.dp)).background(ink.coverBack),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    Text(
                        track.title,
                        color = ink.text,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (track.artist.isNotBlank()) {
                        Text(track.artist, color = ink.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.width(2.dp))
            TaskbarButton(AppIcons.Previous, S.previous, button, ink, onPrevious)
            TaskbarButton(null, null, button, ink, onToggle) { PlayPauseGlyph(state, 18.dp, tint = ink.text) }
            TaskbarButton(AppIcons.Next, S.next, button, ink, onNext)
        }
    }
}

/** A button like the taskbar's own: a faint square under the mouse. */
@Composable
private fun TaskbarButton(
    icon: ImageVector?,
    description: String?,
    size: Dp,
    ink: TaskbarInk,
    onClick: () -> Unit,
    content: @Composable () -> Unit = { Icon(icon!!, description, Modifier.size(18.dp), tint = ink.text) },
) {
    val source = remember { MutableInteractionSource() }
    val back by animateColorAsState(if (source.hovered()) ink.hover else Color.Transparent, Motion.quick(), label = "taskbarButton")
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(6.dp))
            .background(back)
            .tappable(pressed = 0.86f, source = source, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content() }
}
