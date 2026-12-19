package dev.echo.desktop

import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.YouTube
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Finds a real track and plays it muted through VLC. Run with: gradlew :desktop:test */
class PlayerLiveTest {

    @Test
    fun searchesAndPlays() {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val player = Player.create(muted = true)
        assertNotNull("VLC 3 (64-bit) не найден", player)
        player!!
        try {
            val tracks = YouTube.search("Daft Punk Get Lucky").tracks
            assertTrue(tracks.isNotEmpty())
            player.play(tracks.first(), tracks)

            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline && player.state.value.positionMs < 3_000) {
                assertNull(player.state.value.error)
                Thread.sleep(200)
            }
            val state = player.state.value
            assertTrue("играет: $state", state.playing)
            assertTrue("время идёт: ${state.positionMs} мс", state.positionMs >= 3_000)

            player.seek(60_000)
            Thread.sleep(2_000)
            assertTrue("перемотка: ${player.state.value.positionMs} мс", player.state.value.positionMs >= 60_000)
        } finally {
            player.release()
        }
    }

    @Test
    fun playsThroughTheCache() {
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
            player.play(track, listOf(track))
            waitFor("играет через кэш") { player.state.value.positionMs >= 3_000 }
            player.seek(60_000)
            waitFor("перемотка") { player.state.value.positionMs >= 61_000 }
            waitFor("трек сохранён") { cache.isCached(track.id) }
        } finally {
            player.release()
            server.stop()
        }
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!condition()) {
            assertTrue("не дождался: $what", System.currentTimeMillis() < deadline)
            Thread.sleep(100)
        }
    }
}
