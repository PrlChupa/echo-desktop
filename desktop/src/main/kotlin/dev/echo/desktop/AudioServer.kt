package dev.echo.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/**
 * Serves [cache] to VLC on 127.0.0.1: `/audio/<id>`, with Range requests so seeking works.
 * Only this computer can connect.
 */
class AudioServer(private val cache: AudioCache) {

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newCachedThreadPool { r -> Thread(r, "audio-server").apply { isDaemon = true } }
        createContext("/audio/") { exchange -> exchange.use(::serve) }
        start()
    }

    /** Where VLC finds the audio of [id]. */
    fun url(id: String) = "http://127.0.0.1:${server.address.port}/audio/$id"

    fun stop() = server.stop(0)

    private fun serve(exchange: HttpExchange) {
        val id = exchange.requestURI.path.removePrefix("/audio/")
        val audio = try {
            cache.open(id).also { it.length() } // waits for the first chunk; fails fast if YouTube does
        } catch (e: Exception) {
            exchange.sendResponseHeaders(502, -1)
            return
        }
        val length = audio.length()
        // VLC asks for "bytes=N-" when it starts or seeks.
        val start = exchange.requestHeaders.getFirst("Range")
            ?.let { Regex("bytes=(\\d+)-").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        val from = (start ?: 0).coerceIn(0, length)

        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        exchange.responseHeaders.add("Content-Type", "application/octet-stream")
        if (start != null) {
            exchange.responseHeaders.add("Content-Range", "bytes $from-${length - 1}/$length")
            exchange.sendResponseHeaders(206, length - from)
        } else {
            exchange.sendResponseHeaders(200, length)
        }
        if (exchange.requestMethod == "HEAD") return

        val buffer = ByteArray(64 * 1024)
        var position = from
        try {
            exchange.responseBody.use { out ->
                while (position < length) {
                    val n = audio.read(position, buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    position += n
                }
            }
        } catch (_: IOException) {
            // VLC closed the connection (seek, next track) or the download failed: nothing to do.
        }
    }
}
