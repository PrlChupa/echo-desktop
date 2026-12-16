package dev.echo.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The arithmetic of the smooth transition, and the setting that turns it on. */
class CrossfadeTest {

    @Test
    fun equalPowerKeepsTheLoudnessEven() {
        assertEquals(1f to 0f, CrossfadeCurve.gains(0f))
        val (endOut, endIn) = CrossfadeCurve.gains(1f)
        assertEquals(0f, endOut, 1e-6f)
        assertEquals(1f, endIn, 1e-6f)
        for (i in 0..20) {
            val (out, into) = CrossfadeCurve.gains(i / 20f)
            // Power, not amplitude, adds up to one: no dip in the middle, unlike a straight line.
            assertEquals(1f, out * out + into * into, 1e-5f)
        }
        val (midOut, midIn) = CrossfadeCurve.gains(0.5f)
        assertEquals(0.7071f, midOut, 1e-3f)
        assertEquals(midOut, midIn, 1e-6f)
        // Out of range is held at the ends.
        assertEquals(CrossfadeCurve.gains(0f), CrossfadeCurve.gains(-1f))
        assertEquals(CrossfadeCurve.gains(1f), CrossfadeCurve.gains(2f))
    }

    @Test
    fun theCurveRisesAndFallsSteadily() {
        var last = CrossfadeCurve.gains(0f)
        for (i in 1..50) {
            val now = CrossfadeCurve.gains(i / 50f)
            assertTrue(now.first < last.first)
            assertTrue(now.second > last.second)
            last = now
        }
    }

    @Test
    fun gainBecomesPreampWithinVlcsRange() {
        assertEquals(0f, CrossfadeCurve.preampDb(1f), 1e-6f)
        assertEquals(-6.02f, CrossfadeCurve.preampDb(0.5f), 0.01f)
        assertEquals(-20f, CrossfadeCurve.preampDb(0.1f), 0.01f)
        assertEquals(CrossfadeCurve.FLOOR_DB, CrossfadeCurve.preampDb(0.01f))
        assertEquals(CrossfadeCurve.FLOOR_DB, CrossfadeCurve.preampDb(0f))
        assertEquals(0f, CrossfadeCurve.preampDb(1.5f), 1e-6f)
    }

    @Test
    fun shortTracksGetAShorterFadeOrNone() {
        // Long tracks: the setting as it is.
        assertEquals(6_000L, CrossfadeCurve.lengthMs(6_000, 200_000, 180_000))
        // Off is off.
        assertEquals(0L, CrossfadeCurve.lengthMs(0, 200_000, 180_000))
        // Shorter than twice the fade: half of the shorter track.
        assertEquals(5_000L, CrossfadeCurve.lengthMs(10_000, 10_000, 180_000))
        assertEquals(4_000L, CrossfadeCurve.lengthMs(10_000, 180_000, 8_000))
        // So short a fade would sound like a cut: none.
        assertEquals(0L, CrossfadeCurve.lengthMs(3_000, 1_500, 180_000))
        // The next track's length unknown: it doesn't limit; the current one's unknown: no fade.
        assertEquals(3_000L, CrossfadeCurve.lengthMs(3_000, 200_000, 0))
        assertEquals(0L, CrossfadeCurve.lengthMs(3_000, 0, 200_000))
    }

    @Test
    fun theFadeBeginsItsLengthBeforeTheEnd() {
        assertEquals(194_000L, CrossfadeCurve.startAtMs(200_000, 6_000))
        assertEquals(0L, CrossfadeCurve.startAtMs(2_000, 6_000))
        assertTrue(abs(CrossfadeCurve.startAtMs(6_000, 3_000) - 3_000) == 0L)
    }
}
