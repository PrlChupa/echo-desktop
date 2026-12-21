package dev.echo.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindow
import androidx.compose.ui.window.rememberDialogState
import androidx.compose.ui.window.WindowPosition
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.SystemTray
import java.awt.TrayIcon
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.SwingUtilities

/** Lets the app pop a Windows notification from the tray icon. */
class TrayHandle {
    internal var icon: TrayIcon? = null

    fun notify(title: String, text: String) {
        icon?.displayMessage(title, text, TrayIcon.MessageType.NONE)
    }
}

/**
 * The tray icon with Echo's own menu. Windows' tray menu (AWT PopupMenu) is a grey system list
 * that can't be styled, so the icon is plain AWT and a right click opens a small borderless
 * Echo window above the taskbar instead.
 */
@Composable
fun EchoTray(
    icon: Painter,
    tooltip: String,
    handle: TrayHandle,
    state: PlayerState?,
    player: Player?,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
) {
    if (!SystemTray.isSupported()) return
    var menuAt by remember { mutableStateOf<Point?>(null) }
    val open by rememberUpdatedState(onOpen)

    // One icon for the whole run. Made again, Windows would drop it from the tray and add it
    // back a moment later; so a new painter or tooltip only updates it in place.
    val tray = remember { SystemTray.getSystemTray() }
    fun image(painter: Painter): java.awt.Image {
        // Compose's own image is already multi-resolution: it redraws the vector at whatever
        // pixel size Windows asks for. Wrapping it in another multi-resolution image made
        // Windows draw a black box instead.
        val px = tray.trayIconSize
        return painter.toAwtImage(Density(1f), LayoutDirection.Ltr, Size(px.width.toFloat(), px.height.toFloat()))
    }
    val trayIcon = remember {
        TrayIcon(image(icon), tooltip).apply {
            isImageAutoSize = true
            addMouseListener(object : MouseAdapter() {
                override fun mouseReleased(e: MouseEvent) {
                    if (e.isPopupTrigger || SwingUtilities.isRightMouseButton(e)) {
                        menuAt = e.locationOnScreen
                    } else if (SwingUtilities.isLeftMouseButton(e)) {
                        menuAt = null
                        open()
                    }
                }
            })
        }
    }
    DisposableEffect(trayIcon) {
        tray.add(trayIcon)
        handle.icon = trayIcon
        onDispose {
            handle.icon = null
            tray.remove(trayIcon)
        }
    }
    val shownIcon = remember { java.util.concurrent.atomic.AtomicReference(icon) }
    SideEffect {
        if (shownIcon.getAndSet(icon) !== icon) trayIcon.image = image(icon)
        if (trayIcon.toolTip != tooltip) trayIcon.toolTip = tooltip
    }

    menuAt?.let { at ->
        TrayMenuWindow(at, state, player, onDismiss = { menuAt = null }, onOpen = { menuAt = null; onOpen() }, onQuit = onQuit)
    }
}

private val MenuWidth = 260.dp
private val Shadow = 16.dp // transparent margin around the card, so its shadow has room

private fun menuHeight(withTrack: Boolean): Dp =
    TrayMenuPadding * 2 + (if (withTrack) NowPlayingHeight + TransportHeight + DividerHeight else 0.dp) + ItemHeight * 2

@Composable
private fun TrayMenuWindow(
    at: Point,
    state: PlayerState?,
    player: Player?,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onQuit: () -> Unit,
) {
    val withTrack = player != null && state?.current != null
    val size = DpSize(MenuWidth + Shadow * 2, menuHeight(withTrack) + Shadow * 2)
    // Above the cursor and to its left, as Windows' own tray menus open, kept on screen.
    val screen = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    val x = (at.x - size.width.value + Shadow.value).coerceIn(screen.x.toFloat(), (screen.x + screen.width) - size.width.value)
    val y = (at.y - size.height.value + Shadow.value).coerceIn(screen.y.toFloat(), (screen.y + screen.height) - size.height.value + Shadow.value)

    // A dialog, not a frame: no taskbar button of its own.
    DialogWindow(
        onCloseRequest = onDismiss,
        state = rememberDialogState(position = WindowPosition(x.dp, y.dp), size = size),
        title = "Echo",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        onKeyEvent = { if (it.key == Key.Escape) onDismiss(); false },
    ) {
        // A click anywhere else takes focus away: the menu closes, like a real one.
        DisposableEffect(window) {
            val listener = object : WindowAdapter() {
                override fun windowLostFocus(e: WindowEvent) = onDismiss()
            }
            window.addWindowFocusListener(listener)
            window.toFront()
            window.requestFocus()
            onDispose { window.removeWindowFocusListener(listener) }
        }
        EchoTheme {
            Box(Modifier.padding(Shadow)) {
                TrayMenu(state, player, onOpen, onQuit)
            }
        }
    }
}

private val TrayMenuPadding = 6.dp
private val NowPlayingHeight = 60.dp
private val TransportHeight = 48.dp
private val DividerHeight = 13.dp
private val ItemHeight = 36.dp

/** The card itself: what's playing, the transport, then Open and Quit. Also drawn by ScreenshotTest. */
@Composable
fun TrayMenu(state: PlayerState?, player: Player?, onOpen: () -> Unit, onQuit: () -> Unit) {
    // Opens the way a macOS menu does: a quick fade and a slight scale from where it was called.
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, Motion.quick()) }
    val shape = RoundedCornerShape(14.dp)
    Column(
        Modifier
            .width(MenuWidth)
            .graphicsLayer {
                alpha = appear.value
                val s = 0.96f + 0.04f * appear.value
                scaleX = s
                scaleY = s
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 1f)
            }
            .shadow(16.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(Ink.SurfaceHigh)
            .border(BorderStroke(0.75.dp, Ink.Hairline), shape)
            .padding(TrayMenuPadding),
    ) {
        val track = state?.current
        if (player != null && track != null) {
            Row(
                Modifier.fillMaxWidth().height(NowPlayingHeight).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(track.thumbnail, 44.dp, corner = 6.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.bodyMedium, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, style = MaterialTheme.typography.bodySmall, color = Ink.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(
                Modifier.fillMaxWidth().height(TransportHeight),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconAction(AppIcons.Previous, S.previous, size = 40.dp, iconSize = 24.dp, tint = Ink.Text) { player.previous() }
                Spacer(Modifier.width(12.dp))
                PlayDisc(state) { player.toggle() }
                Spacer(Modifier.width(12.dp))
                IconAction(AppIcons.Next, S.next, size = 40.dp, iconSize = 24.dp, tint = Ink.Text) { player.next() }
            }
            Box(Modifier.fillMaxWidth().height(DividerHeight), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(Ink.Hairline))
            }
        }
        TrayItem(S.openEcho, AppIcons.Wave, onOpen)
        TrayItem(S.quit, AppIcons.Close, onQuit)
    }
}

@Composable
private fun PlayDisc(state: PlayerState, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(40.dp).tappable(pressed = 0.86f, source = source, onClick = onClick).clip(CircleShape).background(Ink.Text),
        contentAlignment = Alignment.Center,
    ) {
        PlayPauseGlyph(state, 22.dp, tint = Ink.Background)
    }
}

@Composable
private fun TrayItem(text: String, icon: ImageVector, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hover by animateColorAsState(if (source.hovered()) Ink.Hover else Color.Transparent, Motion.quick(), label = "hover")
    Row(
        Modifier
            .fillMaxWidth()
            .height(ItemHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(hover)
            .tappable(pressed = 0.98f, source = source, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = Ink.Muted)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Ink.Text)
    }
}
