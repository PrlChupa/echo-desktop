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
    /** Paths that serve only up to this byte and answer 403 to any range ending past it, like some googlevideo links. */
    private val limited = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Every range asked for: "path from-to". */
    private val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    private val upstream = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { ex ->
            ex.use {
                requests.incrementAndGet()
                val range = Regex("bytes=(\\d+)-(\\d+)").find(ex.requestHeaders.getFirst("Range") ?: "")
                asked += "${ex.requestURI.path} ${range?.groupValues?.get(1)}-${range?.groupValues?.get(2)}"
                when {
                    broken -> ex.sendResponseHeaders(500, -1)
                    ex.requestURI.path in expired -> ex.sendResponseHeaders(403, -1)
                    limited[ex.requestURI.path]?.let { range!!.groupValues[2].toInt() > it } == true ->
                        ex.sendResponseHeaders(403, -1)
                    else -> {
                        val bytes = if (ex.requestURI.path.startsWith("/light")) lightAudio else audio
                        val (from, to) = Regex("bytes=(\\d+)-(\\d+)").find(ex.requestHeaders.getFirst("Range"))!!.destructured
                        val start = from.toInt()
                        val end = minOf(to.toInt(), bytes.size - 1)
                        if (start > end) {
                            // Past the end of this file, as googlevideo answers.
                            ex.responseHeaders.add("Content-Range", "bytes */${bytes.size}")
                            ex.sendResponseHeaders(416, -1)
                            return@use
                        }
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
        assertEquals("начало, конец и 5 кусков по 1 МБ", 7, requests.get())
        val head = AudioCache.HEAD_BYTES
        val tail = audio.size - AudioCache.TAIL_BYTES
        assertEquals(listOf("/a 0-${head - 1}", "/a $tail-${audio.size - 1}", "/a $head-${head + 1024 * 1024 - 1}"), asked.take(3))
        // The last piece stops where the end, fetched already, begins.
        assertEquals("/a ${head + 4 * 1024 * 1024}-${tail - 1}", asked.last())

        waitFor { cache.isCached("a") }
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals("второй раз — без сети", 7, requests.get())
    }

    @Test
    fun prefetchedTrackIsReadFromDiskWithoutAskingAgain() {
        val c = cache()
        c.prefetch("next")
        c.prefetch("next") // asked twice while on its way: still one download
        waitFor { c.isCached("next") && !c.isDownloading("next") }
        val asked = requests.get()
        assertEquals(7, asked) // 5 MB and a bit: the first piece, the end, then 1 MB ranges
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

    /** Links handed out one after another by [links], each fetch of a fresh one noted in [invalidated]. */
    private fun cacheWithLinks(vararg links: String, invalidated: MutableList<String> = mutableListOf()): AudioCache {
        var next = 0
        return cache(
            urlFor = { _, _ -> "$base${links[minOf(next, links.size - 1)]}" },
            invalidate = { invalidated += it; next++ },
        )
    }

    /**
     * Some googlevideo links serve only about the first minute: past it every range is 403. The first
     * piece fits under that, so the track starts from that link; then a fresh link takes over from the
     * same byte, without fetching again what's already here.
     */
    @Test
    fun aLinkThatStopsEarlyIsSwappedAndTheDownloadGoesOn() {
        limited["/first"] = 700_000
        val invalidated = mutableListOf<String>()
        val cache = cacheWithLinks("/first", "/second", invalidated = invalidated)
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals(listOf("a"), invalidated)
        val head = AudioCache.HEAD_BYTES
        val tail = audio.size - AudioCache.TAIL_BYTES
        assertEquals("/first 0-${head - 1}", asked.first())
        assertEquals("/first $tail-${audio.size - 1}", asked[1]) // 403
        assertEquals("/second $tail-${audio.size - 1}", asked[2])
        assertEquals("/second $head-${head + 1024 * 1024 - 1}", asked[3])
        assertTrue(asked.none { it.startsWith("/second 0-") })
    }

    @Test
    fun severalBadLinksInARowAreGotOver() {
        listOf("/b1", "/b2", "/b3").forEach { limited[it] = 400_000 }
        val invalidated = mutableListOf<String>()
        val cache = cacheWithLinks("/b1", "/b2", "/b3", "/good", invalidated = invalidated)
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals(3, invalidated.size)
    }

    /** A link that keeps stopping short is given up after a few fresh ones: the player then says so. */
    @Test
    fun givesUpAfterTooManyBadLinks() {
        limited["/bad"] = 400_000
        val invalidated = mutableListOf<String>()
        val cache = cacheWithLinks("/bad", invalidated = invalidated)
        try {
            readAll(cache.open("a"))
            fail("должна быть ошибка")
        } catch (_: IOException) {
        }
        waitFor { !cache.isDownloading("a") }
        assertEquals(AudioCache.MAX_REFRESHES, invalidated.size)
        // The first piece, then the link and each fresh one once more, and no more than that.
        assertEquals(2 + AudioCache.MAX_REFRESHES, asked.size)
    }

    /** A fresh link to a file of another size (another format) is never spliced onto what's here. */
    @Test
    fun aFreshLinkToAnotherFileIsNotSpliced() {
        limited["/first"] = 700_000
        val invalidated = mutableListOf<String>()
        val cache = cacheWithLinks("/first", "/light/other", "/second", invalidated = invalidated)
        assertArrayEquals(audio, readAll(cache.open("a")))
        assertEquals(2, invalidated.size)
        // The link's own clen= says so before any request.
        limited["/c1"] = 700_000
        val sized = cacheWithLinks("/c1", "/c2?clen=123", "/c3")
        assertArrayEquals(audio, readAll(sized.open("b")))
        assertTrue(asked.none { it.startsWith("/c2") })
    }

    /**
     * A seek far past what has arrived, on a slow connection: the download jumps there, so the
     * bytes come in about a second instead of after everything before them (~50 s here). A reader
     * that goes on into the gap behind waits for it; in the end the file is whole and in order.
     */
    @Test
    fun aSeekPastTheDownloadJumpsThere() {
        slow["/a"] = 100_000
        val cache = cache()
        val first = cache.open("a")
        val buffer = ByteArray(4096)
        assertEquals(4096, first.read(0, buffer)) // playing from the start
        val far = audio.size - 300_000L
        val t = System.nanoTime()
        val seek = cache.open("a")
        seek.want(far)
        val n = seek.read(far, buffer)
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("байты после перемотки через $ms мс", ms < 3_000)
        assertArrayEquals(audio.copyOfRange(far.toInt(), far.toInt() + n), buffer.copyOf(n))
        assertTrue("загрузка пошла с места перемотки: $asked", asked.any { it.startsWith("/a $far-") })

        // A little further on the same request: no new one.
        val before = asked.size
        seek.want(far + 20_000)
        Thread.sleep(300)
        assertEquals(before, asked.size)

        slow.remove("/a")
        assertArrayEquals(audio, readAll(first))
        waitFor { cache.isCached("a") && !cache.isDownloading("a") }
        assertArrayEquals(audio, readAll(cache.open("a")))
    }

    @Test
    fun spansMergeAndFindGaps() {
        val s = Spans()
        s.add(0, 10)
        s.add(20, 30)
        assertEquals(20, s.total)
        assertTrue(s.contains(5))
        assertFalse(s.contains(10))
        assertEquals(10, s.endOf(3))
        assertEquals(20, s.nextStart(10))
        assertEquals(10, s.firstGap(0, 40))
        assertEquals(30, s.firstGap(20, 40))
        assertEquals(-1, s.firstGap(25, 30))
        s.add(5, 25) // bridges both
        assertEquals(30, s.total)
        assertEquals(30, s.endOf(0))
        assertEquals(Long.MAX_VALUE, s.nextStart(0))
        s.add(30, 40)
        assertEquals(-1, s.firstGap(0, 40))
    }

    @Test
    fun readsTheSizeFromTheLink() {
        assertEquals(4_032_073L, AudioCache.sizeOf("https://x.googlevideo.com/videoplayback?itag=251&clen=4032073&dur=236.5"))
        assertEquals(null, AudioCache.sizeOf("https://x/videoplayback?itag=251"))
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
