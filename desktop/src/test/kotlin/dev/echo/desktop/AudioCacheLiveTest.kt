package dev.echo.desktop

import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.QualityMode
import dev.echo.player.data.StreamQuality
import dev.echo.player.data.YouTube
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.util.Locale

/**
 * Real tracks, each downloaded whole through the cache, in both qualities, from fresh links. About
 * one googlevideo link in four serves only the first minute; every track must still arrive whole.
 * Run with: gradlew :desktop:test
 */
class AudioCacheLiveTest {

    @Test
    fun wholeTracksArriveThroughTheCache() {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val tracks = listOf("Кино Группа крови", "Daft Punk Get Lucky", "Queen Bohemian Rhapsody", "Земфира Искала",
            "Arctic Monkeys Do I Wanna Know", "Rammstein Sonne")
            .mapNotNull { q -> runCatching { YouTube.search(q).tracks.firstOrNull() }.getOrNull() }
        check(tracks.size >= 4) { "поиск не ответил" }
        val failures = mutableListOf<String>()
        for (mode in listOf(QualityMode.High, QualityMode.Economy)) {
            val cache = AudioCache(
                dir = File.createTempFile("cache", "").apply { delete() },
                http = http,
                urlFor = YouTube::audioUrl,
                invalidate = YouTube::invalidate,
                userAgent = OkHttpDownloader.USER_AGENT,
                streamQuality = StreamQuality().apply { this.mode = mode },
            ).apply { onFellBehind = {} }
            for (track in tracks) {
                YouTube.invalidate(track.id) // a fresh link every time
                val result = runCatching {
                    val audio = cache.open(track.id)
                    val buffer = ByteArray(64 * 1024)
                    var at = 0L
                    while (true) {
                        val n = audio.read(at, buffer)
                        if (n < 0) break
                        at += n
                    }
                    check(at == audio.length()) { "$at из ${audio.length()}" }
                    at
                }
                println("${track.id} $mode: ${result.fold({ "$it B" }, { "ошибка ${it.message}" })}")
                result.exceptionOrNull()?.let { failures += "${track.id} $mode: ${it.message}" }
            }
        }
        assertEquals(emptyList<String>(), failures)
    }
}
