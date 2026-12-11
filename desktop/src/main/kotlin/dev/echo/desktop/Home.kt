package dev.echo.desktop

import dev.echo.player.data.PlayStat
import dev.echo.player.data.Track

/** Tracks heard lately, newest first. Ones only ever skipped don't count. */
fun recentTracks(stats: Map<String, PlayStat>, limit: Int = 12): List<Track> =
    stats.values.filter { it.plays > 0 }.sortedByDescending { it.lastPlayed }.take(limit).map { it.track }

/** Artists by taste: a favorite weighs 3, every play +1, every skip −1. */
fun topArtists(favorites: List<Track>, stats: Map<String, PlayStat>, limit: Int = 10): List<String> {
    val score = HashMap<String, Int>()
    favorites.forEach { score.merge(it.artist, 3, Int::plus) }
    stats.values.forEach { score.merge(it.track.artist, it.plays - it.skips, Int::plus) }
    return score.filter { it.key.isNotBlank() && it.value > 0 }
        .entries.sortedByDescending { it.value }
        .take(limit)
        .map { it.key }
}
