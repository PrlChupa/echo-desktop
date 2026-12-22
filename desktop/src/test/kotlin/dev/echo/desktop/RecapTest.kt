package dev.echo.desktop

import dev.echo.player.data.MonthStats
import dev.echo.player.data.MonthTrack
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.YearMonth

class RecapTest {
    private fun t(id: String, artist: String, ms: Long, plays: Int) = MonthTrack(Track(id, "Песня $id", artist, 200, null), ms, plays)

    @Test
    fun timeDecidesWhoIsFirst() {
        val stats = MonthStats(
            YearMonth.of(2026, 12), heardMs = 4_000_000,
            tracks = listOf(
                t("a", "Кино", 900_000, 3), t("b", "кино", 600_000, 2),
                t("c", "M83", 1_200_000, 9),
                t("d", "Мимо", 5_000, 0), // passed by on the way to the next one
            ).associateBy { it.track.id },
        )
        val recap = recapOf(stats)
        assertEquals(listOf("Кино", "M83"), recap.topArtists.map { it.name })
        assertEquals(1_500_000L, recap.topArtists.first().heardMs)
        assertEquals(listOf("c", "a", "b"), recap.topSongs.map { it.id })
        assertEquals(3, recap.songs)
    }

    /** Every language Echo speaks names the month in its own words, whatever Java it runs on. */
    @Test
    fun monthsAreNamedInEveryLanguage() {
        val december = YearMonth.of(2026, 12)
        assertEquals("Декабрь 2026", monthTitle(december, "ru"))
        assertEquals("2026年12月", monthTitle(december, "ja"))
        val titles = Language.entries.map { lang -> (1..12).map { monthTitle(YearMonth.of(2026, it), lang.code) } }
        titles.forEach { assertEquals(12, it.toSet().size) }
        val english = monthTitle(december, "en")
        assertEquals(1, Language.entries.count { monthTitle(december, it.code) == english })
    }

    @Test
    fun arcGoesFromTheBottomUp() {
        assertEquals(0f, arcProgress(ARC_HALF_DEG), 0.001f)
        assertEquals(1f, arcProgress(-ARC_HALF_DEG), 0.001f)
        assertEquals(0.5f, arcProgress(0f), 0.001f)
        assertEquals(0.3f, arcProgress(arcDegrees(0.3f)), 0.001f)
    }

    @Test
    fun recordCoastsToAStop() {
        val spin = Spin()
        repeat(180) { spin.step(1 / 60f, turning = true) }
        val full = spin.speed
        spin.step(1 / 60f, turning = false)
        assert(spin.speed in full * 0.9f..full) { "остановилась рывком" }
        repeat(300) { spin.step(1 / 60f, turning = false) }
        assertEquals(0f, spin.speed, 0f)
    }

    @Test
    fun smokeHasBothThickAndClearPlaces() {
        val image = SmokeTexture.draw()
        val alpha = (0 until SmokeTexture.HEIGHT step 6).flatMap { y -> (0 until SmokeTexture.WIDTH step 6).map { x -> image.getRGB(x, y) ushr 24 } }
        assert(alpha.count { it < 40 } > alpha.size / 20) { "нет просветов" }
        assert(alpha.count { it > 180 } > alpha.size / 20) { "нет густого дыма" }
    }
}
