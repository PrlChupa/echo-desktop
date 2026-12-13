package dev.echo.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.ContextMenuRepresentation
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.PlatformLocalization
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.rememberPopupPositionProviderAtPosition

/**
 * The right-click menu of text fields (cut, copy, paste, select all), drawn as Echo's own glass
 * instead of the plain white box Compose ships. It opens at the pointer, grows out of it, and
 * closes on a choice, a click elsewhere or Esc.
 */
object EchoContextMenu : ContextMenuRepresentation {

    /**
     * Compose has a newer text menu that ignores this one and can't be restyled yet; the classic
     * one, used here, asks [EchoContextMenu] to draw it. Call once, before the first window.
     */
    @OptIn(ExperimentalFoundationApi::class)
    fun install() {
        ComposeFoundationFlags.isNewContextMenuEnabled = false
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    override fun Representation(state: ContextMenuState, items: () -> List<ContextMenuItem>) {
        val status = state.status as? ContextMenuState.Status.Open ?: return
        val close = { state.status = ContextMenuState.Status.Closed }
        Popup(
            popupPositionProvider = rememberPopupPositionProviderAtPosition(positionPx = status.rect.center),
            onDismissRequest = close,
            properties = PopupProperties(focusable = true),
            onKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) {
                    close()
                    true
                } else {
                    false
                }
            },
        ) {
            // Grows out of the pointer: quick, so it never stands between the click and the choice.
            val grow = remember { Animatable(0f) }
            LaunchedEffect(Unit) { grow.animateTo(1f, Motion.quick()) }
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier
                    .graphicsLayer {
                        alpha = grow.value
                        val s = 0.94f + 0.06f * grow.value
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0f, 0f)
                    }
                    .shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.4f))
                    .glass(shape)
                    .width(IntrinsicSize.Max)
                    .widthIn(min = 168.dp)
                    .padding(5.dp)
                    .testTag("context-menu"),
            ) {
                items().forEach { item ->
                    MenuRow(item.label) {
                        close()
                        item.onClick()
                    }
                }
            }
        }
    }

    @Composable
    private fun MenuRow(label: String, onClick: () -> Unit) {
        val source = remember { MutableInteractionSource() }
        val background by animateColorAsState(if (source.hovered()) Ink.Hover else Color.Transparent, Motion.quick(), label = "menu-row")
        Box(
            Modifier
                .fillMaxWidth()
                .height(34.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(background)
                .tappable(pressed = 0.98f, source = source, onClick = onClick)
                .padding(horizontal = 12.dp)
                .testTag("context-$label"),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Ink.Text, maxLines = 1)
        }
    }
}

/** The menu's words in Echo's language, not the system's. */
class EchoLocalization(private val s: Strings) : PlatformLocalization {
    override val copy get() = s.copy
    override val cut get() = s.cut
    override val paste get() = s.paste
    override val selectAll get() = s.selectAll
}

/**
 * What goes into a one-line field: line breaks become spaces. Text copied from a chat or a page
 * often ends in a line break, and a one-line field then scrolls to that empty second line,
 * showing only the cursor. Spaces keep the length, so the cursor stays where the paste put it.
 */
fun oneLine(text: String): String =
    if (text.none { it == '\n' || it == '\r' || it == '\t' }) text
    else text.map { if (it == '\n' || it == '\r' || it == '\t') ' ' else it }.joinToString("")
