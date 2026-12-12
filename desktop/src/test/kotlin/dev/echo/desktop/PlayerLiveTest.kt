package dev.echo.desktop

import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.YouTube
import org.junit.Assert.assertEquals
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
    fun endlessQueueGrowsAndSkipsAreReported() {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val player = Player.create(muted = true)!!
        try {
            val tracks = YouTube.search("Кино Группа крови").tracks
            assertTrue(tracks.size >= 3)
            val left = mutableListOf<Triple<String, Boolean, Boolean>>()
            player.onLeave = { track, completed, skipped -> synchronized(left) { left += Triple(track.id, completed, skipped) } }

            // One track and a source of two more: the queue is already low, so it grows at once.
            player.play(tracks[0], listOf(tracks[0]), source = { listOf(tracks[1], tracks[2]) })
            waitFor("очередь выросла") { player.state.value.queue.size == 3 }
            assertTrue(player.state.value.endless)

            waitFor("играет") { player.state.value.positionMs > 1_000 }
            player.next() // after a second: a skip
            assertEquals(tracks[1].id, player.state.value.current?.id)
            assertEquals(listOf(Triple(tracks[0].id, false, true)), synchronized(left) { left.toList() })

            // A track that never started doesn't count.
            player.next()
            assertEquals(1, synchronized(left) { left.size })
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

    /** The level set by hand holds when the next track starts; VLC used to come back at 100. */
    @Test
    fun volumeHoldsAcrossTracks() {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val player = Player.create(muted = true)!!
        try {
            val tracks = YouTube.search("Daft Punk Get Lucky").tracks.take(3)
            player.setVolume(30)
            player.play(tracks[0], tracks)
            waitFor("играет") { player.state.value.positionMs > 1_000 }
            player.next()
            waitFor("второй трек") { player.state.value.index == 1 && player.state.value.positionMs > 0 }
            val seen = mutableListOf<Int>()
            val until = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < until) {
                seen += player.outputVolume()
                Thread.sleep(100)
            }
            assertEquals("громкость в UI", 30, player.state.value.volume)
            assertTrue("громкость VLC после смены трека: $seen", seen.filter { it >= 0 }.let { it.isNotEmpty() && it.all { v -> v == 30 } })
            player.clear()
            assertEquals("громкость после очистки очереди", 30, player.state.value.volume)
        } finally {
            player.release()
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
