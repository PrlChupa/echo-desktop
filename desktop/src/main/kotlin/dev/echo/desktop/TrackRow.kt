package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track

/**
 * A track in a list. Click plays it; "Ещё" (shown under the mouse) or a right click opens [menu].
 * The playing track wears the level meter over its cover. [dimmed] is for what already played.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TrackRow(
    track: Track,
    playing: Boolean,
    onClick: () -> Unit,
    soundOn: Boolean = playing,
    dimmed: Boolean = false,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val hovered = source.hovered()
    val background by animateColorAsState(
        when {
            hovered || open -> Ink.Hover
            else -> Color.Transparent
        },
        Motion.quick(),
        label = "row",
    )
    val moreAlpha by animateFloatAsState(if (hovered || open) 1f else 0f, Motion.quick(), label = "more")

    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .onPointerEvent(PointerEventType.Press) { if (it.buttons.isSecondaryPressed) open = true }
            .tappable(pressed = 0.99f, source = source, onClick = onClick)
            .padding(start = 8.dp, end = 4.dp)
            .graphicsLayer { alpha = if (dimmed) 0.45f else 1f },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Artwork(track.thumbnail, 40.dp, corner = 6.dp)
            if (playing) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) { LevelMeter(soundOn, color = Color.White) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = MaterialTheme.typography.bodyLarge,
                color = Ink.Text,
                fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                track.artist,
                style = MaterialTheme.typography.bodyMedium,
                color = Ink.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(16.dp))
        Text(
            formatTime(track.durationSec),
            style = MaterialTheme.typography.bodyMedium.merge(Figures),
            color = Ink.Faint,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.graphicsLayer { alpha = moreAlpha }) {
            IconAction(AppIcons.MoreHorizontal, S.more) { open = true }
            EchoMenu(open, onDismiss = { open = false }) { menu { open = false } }
        }
    }
}
