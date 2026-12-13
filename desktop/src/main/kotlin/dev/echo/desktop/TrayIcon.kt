package dev.echo.desktop

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import java.util.concurrent.TimeUnit

/**
 * The Echo mark alone, without the tile, filling the whole square: like the other tray icons,
 * a single-color glyph. Drawn as vectors so it stays sharp at 16, 20 or 24 px.
 * Heavier lines and brighter outer rings than on the app icon, or it thins out at 16 px.
 */
class EchoMarkPainter(private val color: Color) : Painter() {
    override val intrinsicSize: Size = Size.Unspecified

    override fun DrawScope.onDraw() {
        // In the Android vector (108 units) the mark spans x 35..77.5 and y 25.5..82.5.
        // The thicker stroke widens the mark by 1.5 units on each side.
        val s = minOf(size.width / 45.5f, size.height / 60f)
        val ox = size.width / 2 - 56.25f * s
        val oy = size.height / 2 - 54f * s
        drawCircle(color, radius = 7f * s, center = Offset(ox + 41f * s, oy + 54f * s))
        val stroke = Stroke(width = 6.5f * s, cap = StrokeCap.Round)
        listOf(14f to 1f, 24f to 0.75f, 34f to 0.5f).forEach { (r, alpha) ->
            drawArc(
                color.copy(alpha = alpha),
                startAngle = -50f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(ox + (41f - r) * s, oy + (54f - r) * s),
                size = Size(2 * r * s, 2 * r * s),
                style = stroke,
            )
        }
    }
}

/** True when Windows draws its taskbar light, so the tray glyph has to be dark. */
fun windowsTaskbarIsLight(): Boolean = runCatching {
    val process = ProcessBuilder(
        "reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "SystemUsesLightTheme",
    ).redirectErrorStream(true).start()
    val out = process.inputStream.bufferedReader().readText()
    process.waitFor(3, TimeUnit.SECONDS)
    out.contains("0x1")
}.getOrDefault(false)

/** True when Windows uses the light theme for apps (Settings → Personalization → Colors). */
fun windowsAppsAreLight(): Boolean = runCatching {
    val process = ProcessBuilder(
        "reg", "query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", "/v", "AppsUseLightTheme",
    ).redirectErrorStream(true).start()
    val out = process.inputStream.bufferedReader().readText()
    process.waitFor(3, TimeUnit.SECONDS)
    out.contains("0x1")
}.getOrDefault(false)
