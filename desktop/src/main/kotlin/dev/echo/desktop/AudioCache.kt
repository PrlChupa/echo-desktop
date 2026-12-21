package dev.echo.desktop

import dev.echo.player.data.AudioQuality
import dev.echo.player.data.FallingBehind
import dev.echo.player.data.StreamQuality
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * Recently played audio on disk, at most [maxBytes], least recently played evicted first.
 *
 * A track that isn't cached yet is downloaded in [chunkBytes] ranges (googlevideo serves a whole file
 * slower than it plays) into a `.part` file; readers get its bytes as soon as they arrive. A seek past
 * what has arrived ([Audio.want]) moves the download there at once, and the gap is filled later.
 * [urlFor] gives the stream URL of a track id in a quality, [invalidate] drops one that stopped working.
 * A link that answers 403 (expired, or one of those that serve only the first minute) is swapped for a
 * fresh one and the download goes on from the same byte, up to [MAX_REFRESHES] times in a row.
 *
 * Every download tells [streamQuality] how fast it went, and new ones fetch the quality it picks. A track
 * that plays while its best-quality download falls behind it (see [FallingBehind]) is reported to
 * [onFellBehind], which by default switches it to the light stream ([switchToLight]).
 */
class AudioCache(
    private val dir: File,
    private val http: OkHttpClient,
    private val urlFor: (String, AudioQuality) -> String,
    private val invalidate: (String) -> Unit,
    private val maxBytes: Long = 512L * 1024 * 1024,
    private val chunkBytes: Long = 2L * 1024 * 1024,
    private val userAgent: String? = null,
    val streamQuality: StreamQuality = StreamQuality(),
) {
    private val downloads = ConcurrentHashMap<String, Download>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "audio-download").apply { isDaemon = true } }
    private val watcher = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "audio-watch").apply { isDaemon = true } }

    /** A playing track's download fell behind it; called once per download, off the player's threads. */
    var onFellBehind: (id: String) -> Unit = { switchToLight(it) }

    init {
        dir.mkdirs()
        // Leftovers of downloads cut short by quitting.
        dir.listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun isCached(id: String): Boolean = file(id).exists()

    /** Opens the audio of [id]: from disk if cached, otherwise while it downloads. */
    fun open(id: String): Audio {
        val done = file(id)
        if (done.exists()) {
            done.setLastModified(System.currentTimeMillis()) // the "recently" in LRU
            return Audio.Complete(done)
        }
        val download = downloads.computeIfAbsent(id) { start(id) }
        download.watch()
        return Audio.Partial(download)
    }

    private fun start(id: String, quality: AudioQuality = streamQuality.current()) =
        Download(id, quality).also { pool.execute(it) }

    /**
     * Swaps the best-quality download of [id] for the light stream, from the start: the two are
     * different files. Readers of the old one get an error, so stop them first. False when there
     * was nothing to swap (on disk already, light already, or no download).
     */
    fun switchToLight(id: String): Boolean {
        if (file(id).exists()) return false
        val old = downloads[id] ?: return false
        if (old.quality != AudioQuality.High) return false
        // The light one takes the old one's place before the old one is cancelled: a reader
        // woken by the cancel and opening again must find the new download, not the old one.
        val light = Download(id, AudioQuality.Light)
        if (!downloads.replace(id, old, light)) return false
        if (!old.cancel()) {
            // It finished in the meantime: keep it, the light one never started.
            downloads.replace(id, light, old)
            return false
        }
        pool.execute(light)
        return true
    }

    /** The quality [id] is downloading in; null if it isn't. For tests. */
    internal fun downloadingIn(id: String): AudioQuality? = downloads[id]?.quality

    /**
     * Starts downloading [id] in the background, unless it's on disk or on its way already:
     * the track about to play is then read from disk the moment it starts.
     */
    fun prefetch(id: String) {
        if (!file(id).exists()) downloads.computeIfAbsent(id) { start(id) }
    }

    /** True while [id] is being downloaded. */
    fun isDownloading(id: String): Boolean = downloads.containsKey(id)

    private fun file(id: String) = File(dir, "${safe(id)}.audio")
    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    /** Drops the least recently played files until the cache fits. */
    private fun trim() {
        val files = dir.listFiles { f -> f.name.endsWith(".audio") }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            total -= f.length()
            f.delete()
        }
    }

    sealed interface Audio {
        /** Total size in bytes; blocks until the first chunk tells it. */
        fun length(): Long

        /** Reads into [buffer] at [position]; blocks until those bytes are downloaded. -1 at the end. */
        fun read(position: Long, buffer: ByteArray): Int

        /**
         * A reader starts at [position] (the player seeked there): if those bytes aren't here or
         * about to be, the download jumps there instead of making it wait for everything before.
         */
        fun want(position: Long) {}

        class Complete(private val file: File) : Audio {
            override fun length() = file.length()
            override fun read(position: Long, buffer: ByteArray): Int = RandomAccessFile(file, "r").use { raf ->
                if (position >= raf.length()) return -1
                raf.seek(position)
                raf.read(buffer)
            }
        }

        class Partial internal constructor(private val download: AudioCache.Download) : Audio {
            override fun length() = download.awaitLength()
            override fun read(position: Long, buffer: ByteArray) = download.read(position, buffer)
            override fun want(position: Long) = download.want(position)
        }
    }

    internal inner class Download(private val id: String, val quality: AudioQuality) : Runnable {
        // Its own name per quality: a swapped-out download may still be cleaning up its file.
        private val part = File(dir, "${safe(id)}.${quality.name.lowercase()}.part")
        private val lock = Object()
        private var length = -1L
        /** The bytes on disk so far: one span when played straight through, more after seeks. */
        private val held = Spans()
        /** All bytes held, wherever they are. */
        private val downloaded get() = held.total
        /** Where the request under way writes next, and where it stops (exclusive); -1: none. */
        private var cursor = -1L
        private var cursorEnd = -1L
        /** A reader waits here (see [want]): the next request starts from it; -1: none. */
        private var wanted = -1L
        /** Downloading goes on forward from here (the last seek), then fills what's left before it. */
        private var resumeFrom = 0L
        private var tailFetched = false
        private var failure: IOException? = null
        private var completed = false
        private var cancelled = false
        private var call: Call? = null
        /** How long the audio lasts, from the link (googlevideo puts `dur=` in it); null if unknown. */
        private var durationSec: Double? = null
        /** When the first request went out, and when a track first played from it (nanoTime; 0: not yet). */
        private var requestedAt = 0L
        private var watchedAt = 0L
        private var check: ScheduledFuture<*>? = null
        private var reported = false

        override fun run() {
            try {
                RandomAccessFile(part, "rw").use { out ->
                    var url = urlFor(id, quality)
                    // Fresh links fetched since the last chunk that arrived.
                    var refreshes = 0
                    synchronized(lock) {
                        durationSec = durationOf(url)
                        requestedAt = System.nanoTime()
                    }
                    // A new link, for when this one stopped working. Some links only serve the first
                    // minute or so of the audio and answer 403 past it; a fresh one usually serves it all.
                    fun refresh(why: String) {
                        if (refreshes >= MAX_REFRESHES) throw IOException(why)
                        refreshes++
                        invalidate(id)
                        url = urlFor(id, quality)
                    }
                    while (length < 0 || downloaded < length) {
                        // Another link may point at another file (another format): never splice the two.
                        if (length >= 0 && sizeOf(url)?.let { it != length } == true) {
                            refresh("Другой размер файла")
                            continue
                        }
                        val start: Long
                        val stop: Long
                        val size: Long
                        val newCall: Call
                        synchronized(lock) {
                            if (cancelled) throw IOException("Заменено лёгкой версией")
                            if (wanted >= 0) {
                                resumeFrom = wanted
                                wanted = -1
                            }
                            val tail = length - TAIL_BYTES
                            start = when {
                                length < 0 -> 0
                                // Right after the first piece, the end: VLC looks there on the first seek.
                                // (Until some of it arrives: a link that stops early answers 403 there.)
                                !tailFetched && downloaded > 0 && tail > HEAD_BYTES && resumeFrom == 0L -> {
                                    held.firstGap(tail, length).takeIf { it >= 0 } ?: held.firstGap(0, length)
                                }
                                else -> held.firstGap(resumeFrom, length).takeIf { it >= 0 } ?: held.firstGap(0, length)
                            }
                            // The first piece is small: it fits under that limit, so the track starts at once.
                            size = if (downloaded == 0L && start == 0L) minOf(chunkBytes, HEAD_BYTES) else chunkBytes
                            // Up to what's already here: those bytes aren't fetched twice.
                            stop = if (length < 0) start + size else minOf(start + size, length, held.nextStart(start))
                            val request = Request.Builder().url(url).header("Range", "bytes=$start-${stop - 1}")
                            userAgent?.let { request.header("User-Agent", it) }
                            newCall = http.newCall(request.build())
                            call = newCall
                            cursor = start
                            cursorEnd = stop
                        }
                        val asked = System.nanoTime()
                        var got = 0L
                        try {
                            newCall.execute().use { response ->
                                if (response.code == 403) {
                                    // Expired, or a link that stops early: go on from here with a fresh one.
                                    refresh("HTTP 403")
                                    return@use
                                }
                                // Past the end of the file this link points at: another file, shorter.
                                if (response.code == 416 && length >= 0) {
                                    refresh("Другой размер файла")
                                    return@use
                                }
                                if (response.code != 206 && response.code != 200) throw IOException("HTTP ${response.code}")
                                val total = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                                    ?: response.body.contentLength().takeIf { response.code == 200 }
                                    ?: throw IOException("Нет размера файла")
                                if (length >= 0 && total != length) {
                                    refresh("Другой размер файла")
                                    return@use
                                }
                                // A whole file (200) only makes sense from the start.
                                if (response.code == 200 && start > 0) throw IOException("Сервер не отдаёт части файла")
                                synchronized(lock) {
                                    length = total
                                    lock.notifyAll()
                                }
                                val input = response.body.byteStream()
                                val buffer = ByteArray(64 * 1024)
                                out.seek(start)
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                    val jump = synchronized(lock) {
                                        held.add(start + got, start + got + n)
                                        if (start >= length - TAIL_BYTES) tailFetched = true
                                        got += n
                                        cursor = start + got
                                        lock.notifyAll()
                                        wanted >= 0
                                    }
                                    if (jump) break
                                }
                                if (got == 0L && !jumping()) throw IOException("Пустой ответ")
                                if (got > 0) refreshes = 0
                                // What the connection did, for the quality of the next tracks. Not the small
                                // first piece: on it the wait for the first byte outweighs the speed.
                                if (size == chunkBytes && got == chunkBytes) streamQuality.measured(got, (System.nanoTime() - asked) / 1_000_000)
                            }
                        } catch (e: IOException) {
                            // Cut short for a seek elsewhere: not a failure, the next request goes there.
                            if (!jumping()) throw e
                        } finally {
                            synchronized(lock) {
                                cursor = -1
                                cursorEnd = -1
                            }
                        }
                    }
                }
                // Under the lock: Windows can't rename a file that a reader has open.
                synchronized(lock) {
                    if (cancelled) throw IOException("Заменено лёгкой версией")
                    if (!part.renameTo(file(id))) throw IOException("Не удалось сохранить в кэш")
                    completed = true
                }
                trim()
            } catch (e: Exception) {
                synchronized(lock) {
                    failure = e as? IOException ?: IOException(e.message, e)
                    lock.notifyAll()
                }
                part.delete()
            } finally {
                synchronized(lock) { check?.cancel(false) }
                // Finished or failed: the next open() reads the file or starts over.
                downloads.remove(id, this)
            }
        }

        /** A track plays from this download: in its first seconds, see that it keeps up. */
        fun watch() {
            if (quality != AudioQuality.High) return
            synchronized(lock) {
                if (watchedAt != 0L || completed || failure != null) return
                watchedAt = System.nanoTime()
                downloadedWhenWatched = downloaded
                check = watcher.scheduleWithFixedDelay(::checkPace, CHECK_MS, CHECK_MS, TimeUnit.MILLISECONDS)
            }
        }

        private var downloadedWhenWatched = 0L

        private fun checkPace() {
            val behind = synchronized(lock) {
                if (reported || cancelled || completed || failure != null) {
                    check?.cancel(false)
                    return
                }
                if (requestedAt == 0L) return // still looking up the link
                val now = System.nanoTime()
                // The clock runs from when both the track wants it and the request is out.
                val from = maxOf(watchedAt, requestedAt)
                val elapsedMs = (now - from) / 1_000_000
                if (elapsedMs > FallingBehind.WINDOW_MS) check?.cancel(false)
                val bytesPerSecond = durationSec?.takeIf { it > 0 && length > 0 }?.let { length / it } ?: DEFAULT_BYTES_PER_SECOND
                FallingBehind.check(elapsedMs, downloaded, downloaded - downloadedWhenWatched, bytesPerSecond).also {
                    if (it) {
                        reported = true
                        check?.cancel(false)
                    }
                }
            }
            if (behind) {
                streamQuality.fellBehind()
                pool.execute { runCatching { onFellBehind(id) } }
            }
        }

        /** Stops it for good unless it's already done; true if it was stopped. */
        fun cancel(): Boolean = synchronized(lock) {
            if (completed || cancelled) return false
            cancelled = true
            check?.cancel(false)
            call?.cancel()
            lock.notifyAll()
            true
        }

        fun awaitLength(): Long = synchronized(lock) {
            while (length < 0) {
                failure?.let { throw it }
                if (cancelled) throw IOException("Заменено лёгкой версией")
                lock.wait()
            }
            length
        }

        fun read(position: Long, buffer: ByteArray): Int {
            val total = awaitLength()
            if (position >= total) return -1
            synchronized(lock) {
                while (!held.contains(position)) {
                    failure?.let { throw it }
                    if (cancelled) throw IOException("Заменено лёгкой версией")
                    lock.wait()
                }
                // Once complete, the bytes live in the renamed file.
                val source = if (completed) file(id) else part
                return RandomAccessFile(source, "r").use { raf ->
                    raf.seek(position)
                    raf.read(buffer, 0, (held.endOf(position) - position).coerceAtMost(buffer.size.toLong()).toInt())
                }
            }
        }

        /**
         * A reader starts at [position]. Bytes already here, or coming within [JUMP_SLACK] on the
         * request under way, are simply waited for; anything else cuts that request short and the
         * next one starts at [position]. Only a reader's first position calls this: one that reads
         * on into a gap (an old connection, the levels) waits for it to be filled.
         */
        fun want(position: Long): Unit = synchronized(lock) {
            if (completed || cancelled || failure != null) return
            if (length in 0..position || held.contains(position)) return
            if (cursor >= 0 && position >= cursor && position < cursorEnd && position - cursor <= JUMP_SLACK) return
            wanted = position
            call?.cancel()
            lock.notifyAll()
        }

        private fun jumping() = synchronized(lock) { wanted >= 0 && !cancelled }
    }

    companion object {
        /** How often a playing download's pace is looked at. */
        const val CHECK_MS = 500L
        /** The pace a track plays at when its link doesn't say: ~160 kbit/s, the best stream. */
        const val DEFAULT_BYTES_PER_SECOND = 20_000.0

        /**
         * The first piece of a download. Some googlevideo links answer 403 to any range that ends past
         * about the first minute of the audio (~380 KB of the light stream); this always fits.
         */
        const val HEAD_BYTES = 256L * 1024
        /**
         * A seek this little past the byte arriving now waits for it: a new request would take
         * longer than these come on the one under way (~3 s of the best stream).
         */
        const val JUMP_SLACK = 64L * 1024
        /**
         * The end of the file, fetched right after the first piece. On its first seek in a track VLC
         * reads the last bytes of an m4a (looking for an index there); without them it waited for
         * the whole download, or for one more request.
         */
        const val TAIL_BYTES = 64L * 1024
        /** Fresh links tried in a row, with no audio in between, before a download gives up. */
        const val MAX_REFRESHES = 8

        /** The `clen=` (file size) of a googlevideo link; null if it doesn't say. */
        internal fun sizeOf(url: String): Long? =
            Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()

        /** The `dur=` of a googlevideo link, in seconds. */
        internal fun durationOf(url: String): Double? =
            Regex("[?&]dur=([0-9.]+)").find(url)?.groupValues?.get(1)?.toDoubleOrNull()
    }
}

/** Byte ranges, start inclusive, end exclusive; touching or overlapping ones merge. Not thread-safe. */
internal class Spans {
    /** Sorted, apart from each other: start, end, start, end... */
    private val ends = ArrayList<LongArray>()

    var total = 0L
        private set

    fun add(start: Long, end: Long) {
        if (end <= start) return
        var s = start
        var e = end
        val i = ends.indexOfFirst { it[1] >= s }.let { if (it < 0) ends.size else it }
        while (i < ends.size && ends[i][0] <= e) {
            s = minOf(s, ends[i][0])
            e = maxOf(e, ends[i][1])
            total -= ends[i][1] - ends[i][0]
            ends.removeAt(i)
        }
        ends.add(i, longArrayOf(s, e))
        total += e - s
    }

    fun contains(position: Long) = endOf(position) > position

    /** The end of the span holding [position]; [position] itself if none does. */
    fun endOf(position: Long): Long = ends.firstOrNull { position >= it[0] && position < it[1] }?.get(1) ?: position

    /** Where the first span after [position] begins; Long.MAX_VALUE if none. */
    fun nextStart(position: Long): Long = ends.firstOrNull { it[0] > position }?.get(0) ?: Long.MAX_VALUE

    /** The first byte from [from] on, below [length], that isn't held; -1 if all are. */
    fun firstGap(from: Long, length: Long): Long {
        var at = from
        for (span in ends) {
            if (span[1] <= at) continue
            if (span[0] > at) break
            at = span[1]
        }
        return if (at < length) at else -1
    }
}
