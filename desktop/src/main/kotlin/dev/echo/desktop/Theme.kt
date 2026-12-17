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
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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

/** Dark (true black, as on Android), light, or whatever Windows uses for apps. */
enum class ThemeMode { Dark, Light, System }

/** One neutral ramp. The only "accent" is the far end of it: white on dark, black on light. */
class Palette(
    val light: Boolean,
    val background: Color,
    val raised: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val surfaceHighest: Color,
    val hairline: Color,
    val hover: Color,
    val text: Color,
    val muted: Color,
    val faint: Color,
    val error: Color,
    /** The very end of the ramp: pure white on dark, pure black on light. */
    val bright: Color,
    /** What glass is tinted with, and its dense stand-in where nothing blurs. */
    val glassTint: Color,
    val glassSolid: Color,
    /** The light catching the top edge of glass. */
    val rim: Color,
) {
    companion object {
        val Dark = Palette(
            light = false,
            background = Color(0xFF000000),
            raised = Color(0xFF0C0C0D),
            surface = Color(0xFF151516),
            surfaceHigh = Color(0xFF1F1F21),
            surfaceHighest = Color(0xFF2A2A2C),
            hairline = Color(0x17FFFFFF),
            hover = Color(0x0FFFFFFF),
            text = Color(0xFFF5F5F7),
            muted = Color(0xFFA1A1A6),
            faint = Color(0xFF6C6C70),
            error = Color(0xFFE5706A),
            bright = Color.White,
            glassTint = Color(0xFF1C1C1F).copy(alpha = 0.52f),
            glassSolid = Color(0xEB121214),
            rim = Color.White,
        )

        /** Apple's light grey ramp: white paper, a slightly grey sidebar, near-black ink. */
        val Light = Palette(
            light = true,
            background = Color(0xFFFFFFFF),
            raised = Color(0xFFF5F5F7),
            surface = Color(0xFFF0F0F2),
            surfaceHigh = Color(0xFFE8E8ED),
            surfaceHighest = Color(0xFFDCDCE1),
            // As clear on white as the dark theme's white line is on black.
            hairline = Color(0x21000000),
            hover = Color(0x0A000000),
            text = Color(0xFF1D1D1F),
            muted = Color(0xFF6E6E73),
            faint = Color(0xFFA1A1A6),
            error = Color(0xFFD13B30),
            bright = Color.Black,
            glassTint = Color(0xFFF5F5F8).copy(alpha = 0.38f),
            glassSolid = Color(0xF2F0F0F4),
            rim = Color.White,
        )
    }
}

/**
 * The colors of the moment. Every value is read from state, so switching the theme redraws
 * whatever uses them: callers just write `Ink.Text`.
 */
object Ink {
    /** Chosen in settings. */
    var mode by mutableStateOf(ThemeMode.Dark)
    /** Whether Windows uses the light theme for apps; matters for [ThemeMode.System]. */
    var systemLight by mutableStateOf(false)

    val palette: Palette
        get() = when (mode) {
            ThemeMode.Dark -> Palette.Dark
            ThemeMode.Light -> Palette.Light
            ThemeMode.System -> if (systemLight) Palette.Light else Palette.Dark
        }

    val Background get() = palette.background
    val Raised get() = palette.raised
    val Surface get() = palette.surface
    val SurfaceHigh get() = palette.surfaceHigh
    val SurfaceHighest get() = palette.surfaceHighest
    val Hairline get() = palette.hairline
    /** A row or button under the mouse: a step up, not a color. */
    val Hover get() = palette.hover

    val Text get() = palette.text
    val Muted get() = palette.muted
    val Faint get() = palette.faint
    val Bright get() = palette.bright

    val Error get() = palette.error
}

private fun colorsOf(p: Palette) = (if (p.light) lightColorScheme() else darkColorScheme()).copy(
    primary = p.text,
    onPrimary = p.background,
    primaryContainer = p.surfaceHigh,
    onPrimaryContainer = p.text,
    secondary = p.muted,
    onSecondary = p.background,
    secondaryContainer = p.surfaceHigh,
    onSecondaryContainer = p.text,
    tertiary = p.muted,
    background = p.background,
    onBackground = p.text,
    surface = p.surface,
    onSurface = p.text,
    surfaceVariant = p.surface,
    onSurfaceVariant = p.muted,
    surfaceContainerLowest = p.background,
    surfaceContainerLow = p.raised,
    surfaceContainer = p.surfaceHigh,
    surfaceContainerHigh = p.surfaceHigh,
    surfaceContainerHighest = p.surfaceHighest,
    surfaceTint = Color.Transparent,
    outline = p.surfaceHighest,
    outlineVariant = p.hairline,
    error = p.error,
    onError = p.background,
    scrim = if (p.light) Color(0x66000000) else Color(0xB3000000),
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
fun EchoTheme(content: @Composable () -> Unit) {
    // Follows Windows switching between light and dark while Echo runs.
    val systemDark = isSystemInDarkTheme()
    LaunchedEffect(systemDark) { Ink.systemLight = !systemDark }
    val palette = Ink.palette
    val colors = remember(palette) { colorsOf(palette) }
    MaterialTheme(colorScheme = colors, typography = Type) {
        // Right-click menus of text fields: Echo's glass, in Echo's language.
        val words = S
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.foundation.LocalContextMenuRepresentation provides EchoContextMenu,
            androidx.compose.ui.platform.LocalLocalization provides remember(words) { EchoLocalization(words) },
            content = content,
        )
    }
}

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
    /** Ambient changes nobody asked for (the cover's color behind the player): unhurried, no edge. */
    fun <T> slow(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = stiffness(0.75f))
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

/** "3 трека" or "3 tracks", in the language of the moment. */
fun tracksLabel(n: Int): String = S.tracks(n)
