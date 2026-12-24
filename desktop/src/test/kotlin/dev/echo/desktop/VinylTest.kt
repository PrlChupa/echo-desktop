package dev.echo.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.echo.player.data.Track
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** The record: its colours in every theme, and the room around it that keeps the scene off the time arc. */
@OptIn(ExperimentalTestApi::class)
class VinylTest {
    private val mode = Ink.mode
    private val scenery = Scenery.on

    @After
    fun tearDown() {
        Ink.mode = mode
        Scenery.on = scenery
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, bright) = listOf(a.luminance(), b.luminance()).sorted()
        return (bright + 0.05f) / (dark + 0.05f)
    }

    /** The picture is what one looks at: the vinyl around it is dark in every theme, and every theme has its own. */
    @Test
    fun everyThemeHasItsOwnPictureOnDarkVinyl() {
        val pictures = ThemeMode.entries.filter { it != ThemeMode.System }.map { mode ->
            assertTrue("$mode", contrast(vinylOf(Ink.paletteOf(mode)), Color.White) > 12f)
            val bitmap = androidx.compose.ui.graphics.ImageBitmap(64, 64)
            androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
                androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr,
                androidx.compose.ui.graphics.Canvas(bitmap), androidx.compose.ui.geometry.Size(64f, 64f),
            ) { recordArt(mode, 32f) }
            bitmap.toPixelMap().buffer.toList()
        }
        assertTrue(pictures.toSet().size == pictures.size)
        assertTrue(recordOf(ThemeMode.System, systemLight = true) == ThemeMode.Light)
        assertTrue(recordOf(ThemeMode.System, systemLight = false) == ThemeMode.Dark)
    }

    /** The waves of Ocean used to run under the arc and end at the record. */
    @Test
    fun theSceneStaysOffTheTimeArc() {
        val track = Track("1", "Song", "Artist", 218, null)
        val player = Player.create(muted = true, resolve = { throw java.io.IOException("offline") })!!
        try {
            runDesktopComposeUiTest(1400, 900) {
                Ink.mode = ThemeMode.Ocean
                Scenery.on = true
                val state = PlayerState(listOf(track), 0, positionMs = 100_000, lengthMs = 218_000)
                setContent { EchoTheme { VinylPlayer(track, state, player, "Artist", false, {}, null) {} } }
                mainClock.advanceTimeBy(1_500)
                waitForIdle()
                val picture = onNodeWithTag("vinyl").captureToImage().toPixelMap()
                val radius = minOf(900 * 0.56f, 1400 * 0.36f)
                val at = radius + 28 + 12
                // Just outside the arc, all along it: the sea is there, but not a line of it.
                val along = (-36..36).map {
                    val a = Math.toRadians(it.toDouble())
                    picture[(radius * 0.32f + at * cos(a)).toInt(), (450 + at * sin(a)).toInt()]
                }
                along.zipWithNext { a, b ->
                    val step = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
                    assertTrue("a line crosses here: $a, $b", step < 0.012f)
                }
            }
        } finally {
            player.release()
        }
    }
}
