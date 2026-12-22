package dev.echo.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxWidth
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.pow

/**
 * The player bar's clear glass over the worst a page can put under it: a pure white cover,
 * pure black, and a loud pattern. The text on it must still read, and the pattern must stay
 * sharp (no blur). Pictures go to build/screenshots.
 */
@OptIn(ExperimentalTestApi::class)
class GlassLookTest {
    @After
    fun reset() {
        Ink.mode = ThemeMode.Dark
        Graphics.lite = false
    }

    private fun lum(rgb: Int): Double {
        fun ch(c: Int) = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(rgb shr 16 and 255) + 0.7152 * ch(rgb shr 8 and 255) + 0.0722 * ch(rgb and 255)
    }

    private fun contrast(a: Double, b: Double) = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

    private fun Color.rgb() = ((red * 255).toInt() shl 16) or ((green * 255).toInt() shl 8) or (blue * 255).toInt()

    private fun look(name: String, mode: ThemeMode, lite: Boolean) = runDesktopComposeUiTest(960, 200) {
        Ink.mode = mode
        Graphics.lite = lite
        setContent {
            EchoTheme {
                Box(Modifier.fillMaxSize()) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(320.dp).fillMaxHeight().background(Color.White))
                        Box(Modifier.width(320.dp).fillMaxHeight().background(Color.Black))
                        Canvas(Modifier.width(320.dp).fillMaxHeight()) {
                            drawRect(Color(0xFFFF7A1E))
                            for (i in 0 until 8) drawCircle(Color(0xFF1E5AFF), 22.dp.toPx(), Offset(i * 44.dp.toPx(), (i % 3) * 60.dp.toPx() + 30.dp.toPx()))
                            var y = 0f
                            while (y < size.height) {
                                drawRect(Color.White, Offset(0f, y), Size(size.width, 3.dp.toPx()))
                                y += 16.dp.toPx()
                            }
                        }
                    }
                    Row(
                        Modifier.align(Alignment.Center).padding(horizontal = 12.dp).height(72.dp)
                            .glass(RoundedCornerShape(36.dp)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(3) {
                            Column(Modifier.width(312.dp).padding(start = 60.dp), verticalArrangement = Arrangement.Center) {
                                Text("Get Lucky", style = MaterialTheme.typography.titleSmall, color = Ink.Text)
                                Text("Daft Punk", style = MaterialTheme.typography.bodySmall, color = Ink.Muted)
                            }
                        }
                    }
                }
            }
        }
        val img = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
        ImageIO.write(img, "png", File(File("build/screenshots").apply { mkdirs() }, "$name.png"))

        // The glass right beside the text, over white and over black.
        val scale = img.width / 960.0
        val y = (100 * scale).toInt()
        val overWhite = lum(img.getRGB((40 * scale).toInt(), y))
        val overBlack = lum(img.getRGB((360 * scale).toInt(), y))
        val text = lum(Ink.Text.rgb())
        val muted = lum(Ink.Muted.rgb())
        val worst = if (Ink.palette.light) overBlack else overWhite
        println("$name: text ${"%.1f".format(contrast(text, worst))}:1, muted ${"%.1f".format(contrast(muted, worst))}:1 on the worst cover")
        assertTrue("$name: text must read on the worst cover", contrast(text, worst) >= 4.5)
        // On the page itself (black on dark, white on light) the artist line reads easily.
        val usual = if (Ink.palette.light) overWhite else overBlack
        assertTrue("$name: secondary text on the usual page", contrast(muted, usual) >= 4.0)
        // Clear, not frosted: what lies underneath keeps its full range.
        if (!lite) assertTrue("$name: the page shows through", kotlin.math.abs(overWhite - overBlack) > 0.08)
    }

    @Test fun dark() = look("40-glass-dark", ThemeMode.Dark, lite = false)
    @Test fun light() = look("41-glass-light", ThemeMode.Light, lite = false)
    @Test fun darkLite() = look("42-glass-dark-lite", ThemeMode.Dark, lite = true)
    @Test fun lightLite() = look("43-glass-light-lite", ThemeMode.Light, lite = true)

    /** The player bar over a list: rows of text underneath melt into an even tone. */
    private fun frosted(name: String, mode: ThemeMode) = runDesktopComposeUiTest(960, 200) {
        Ink.mode = mode
        setContent {
            EchoTheme {
                val page = rememberHazeState()
                Box(Modifier.fillMaxSize().background(Ink.Background)) {
                    Column(Modifier.fillMaxSize().hazeSource(page)) {
                        repeat(10) { Text("порезы на руках speed up FORTUNA 812 and elox1m ".repeat(3), style = MaterialTheme.typography.titleSmall, color = Ink.Text, maxLines = 1) }
                    }
                    Row(
                        Modifier.align(Alignment.Center).padding(horizontal = 12.dp).height(72.dp).fillMaxWidth()
                            .glass(RoundedCornerShape(36.dp), frost = page),
                    ) {}
                }
            }
        }
        val img = onAllNodes(isRoot())[0].captureToImage().toAwtImage()
        ImageIO.write(img, "png", File(File("build/screenshots").apply { mkdirs() }, "$name.png"))
        val scale = img.width / 960.0
        // Along the middle of the bar, where the light on the glass is the same all the way.
        val tones = (200..700).map { lum(img.getRGB((it * scale).toInt(), (100 * scale).toInt())) }
        val text = lum(Ink.Text.rgb())
        println("$name: tones ${tones.min()}..${tones.max()}")
        assertTrue("$name: the rows show through", contrast(tones.min(), tones.max()) < 1.25)
        assertTrue("$name: text must read", tones.all { contrast(text, it) >= 7 })
    }

    @Test fun frostedDark() = frosted("44-frost-dark", ThemeMode.Dark)
    @Test fun frostedLight() = frosted("45-frost-light", ThemeMode.Light)
    @Test fun frostedOcean() = frosted("46-frost-ocean", ThemeMode.Ocean)
    @Test fun frostedEmber() = frosted("47-frost-ember", ThemeMode.Ember)
}
