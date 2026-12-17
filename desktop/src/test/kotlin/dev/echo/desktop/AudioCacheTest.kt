package dev.echo.desktop

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** The cache against a fake googlevideo on localhost: ranges, expired links, eviction, failures. */
class AudioCacheTest {

    private val audio = Random(7).nextBytes(5 * 1024 * 1024 + 123)
    private val requests = AtomicInteger()
    /** Paths that answer 403, like an expired googlevideo link. */
    private val expired = mutableSetOf<String>()
    private var broken = false

    private val upstream = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { ex ->
            ex.use {
                requests.incrementAndGet()
                when {
                    broken -> ex.sendResponseHeaders(500, -1)
                    ex.requestURI.path in expired -> ex.sendResponseHeaders(403, -1)
                    else -> {
                        val (from, to) = Regex("bytes=(\\d+)-(\\d+)").find(ex.requestHeaders.getFirst("Range"))!!.destructured
                        val start = from.toInt()
                        val end = minOf(to.toInt(), audio.size - 1)
                        ex.responseHeaders.add("Content-Range", "bytes $start-$end/${audio.size}")
                        ex.sendResponseHeaders(206, (end - start + 1).toLong())
                        ex.responseBody.write(audio, start, end - start + 1)
                    }
                }
            }
        }
        start()
    }
    private val base = "http://127.0.0.1:${upstream.address.port}"
    private val dir = File.createTempFile("cache", "").apply { delete() }
    private val http = OkHttpClient()

    private fun cache(maxBytes: Long = 64L * 1024 * 1024, urlFor: (String) -> String = { "$base/$it" }, invalidate: (String) -> Unit = {}) =
        AudioCache(dir, http, urlFor, invalidate, maxBytes = maxBytes, chunkBytes = 1024 * 1024)

    private fun readAll(a: AudioCache.Audio): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(100_000)
        var position = 0L
        while (true) {
            val n = a.read(position, buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            position += n
        }
        return out.toByteArray()
    }

    @After
    fun tearDown() = upstream.stop(0)

    @Test
    fun downloadsInChunksThenServesFromDisk() {
        val cache = cache()
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals("6 кусков по 1 МБ", 6, requests.get())

        waitFor { cache.isCached("a") }
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals("второй раз — без сети", 6, requests.get())
    }

    @Test
    fun prefetchedTrackIsReadFromDiskWithoutAskingAgain() {
        val c = cache()
        c.prefetch("next")
        c.prefetch("next") // asked twice while on its way: still one download
        waitFor { c.isCached("next") && !c.isDownloading("next") }
        val asked = requests.get()
        assertEquals(6, asked) // 5 MB and a bit, in 1 MB ranges
        assertArrayEquals(audio, readAll(c.open("next")))
        c.prefetch("next")
        assertEquals(asked, requests.get())
    }

    @Test
    fun serverAnswersRangesForSeeking() {
        val server = AudioServer(cache())
        try {
            val response = http.newCall(Request.Builder().url(server.url("a")).header("Range", "bytes=3000000-").build()).execute()
            response.use {
                assertEquals(206, it.code)
                assertEquals("bytes 3000000-${audio.size - 1}/${audio.size}", it.header("Content-Range"))
                assertArrayEquals(audio.copyOfRange(3_000_000, audio.size), it.body.bytes())
            }
        } finally {
            server.stop()
        }
    }

    @Test
    fun expiredLinkIsRefreshedOnce() {
        expired += "/old"
        var url = "$base/old"
        val invalidated = mutableListOf<String>()
        val cache = cache(urlFor = { url }, invalidate = { invalidated += it; url = "$base/new" })
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals(listOf("a"), invalidated)
    }

    @Test
    fun leastRecentlyPlayedIsEvicted() {
        val cache = cache(maxBytes = 12L * 1024 * 1024) // room for two
        for (id in listOf("a", "b")) {
            readAll(cache.open(id))
            waitFor { cache.isCached(id) }
            Thread.sleep(20) // distinct modification times
        }
        readAll(cache.open("a")) // "a" played again: now "b" is the oldest
        Thread.sleep(20)
        readAll(cache.open("c"))
        waitFor { cache.isCached("c") }
        assertTrue(cache.isCached("a"))
        assertFalse(cache.isCached("b"))
    }

    @Test
    fun aFailedDownloadIsRetriedOnTheNextOpen() {
        val cache = cache()
        broken = true
        try {
            cache.open("a").length()
            fail("должна быть ошибка")
        } catch (_: IOException) {
        }
        broken = false
        waitFor { runCatching { readAll(cache.open("a")) }.getOrNull()?.contentEquals(audio) == true }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            assertTrue("не дождался", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }
}
