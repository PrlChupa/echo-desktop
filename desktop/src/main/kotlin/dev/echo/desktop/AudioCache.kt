package dev.echo.desktop

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Recently played audio on disk, at most [maxBytes], least recently played evicted first.
 *
 * A track that isn't cached yet is downloaded in [chunkBytes] ranges (googlevideo serves a whole file
 * slower than it plays) into a `.part` file; readers get its bytes as soon as they arrive.
 * [urlFor] gives the stream URL of a track id, [invalidate] drops one that stopped working.
 */
class AudioCache(
    private val dir: File,
    private val http: OkHttpClient,
    private val urlFor: (String) -> String,
    private val invalidate: (String) -> Unit,
    private val maxBytes: Long = 512L * 1024 * 1024,
    private val chunkBytes: Long = 2L * 1024 * 1024,
    private val userAgent: String? = null,
) {
    private val downloads = ConcurrentHashMap<String, Download>()
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "audio-download").apply { isDaemon = true } }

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
        val download = downloads.computeIfAbsent(id) { Download(id).also { pool.execute(it) } }
        return Audio.Partial(download)
    }

    /**
     * Starts downloading [id] in the background, unless it's on disk or on its way already:
     * the track about to play is then read from disk the moment it starts.
     */
    fun prefetch(id: String) {
        if (!file(id).exists()) downloads.computeIfAbsent(id) { Download(id).also { pool.execute(it) } }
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
        }
    }

    internal inner class Download(private val id: String) : Runnable {
        private val part = File(dir, "${safe(id)}.part")
        private val lock = Object()
        private var length = -1L
        private var downloaded = 0L
        private var failure: IOException? = null
        private var completed = false

        override fun run() {
            try {
                RandomAccessFile(part, "rw").use { out ->
                    var url = urlFor(id)
                    var refreshed = false
                    while (length < 0 || downloaded < length) {
                        val end = downloaded + chunkBytes - 1
                        val request = Request.Builder().url(url).header("Range", "bytes=$downloaded-$end")
                        userAgent?.let { request.header("User-Agent", it) }
                        http.newCall(request.build()).execute().use { response ->
                            if (response.code == 403 && !refreshed) {
                                // The link expired: get a fresh one once.
                                invalidate(id)
                                url = urlFor(id)
                                refreshed = true
                                return@use
                            }
                            if (response.code != 206 && response.code != 200) throw IOException("HTTP ${response.code}")
                            val total = response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                                ?: response.body.contentLength().takeIf { response.code == 200 }
                                ?: throw IOException("Нет размера файла")
                            synchronized(lock) {
                                length = total
                                lock.notifyAll()
                            }
                            val input = response.body.byteStream()
                            val buffer = ByteArray(64 * 1024)
                            out.seek(downloaded)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                synchronized(lock) {
                                    downloaded += n
                                    lock.notifyAll()
                                }
                            }
                        }
                    }
                }
                // Under the lock: Windows can't rename a file that a reader has open.
                synchronized(lock) {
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
                // Finished or failed: the next open() reads the file or starts over.
                downloads.remove(id, this)
            }
        }

        fun awaitLength(): Long = synchronized(lock) {
            while (length < 0) {
                failure?.let { throw it }
                lock.wait()
            }
            length
        }

        fun read(position: Long, buffer: ByteArray): Int {
            val total = awaitLength()
            if (position >= total) return -1
            synchronized(lock) {
                while (downloaded <= position) {
                    failure?.let { throw it }
                    lock.wait()
                }
                // Once complete, the bytes live in the renamed file.
                val source = if (completed) file(id) else part
                return RandomAccessFile(source, "r").use { raf ->
                    raf.seek(position)
                    raf.read(buffer, 0, (downloaded - position).coerceAtMost(buffer.size.toLong()).toInt())
                }
            }
        }
    }
}
