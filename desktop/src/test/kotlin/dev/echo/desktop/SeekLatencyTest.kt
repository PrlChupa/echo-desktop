package dev.echo.desktop

import com.sun.net.httpserver.HttpServer
import dev.echo.player.data.Track
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

/**
 * Seeking with VLC really playing, the app's way: a fake googlevideo, the cache, the cache server.
 * The sound must be at the new place soon after the click, and the time shown must never jump
 * back to where it was. Silent WAV audio, nothing is heard.
 */
class SeekLatencyTest {

    private val seconds = 180
    private val rate = 8000
    private val wav: ByteArray = run {
        val n = rate * seconds
        val b = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2)
        b.array()
    }
    /** Bytes a second the fake googlevideo sends; null: as fast as it can. */
    @Volatile private var pace: Int? = null

    private val upstream = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { ex ->
            ex.use {
                val (from, to) = Regex("bytes=(\\d+)-(\\d+)").find(ex.requestHeaders.getFirst("Range"))!!.destructured
                val start = from.toInt()
                val end = minOf(to.toInt(), wav.size - 1)
                ex.responseHeaders.add("Content-Range", "bytes $start-$end/${wav.size}")
                Thread.sleep(100) // the wait for the first byte, as from far away
                ex.sendResponseHeaders(206, (end - start + 1).toLong())
                val p = pace
                if (p == null) {
                    ex.responseBody.write(wav, start, end - start + 1)
                } else {
                    var at = start
                    runCatching {
                        while (at <= end) {
                            val n = minOf(p / 20, end - at + 1)
                            ex.responseBody.write(wav, at, n)
                            ex.responseBody.flush()
                            at += n
                            Thread.sleep(50)
                        }
                    }
                }
            }
        }
        executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        start()
    }
    private val cache = AudioCache(
        dir = File.createTempFile("seek", "").apply { delete() },
        http = OkHttpClient(),
        urlFor = { id, _ -> "http://127.0.0.1:${upstream.address.port}/$id" },
        invalidate = {},
    ).apply { onFellBehind = {} }
    private val server = AudioServer(cache)
    private val player = Player.create(muted = true, resolve = server::url)!!

    @After
    fun tearDown() {
        player.release()
        server.stop()
        upstream.stop(0)
    }

    private fun track(id: String) = Track(id, "Песня", "Артист", seconds.toLong(), null)

    /** Seeks to [target] and returns how long until VLC plays on from there; checks the time never goes back. */
    private fun seekAndTime(target: Long): Long {
        val t = System.nanoTime()
        player.seek(target)
        val shown = mutableListOf<Long>()
        // Played on 300 ms from the new place: its sound is out by then.
        while (player.state.value.positionMs < target + 300) {
            shown += player.state.value.positionMs
            assertTrue("перемотка на $target не дошла за 15 с", System.nanoTime() - t < 15_000_000_000)
            Thread.sleep(5)
        }
        val ms = (System.nanoTime() - t) / 1_000_000
        repeat(40) {
            shown += player.state.value.positionMs
            Thread.sleep(10)
        }
        assertTrue("время прыгнуло назад после перемотки на $target: ${shown.filter { it < target }.take(5)}", shown.all { it >= target })
        println("seek -> $target: $ms ms")
        return ms
    }

    private fun startPlaying(id: String) {
        val track = track(id)
        player.play(track, listOf(track))
        val deadline = System.currentTimeMillis() + 30_000
        while (player.state.value.positionMs < 1_000) {
            assertTrue("не заиграло: ${player.state.value.copy(queue = emptyList())}", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }

    @Test
    fun seeksInACachedTrackAreQuick() {
        val audio = cache.open("cached")
        val buffer = ByteArray(64 * 1024)
        var at = 0L
        while (true) {
            val n = audio.read(at, buffer)
            if (n < 0) break
            at += n
        }
        val deadline = System.currentTimeMillis() + 10_000
        while (!cache.isCached("cached") || cache.isDownloading("cached")) {
            assertTrue(System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
        startPlaying("cached")
        val times = listOf(
            seekAndTime(player.state.value.positionMs + 5_000), // a little ahead
            seekAndTime(player.state.value.positionMs + 35_000), // further
            seekAndTime((seconds - 10) * 1000L), // near the end
            seekAndTime(20_000), // and back
        )
        // 300 ms of it is the playing itself.
        assertTrue("перемотка: $times мс", times.all { it < 1_000 })
    }

    /**
     * The track still downloads, slowly (4x faster than it plays): a seek near its end used to
     * wait until the download got there, over 15 s. Now the download jumps there: ~0.65 s.
     */
    @Test
    fun aSeekPastTheDownloadIsQuick() {
        pace = rate * 2 * 4
        startPlaying("slow")
        val far = seekAndTime((seconds - 20) * 1000L)
        val back = seekAndTime(60_000L)
        assertTrue("перемотка за загрузку: $far мс, назад в пропуск: $back мс", far < 2_000 && back < 2_000)
    }
}
