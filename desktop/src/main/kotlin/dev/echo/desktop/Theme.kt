package dev.echo.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Black-and-white palette, as on Android. */
object Ink {
    val Background = Color.Black
    val Bar = Color(0xFF111111)
    val Card = Color(0xFF1C1C1E)
    val Line = Color(0xFF3A3A3C)
    val Text = Color.White
    val Muted = Color(0xFF8E8E93)
    val Error = Color(0xFFFF453A)
}

private val Colors = darkColorScheme(
    background = Ink.Background,
    surface = Ink.Card,
    surfaceContainer = Ink.Card,
    surfaceContainerHigh = Ink.Card,
    primary = Ink.Text,
    onPrimary = Ink.Background,
    onBackground = Ink.Text,
    onSurface = Ink.Text,
    onSurfaceVariant = Ink.Muted,
    outline = Ink.Line,
)

@Composable
fun EchoTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Colors, content = content)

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
