package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage

/** Side margins of a page, and how wide its text and cards may grow. */
val PagePadding = 40.dp
val PageMaxWidth = 1100.dp

/** A cover in black and white on a quiet surface (the surface shows while it loads). */
@Composable
fun Artwork(url: String?, size: Dp, modifier: Modifier = Modifier, corner: Dp = 8.dp) {
    // A cover that didn't load is asked for again, a few times: one dropped connection must not
    // leave a grey square for good.
    var attempt by remember(url) { mutableIntStateOf(0) }
    var failed by remember(url) { mutableStateOf(false) }
    LaunchedEffect(url, failed) {
        if (!failed || attempt >= 4) return@LaunchedEffect
        kotlinx.coroutines.delay(1500L * (attempt + 1))
        attempt++
        failed = false
    }
    Box(modifier.size(size).clip(RoundedCornerShape(corner)).background(Ink.SurfaceHigh)) {
        key(attempt) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                colorFilter = Grayscale,
                onError = { if (url != null) failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private val Resting = listOf(0.45f, 1f, 0.7f)

/** The signature: three bars that move only while sound is actually playing. */
@Composable
fun LevelMeter(playing: Boolean, modifier: Modifier = Modifier, color: Color = Ink.Text) {
    // The endless animation exists only while playing. Left running at rest it would redraw the
    // whole window on every screen refresh to draw bars that do not move.
    if (playing) {
        MovingBars(color, modifier)
    } else {
        Bars(color, modifier) { Resting[it] }
    }
}

/**
 * Three bars bobbing at their own pace. Full graphics draw them on every screen refresh, as
 * smooth as the rest of Echo. Light graphics step them about 9 times a second: each step redraws
 * the window, and on a weak computer that is what music playing costs most. Either way they rest
 * while the window can't be seen.
 */
@Composable
private fun MovingBars(color: Color, modifier: Modifier) {
    val onScreen = LocalOnScreen.current
    var ms by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    val lite = Graphics.lite
    LaunchedEffect(onScreen, lite) {
        if (!onScreen) return@LaunchedEffect
        while (true) {
            // Paused under test, like every endless animation.
            androidx.compose.animation.core.withInfiniteAnimationFrameNanos { ms = it / 1_000_000 }
            if (lite) kotlinx.coroutines.delay(METER_FRAME_LITE_MS)
        }
    }
    Bars(color, modifier) { i -> bob(ms + i * 90L, MeterPeriods[i]) }
}

/** Up and down between a quarter and full height, linearly, every [period] ms each way. */
internal fun bob(ms: Long, period: Int): Float {
    val phase = (ms % (2L * period)).toFloat() / period
    val up = if (phase <= 1f) phase else 2f - phase
    return 0.25f + 0.75f * up
}

private val MeterPeriods = intArrayOf(520, 380, 450)
private const val METER_FRAME_LITE_MS = 110L

@Composable
private fun Bars(color: Color, modifier: Modifier, level: (Int) -> Float) {
    Canvas(modifier.size(14.dp, 12.dp)) {
        val barWidth = size.width / 5
        for (i in 0 until 3) {
            // At rest the bars keep a shape of their own, so they never read as "⋯".
            val h = size.height * level(i)
            drawRoundRect(
                color = color,
                topLeft = Offset(i * barWidth * 2, size.height - h),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}

/** The page title, with room on the right for the page's own actions. */
@Composable
fun LargeTitle(text: String, subtitle: String? = null, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 32.dp, bottom = 20.dp), verticalAlignment = Alignment.Bottom) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.headlineLarge, color = Ink.Text)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Ink.Faint)
            }
        }
        trailing()
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleLarge,
        color = Ink.Text,
        modifier = modifier.padding(top = 40.dp, bottom = 16.dp),
    )
}

/** Primary (white) and secondary (raised) capsule buttons. */
@Composable
fun CapsuleButton(
    text: String,
    icon: ImageVector? = null,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    /** A primary button for something that can't be undone, like deleting: red instead of white. */
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered = source.hovered()
    val background by animateColorAsState(
        when {
            primary && danger -> if (hovered) Ink.Error.copy(alpha = 0.85f) else Ink.Error
            primary -> if (!hovered) Ink.Accent else if (Ink.palette.colored) lerp(Ink.Accent, Ink.Bright, 0.18f) else Ink.Bright
            hovered -> Ink.SurfaceHighest
            else -> Ink.SurfaceHigh
        },
        Motion.quick(),
        label = "capsule",
    )
    val content = (if (primary && danger) Color.White else if (primary) Ink.Background else Ink.Text).copy(alpha = if (enabled) 1f else 0.4f)
    Row(
        modifier
            .tappable(pressed = 0.95f, source = source, enabled = enabled, onClick = onClick)
            .clip(CircleShape)
            .background(background)
            .height(40.dp)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp), tint = content)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = content)
    }
}

/** A round icon button: the glyph only, with a soft disc under the mouse. */
@Composable
fun IconAction(
    icon: ImageVector,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    iconSize: Dp = 20.dp,
    tint: Color = Ink.Muted,
    pressed: Float = 0.86f,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val disc by animateColorAsState(if (source.hovered()) Ink.Hover else Color.Transparent, Motion.quick(), label = "disc")
    Box(
        modifier
            .size(size)
            .tappable(pressed = pressed, source = source, onClick = onClick)
            .clip(CircleShape)
            .background(disc),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(iconSize), tint = tint)
    }
}

/** "Ещё" button that opens a menu. */
@Composable
fun MoreMenu(
    modifier: Modifier = Modifier,
    tint: Color = Ink.Muted,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconAction(AppIcons.MoreHorizontal, S.more, tint = tint) { open = true }
        EchoMenu(open, onDismiss = { open = false }) { content { open = false } }
    }
}

/** A dropdown in the app's materials: raised surface, hairline, soft corners. */
@Composable
fun EchoMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        containerColor = Ink.SurfaceHigh,
        border = BorderStroke(0.75.dp, Ink.Hairline),
        shadowElevation = 16.dp,
        tonalElevation = 0.dp,
        content = content,
    )
}

@Composable
fun MenuItem(text: String, color: Color = Ink.Text, tag: String? = null, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyMedium) },
        onClick = onClick,
        colors = MenuDefaults.itemColors(textColor = color),
        modifier = Modifier.height(36.dp).padding(horizontal = 4.dp).clip(RoundedCornerShape(8.dp))
            .then(if (tag != null) Modifier.testTag(tag) else Modifier),
    )
}
