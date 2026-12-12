package dev.echo.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LevelsTest {

    /** A kick every half second: the bass bar jumps on each one and falls between them. */
    @Test
    fun barsHitOnTheBeat() {
        val rate = Levels.RATE
        val samples = ShortArray(rate * 4) { i ->
            val t = i.toDouble() / rate
            val sinceKick = t % 0.5
            if (sinceKick < 0.08) (sin(2 * PI * 60 * t) * 20_000).toInt().toShort() else 0
        }
        val levels = Levels.of(samples)
        assertEquals(4.0 * Levels.FPS, levels.frames.toDouble(), 3.0)
        for (beat in 1..6) {
            val at = beat * 500L + 30
            assertTrue("удар $beat: бас ${levels.at(at, 1)}", levels.at(at, 1) > 0.8f)
            assertTrue("между ударами бас падает: ${levels.at(at + 380, 1)}", levels.at(at + 380, 1) < 0.2f)
            assertTrue("верха нет: ${levels.at(at, Levels.BANDS - 1)}", levels.at(at, Levels.BANDS - 1) < 0.2f)
        }
    }
}
