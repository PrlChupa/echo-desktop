package dev.echo.desktop

import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.YouTube
import okhttp3.OkHttpClient
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Reads the levels of a real track through the cache, the way the app does. */
class LevelsLiveTest {

    @Test
    fun readsARealTrackQuickly() {
        val http = OkHttpClient()
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val cache = AudioCache(
            dir = java.io.File.createTempFile("cache", "").apply { delete() },
            http = http,
            urlFor = YouTube::audioUrl,
            invalidate = YouTube::invalidate,
            userAgent = OkHttpDownloader.USER_AGENT,
        )
        val server = AudioServer(cache)
        val player = Player.create(muted = true, resolve = server::url)!!
        try {
            val track = YouTube.search("Daft Punk Get Lucky").tracks.first()
            val started = System.currentTimeMillis()
            val levels = player.levels(track.id)
            val took = System.currentTimeMillis() - started
            assertNotNull("уровни не прочитались", levels)
            levels!!
            val seconds = levels.frames / Levels.FPS
            println("LEVELS ${track.title}: ${track.durationSec} с, прочитано $seconds с за $took мс")
            assertTrue("длина: $seconds с против ${track.durationSec} с", kotlin.math.abs(seconds - track.durationSec) <= 3)
            assertTrue("слишком долго: $took мс", took < 20_000)
            // Bars move: the bass is often high and often low over the track.
            val bass = (0 until levels.frames).map { levels.at(it * 1000L / Levels.FPS, 1) }
            val high = bass.count { it > 0.6f } / bass.size.toFloat()
            val low = bass.count { it < 0.2f } / bass.size.toFloat()
            println("LEVELS бас: высоко ${"%.2f".format(high)}, низко ${"%.2f".format(low)}")
            assertTrue("бас не двигается: $high / $low", high > 0.05f && low > 0.05f)
            // Cached now: the second time is instant.
            val again = System.currentTimeMillis()
            player.levels(track.id)
            assertTrue(System.currentTimeMillis() - again < 50)
        } finally {
            player.release()
            server.stop()
        }
    }
}
