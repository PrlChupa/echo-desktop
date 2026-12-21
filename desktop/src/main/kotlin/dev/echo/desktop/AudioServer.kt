package dev.echo.desktop

import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/**
 * Serves [cache] to VLC on 127.0.0.1: `/audio/<id>`, with Range requests so seeking works.
 * Only this computer can connect.
 *
 * Plain blocking sockets, one thread per request, on purpose: the JDK's own HTTP server needs a
 * NIO selector, and on some Windows setups the selector's internal pipe can't be created, which
 * killed the app at start.
 */
class AudioServer(private val cache: AudioCache) {

    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())

    init {
        thread(name = "audio-server", isDaemon = true) {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break // stopped
                }
                thread(name = "audio-request", isDaemon = true) { client.use(::handle) }
            }
        }
    }

    /** Where VLC finds the audio of [id]. */
    fun url(id: String) = "http://127.0.0.1:${socket.localPort}/audio/$id"

    fun stop() {
        runCatching { socket.close() }
    }

    private fun handle(client: Socket) {
        try {
            val input = client.getInputStream()
            val requestLine = readLine(input) ?: return
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val (method, path) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
            serve(method, path, headers, BufferedOutputStream(client.getOutputStream(), 64 * 1024))
        } catch (_: IOException) {
            // VLC closed the connection (seek, next track) or the download failed: nothing to do.
        }
    }

    private fun serve(method: String, path: String, headers: Map<String, String>, out: BufferedOutputStream) {
        if (!path.startsWith("/audio/")) {
            respond(out, "404 Not Found")
            return
        }
        val id = URLDecoder.decode(path.removePrefix("/audio/"), Charsets.UTF_8)
        val audio = try {
            cache.open(id).also { it.length() } // waits for the first chunk; fails fast if YouTube does
        } catch (e: Exception) {
            respond(out, "502 Bad Gateway")
            return
        }
        val length = audio.length()
        // VLC asks for "bytes=N-" when it starts or seeks.
        val start = headers["range"]?.let { Regex("bytes=(\\d+)-").find(it)?.groupValues?.get(1)?.toLongOrNull() }
        val from = (start ?: 0).coerceIn(0, length)

        val head = buildString {
            append(if (start != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Content-Length: ${length - from}\r\n")
            if (start != null) append("Content-Range: bytes $from-${length - 1}/$length\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(head.toByteArray(Charsets.US_ASCII))
        if (method == "HEAD") {
            out.flush()
            return
        }

        // A seek: the download goes there now rather than this waiting for all the bytes before.
        audio.want(from)
        val buffer = ByteArray(64 * 1024)
        var position = from
        while (position < length) {
            val n = audio.read(position, buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            // At once: a download that trickles in would otherwise reach VLC only 64 KB at a time,
            // and after a seek VLC waited a second or more for the first of it.
            out.flush()
            position += n
        }
        out.flush()
    }

    private fun respond(out: BufferedOutputStream, status: String) {
        out.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    /** One header line, without the CRLF; null at the end of the stream. */
    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (line.isEmpty()) null else line.toString()
            if (b == '\n'.code) return line.toString().trimEnd('\r')
            line.append(b.toChar())
            if (line.length > 8192) throw IOException("Header too long")
        }
    }
}
