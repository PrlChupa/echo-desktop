package dev.echo.desktop

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.pow

/** One neutral ramp, true black at the bottom, as on Android. The only "accent" is white. */
object Ink {
    val Background = Color(0xFF000000)
    val Raised = Color(0xFF0C0C0D)
    val Surface = Color(0xFF151516)
    val SurfaceHigh = Color(0xFF1F1F21)
    val SurfaceHighest = Color(0xFF2A2A2C)
    val Hairline = Color(0x17FFFFFF)
    /** A row or button under the mouse: a step up, not a color. */
    val Hover = Color(0x0FFFFFFF)

    val Text = Color(0xFFF5F5F7)
    val Muted = Color(0xFFA1A1A6)
    val Faint = Color(0xFF6C6C70)

    val Error = Color(0xFFE5706A)
}

private val Colors = darkColorScheme(
    primary = Ink.Text,
    onPrimary = Ink.Background,
    primaryContainer = Ink.SurfaceHigh,
    onPrimaryContainer = Ink.Text,
    secondary = Ink.Muted,
    onSecondary = Ink.Background,
    secondaryContainer = Ink.SurfaceHigh,
    onSecondaryContainer = Ink.Text,
    tertiary = Ink.Muted,
    background = Ink.Background,
    onBackground = Ink.Text,
    surface = Ink.Surface,
    onSurface = Ink.Text,
    surfaceVariant = Ink.Surface,
    onSurfaceVariant = Ink.Muted,
    surfaceContainerLowest = Ink.Background,
    surfaceContainerLow = Ink.Raised,
    surfaceContainer = Ink.SurfaceHigh,
    surfaceContainerHigh = Ink.SurfaceHigh,
    surfaceContainerHighest = Ink.SurfaceHighest,
    surfaceTint = Color.Transparent,
    outline = Ink.SurfaceHighest,
    outlineVariant = Ink.Hairline,
    error = Ink.Error,
    onError = Ink.Background,
    scrim = Color(0xB3000000),
)

/** Size-specific tracking: tight on large titles, neutral on body, a touch open on small labels. */
private val Type = Typography().let { t ->
    t.copy(
        displaySmall = t.displaySmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.8).sp),
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.6).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 0.sp),
        titleSmall = t.titleSmall.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.sp),
        bodyLarge = t.bodyLarge.copy(fontSize = 15.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodyMedium = t.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.sp),
        bodySmall = t.bodySmall.copy(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.2.sp),
        labelSmall = t.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.3.sp),
    )
}

/** Tabular figures, so times don't jitter while they count. */
val Figures = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun EchoTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, typography = Type, content = content)

/**
 * Springs in Apple's terms: damping ratio (1 = no overshoot) and response in seconds.
 * Bounce only where something follows momentum or answers a deliberate action.
 */
object Motion {
    private fun stiffness(response: Float) = (2 * PI / response).pow(2).toFloat()

    fun <T> smooth(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = stiffness(0.38f))
    fun <T> quick(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = stiffness(0.22f))
    fun <T> sheet(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.86f, stiffness = stiffness(0.34f))
    fun <T> lively(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.72f, stiffness = stiffness(0.4f))
    fun <T> press(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = stiffness(0.1f))
}

/**
 * A click target without Material's ripple: it shrinks the moment the button goes down and
 * springs back on release. [source] also reports hover, for callers that light up under the mouse.
 */
@Composable
fun Modifier.tappable(
    pressed: Float = 0.96f,
    source: MutableInteractionSource = remember { MutableInteractionSource() },
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val isPressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (isPressed) pressed else 1f,
        if (isPressed) Motion.press() else Motion.lively(),
        label = "press",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.clickable(source, indication = null, enabled = enabled, onClick = onClick)
}

@Composable
fun MutableInteractionSource.hovered(): Boolean = collectIsHoveredAsState().value

/** Covers are shown in black and white, like everything else. */
val Grayscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

fun formatTime(sec: Long): String = "%d:%02d".format(sec / 60, sec % 60)

/** "1 трек", "3 трека", "5 треков". */
fun tracksLabel(n: Int): String {
    val word = when {
        n % 100 in 11..14 -> "треков"
        n % 10 == 1 -> "трек"
        n % 10 in 2..4 -> "трека"
        else -> "треков"
    }
    return "$n $word"
}
