package dev.echo.desktop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Test
import org.junit.Assert.assertTrue

class TrayIconTest {

    /** The glyph has no tile: corners stay transparent, and it reaches the top and bottom edges. */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun glyphFillsTheSquareWithoutABackground() = runDesktopComposeUiTest {
        val dir = File("build/screenshots").apply { mkdirs() }
        for (px in listOf(16, 20, 24, 32)) {
            val awt = EchoMarkPainter(Color.White).toAwtImage(Density(1f), LayoutDirection.Ltr, Size(px.toFloat(), px.toFloat()))
            val image = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB).apply { createGraphics().drawImage(awt, 0, 0, null) }
            ImageIO.write(image, "png", File(dir, "tray-$px.png"))

            fun alpha(x: Int, y: Int) = image.getRGB(x, y) ushr 24
            assertTrue("corners are transparent at $px px", alpha(0, 0) == 0 && alpha(px - 1, px - 1) == 0)
            val rowsUsed = (0 until px).count { y -> (0 until px).any { x -> alpha(x, y) > 0 } }
            assertTrue("glyph uses the full height at $px px: $rowsUsed rows", rowsUsed >= px - 2)
        }
    }
}
