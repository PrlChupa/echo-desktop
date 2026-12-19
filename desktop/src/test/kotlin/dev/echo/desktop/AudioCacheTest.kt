package dev.echo.desktop

import com.sun.net.httpserver.HttpServer
import dev.echo.player.data.AudioQuality
import dev.echo.player.data.StreamQuality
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** The cache against a fake googlevideo on localhost: ranges, expired links, eviction, failures. */
class AudioCacheTest {

    private val audio = Random(7).nextBytes(5 * 1024 * 1024 + 123)
    /** The light stream of the same track: a different, smaller file. */
    private val lightAudio = Random(8).nextBytes(300 * 1024 + 77)
    /** Paths that trickle out this many bytes a second, like mobile internet outside. */
    private val slow = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val requests = AtomicInteger()
    /** Paths that answer 403, like an expired googlevideo link. */
    private val expired: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    @Volatile private var broken = false

    private val upstream = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { ex ->
            ex.use {
                requests.incrementAndGet()
                when {
                    broken -> ex.sendResponseHeaders(500, -1)
                    ex.requestURI.path in expired -> ex.sendResponseHeaders(403, -1)
                    else -> {
                        val bytes = if (ex.requestURI.path.startsWith("/light")) lightAudio else audio
                        val (from, to) = Regex("bytes=(\\d+)-(\\d+)").find(ex.requestHeaders.getFirst("Range"))!!.destructured
                        val start = from.toInt()
                        val end = minOf(to.toInt(), bytes.size - 1)
                        ex.responseHeaders.add("Content-Range", "bytes $start-$end/${bytes.size}")
                        ex.sendResponseHeaders(206, (end - start + 1).toLong())
                        val pace = slow[ex.requestURI.path]
                        if (pace == null) {
                            ex.responseBody.write(bytes, start, end - start + 1)
                        } else {
                            // A tenth of a second's worth at a time, until the client gives up.
                            var at = start
                            runCatching {
                                while (at <= end) {
                                    val n = minOf(pace / 10, end - at + 1)
                                    ex.responseBody.write(bytes, at, n)
                                    ex.responseBody.flush()
                                    at += n
                                    Thread.sleep(100)
                                }
                            }
                        }
                    }
                }
            }
        }
        // Each request on its own thread: a slow one mustn't hold up the rest.
        executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        start()
    }
    private val base = "http://127.0.0.1:${upstream.address.port}"
    private val dir = File.createTempFile("cache", "").apply { delete() }
    private val http = OkHttpClient()

    private fun cache(
        maxBytes: Long = 64L * 1024 * 1024,
        urlFor: (String, AudioQuality) -> String = { id, _ -> "$base/$id" },
        invalidate: (String) -> Unit = {},
        quality: StreamQuality = StreamQuality(),
    ) = AudioCache(dir, http, urlFor, invalidate, maxBytes = maxBytes, chunkBytes = 1024 * 1024, streamQuality = quality)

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
        val cache = cache(urlFor = { _, _ -> url }, invalidate = { invalidated += it; url = "$base/new" })
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals(listOf("a"), invalidated)
    }

    @Test
    fun leastRecentlyPlayedIsEvicted() {
        val cache = cache(maxBytes = 12L * 1024 * 1024) // room for two
        // A download is over (saved, and the cache trimmed after it) once it's no longer listed.
        fun saved(id: String) = cache.isCached(id) && !cache.isDownloading(id)
        for (id in listOf("a", "b")) {
            readAll(cache.open(id))
            waitFor { saved(id) }
            Thread.sleep(20) // distinct modification times
        }
        readAll(cache.open("a")) // "a" played again: now "b" is the oldest
        Thread.sleep(20)
        readAll(cache.open("c"))
        waitFor { saved("c") }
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

    /**
     * The best stream trickles in slower than the track plays (it says it lasts 100 s, so it
     * plays at ~52 KB/s, and arrives at 20 KB/s): within seconds the cache gives it up for the
     * light one, says so, and from then on the light one is what's read and what comes next.
     */
    @Test
    fun aTrackThatFallsBehindSwitchesToTheLightStream() {
        slow["/high/a"] = 20_000
        slow["/light/a"] = 150_000 // 1.2 Mbit/s: still not fast enough to go back to the best
        val quality = StreamQuality()
        val cache = cache(urlFor = { id, q -> "$base/${q.name.lowercase()}/$id?dur=100.0" }, quality = quality)
        val behind = java.util.concurrent.CopyOnWriteArrayList<String>()
        cache.onFellBehind = { behind += it; cache.switchToLight(it) }
        assertEquals(AudioQuality.High, quality.current())

        val first = cache.open("a")
        assertEquals(audio.size.toLong(), first.length())
        waitFor { behind.isNotEmpty() }
        assertEquals(listOf("a"), behind)
        try {
            first.read(audio.size - 10L, ByteArray(10))
            fail("старая загрузка должна оборваться")
        } catch (_: IOException) {
        }
        assertEquals(AudioQuality.Light, quality.current())

        // The player opens it again: the light file, whole.
        assertArrayEquals(lightAudio, readAll(cache.open("a")))
        waitFor { cache.isCached("a") }
        assertArrayEquals(lightAudio, readAll(cache.open("a")))
        // The next track starts light too.
        assertEquals(AudioQuality.Light, quality.current())
        cache.prefetch("b")
        assertEquals(AudioQuality.Light, cache.downloadingIn("b") ?: AudioQuality.Light)
    }

    /** A track that keeps up stays in the best quality; light is only for when it can't. */
    @Test
    fun aTrackThatKeepsUpStaysAtTheBest() {
        val cache = cache(urlFor = { id, q -> "$base/${q.name.lowercase()}/$id?dur=100.0" })
        val behind = java.util.concurrent.CopyOnWriteArrayList<String>()
        cache.onFellBehind = { behind += it }
        assertArrayEquals(audio, readAll(cache.open("a")))
        waitFor { cache.isCached("a") }
        Thread.sleep(AudioCache.CHECK_MS * 3)
        assertTrue(behind.isEmpty())
        assertFalse(cache.switchToLight("a")) // on disk already: it just plays
    }

    @Test
    fun readsTheDurationFromTheLink() {
        assertEquals(213.441, AudioCache.durationOf("https://x.googlevideo.com/videoplayback?expire=1&dur=213.441&lmt=2")!!, 1e-9)
        assertEquals(null, AudioCache.durationOf("https://x/videoplayback?expire=1"))
    }

    /** Generous: under a loaded machine the fake server and the pace checks run late. */
    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!condition()) {
            assertTrue("не дождался", System.currentTimeMillis() < deadline)
            Thread.sleep(20)
        }
    }
}
