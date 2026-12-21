package dev.echo.desktop
import dev.echo.player.data.PlayStat
import dev.echo.player.data.Track
fun recentTracks(stats: Map<String, PlayStat>, limit: Int = 12): List<Track> =
    stats.values.filter { it.plays > 0 }.sortedByDescending { it.lastPlayed }.take(limit).map { it.track }
