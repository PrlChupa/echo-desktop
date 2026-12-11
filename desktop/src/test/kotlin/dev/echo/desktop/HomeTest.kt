package dev.echo.desktop

import dev.echo.player.data.PlayStat
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTest {

    private fun track(id: String, artist: String = "A$id") = Track(id, "T$id", artist, 200, null)

    @Test
    fun recentIsNewestFirstAndSkipsOnlySkipped() {
        val stats = mapOf(
            "a" to PlayStat(track("a"), plays = 1, lastPlayed = 10),
            "b" to PlayStat(track("b"), plays = 0, skips = 3, lastPlayed = 30),
            "c" to PlayStat(track("c"), plays = 2, lastPlayed = 20),
        )
        assertEquals(listOf("c", "a"), recentTracks(stats).map { it.id })
    }

    @Test
    fun artistsAreRankedByTaste() {
        val favorites = listOf(track("f", "Цой"))
        val stats = mapOf(
            "a" to PlayStat(track("a", "Daft Punk"), plays = 5),
            "b" to PlayStat(track("b", "Цой"), plays = 1),
            "c" to PlayStat(track("c", "Скучный"), plays = 1, skips = 4),
            "d" to PlayStat(track("d", ""), plays = 9),
        )
        assertEquals(listOf("Daft Punk", "Цой"), topArtists(favorites, stats))
    }
}
