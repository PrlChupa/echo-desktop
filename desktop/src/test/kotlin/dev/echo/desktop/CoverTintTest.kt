package dev.echo.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverTintTest {
    private fun solid(rgb: Int, n: Int = 48 * 48) = IntArray(n) { 0xFF000000.toInt() or rgb }

    private fun hsv(h: Float, s: Float = 1f, v: Float = 1f): Int {
        val c = Color.hsv(h, s, v)
        return ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
    }

    private fun channels(rgb: Int) = Triple(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)

    @Test
    fun greyBlackAndWhiteCoversHaveNoColor() {
        assertNull(CoverTint.dominant(solid(0x808080)))
        assertNull(CoverTint.dominant(solid(0x000000)))
        assertNull(CoverTint.dominant(solid(0xFFFFFF)))
        assertNull(CoverTint.dominant(solid(0x0A0510))) // nearly black, a hint of violet
        assertNull(CoverTint.dominant(IntArray(0)))
        // A black-and-white photo with a slight warm cast.
        val photo = IntArray(48 * 48) { i -> val v = i % 256; 0xFF000000.toInt() or (minOf(255, v + 6) shl 16) or (v shl 8) or v }
        assertNull(CoverTint.dominant(photo))
    }

    @Test
    fun aFewColoredPixelsOnGreyDontCount() {
        val pixels = solid(0x777777)
        for (i in 0 until pixels.size / 50) pixels[i] = 0xFFFF0000.toInt()
        assertNull(CoverTint.dominant(pixels))
    }

    @Test
    fun transparentPixelsAreSkipped() {
        assertNull(CoverTint.dominant(IntArray(100) { 0x00FF0000 }))
    }

    @Test
    fun aRedCoverIsRed() {
        val rgb = CoverTint.dominant(solid(0xE01010))
        assertNotNull(rgb)
        val (r, g, b) = channels(rgb!!)
        assertTrue("$r $g $b", r > 180 && g < 60 && b < 60)
    }

    @Test
    fun theLargerVividColorWins() {
        // Mostly blue sky, a strip of red, a lot of grey: blue.
        val pixels = IntArray(1000) { i ->
            when {
                i < 450 -> 0xFF1E5AD2.toInt()
                i < 550 -> 0xFFD21E1E.toInt()
                else -> 0xFF808080.toInt()
            }
        }
        val (r, g, b) = channels(CoverTint.dominant(pixels)!!)
        assertTrue("$r $g $b", b > r && b > g)
    }

    @Test
    fun aRedCoverGivesAReddishToneInBothThemes() {
        val rgb = CoverTint.dominant(solid(0xE01010))!!
        for (light in listOf(false, true)) {
            val tone = CoverTint.tone(rgb, light)
            assertTrue("$tone", tone.red > tone.green && tone.red > tone.blue)
            assertEquals(1f, tone.alpha)
        }
    }

    @Test
    fun darkThemeGivesADarkToneAndLightAPaleOne() {
        for (h in 0 until 360 step 15) {
            val rgb = hsv(h.toFloat())
            val dark = CoverTint.tone(rgb, light = false)
            val light = CoverTint.tone(rgb, light = true)
            assertEquals("dark $h", CoverTint.DARK_LUMINANCE, dark.luminance(), 0.003f)
            assertEquals("light $h", CoverTint.LIGHT_LUMINANCE, light.luminance(), 0.01f)
            // Calm, not neon: some color, never a full one.
            val darkChroma = maxOf(dark.red, dark.green, dark.blue) - minOf(dark.red, dark.green, dark.blue)
            assertTrue("dark chroma $h $darkChroma", darkChroma in 0.03f..0.3f)
            val lightChroma = maxOf(light.red, light.green, light.blue) - minOf(light.red, light.green, light.blue)
            assertTrue("light chroma $h $lightChroma", lightChroma in 0.02f..0.3f)
        }
    }

    @Test
    fun textStaysReadableOnEveryTone() {
        for (h in 0 until 360 step 5) {
            val rgb = hsv(h.toFloat())
            val dark = CoverTint.tone(rgb, light = false)
            val light = CoverTint.tone(rgb, light = true)
            assertTrue("dark text $h", CoverTint.contrast(Palette.Dark.text, dark) >= 7f)
            assertTrue("dark muted $h", CoverTint.contrast(Palette.Dark.muted, dark) >= 4.5f)
            assertTrue("light text $h", CoverTint.contrast(Palette.Light.text, light) >= 7f)
            assertTrue("light muted $h", CoverTint.contrast(Palette.Light.muted, light) >= 4.5f)
        }
    }

    @Test
    fun aPaleCoverStaysPale() {
        // Pastel pink in, the dark theme still gets a deep tone of the same hue.
        val rgb = CoverTint.dominant(solid(0xF4B6C8))!!
        val tone = CoverTint.tone(rgb, light = false)
        assertTrue(tone.luminance() < 0.05f)
        assertTrue("$tone", tone.red > tone.green)
    }

    @Test
    fun rememberedPerTrack() {
        CoverTint.remember("t-red", 0xE01010)
        CoverTint.remember("t-grey", null)
        assertEquals(CoverTint.Result.Colored(0xE01010), CoverTint.peek("t-red"))
        assertEquals(CoverTint.Result.Grey, CoverTint.peek("t-grey"))
        assertEquals(CoverTint.Result.Unknown, CoverTint.peek("t-never"))
    }
}
