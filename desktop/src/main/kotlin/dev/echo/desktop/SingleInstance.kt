package dev.echo.desktop

import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.StandardOpenOption
import kotlin.concurrent.thread

/**
 * One Echo at a time. The first copy holds a lock in [dir] and listens on a loopback port;
 * a second launch (say, the desktop shortcut while Echo sits in the tray) asks the first one
 * to show its window and quits. The installer knocks with [QUIT] before replacing files, so an
 * update never meets an Echo hiding in the tray with its libraries locked.
 */
object SingleInstance {
    /** Byte a second launch sends: bring the window forward. */
    const val SHOW = 1

    /** Byte the installer sends (see packaging/main.wxs): save and exit. */
    const val QUIT = 2

    private var lock: FileLock? = null
    private var server: ServerSocket? = null

    /**
     * True if this is the only copy; then [onShow] runs whenever another launch knocks, and
     * [onQuit] when the installer asks Echo to step aside.
     * False if another copy is running: it has been asked to show itself, this one should exit.
     */
    fun claim(dir: File, onQuit: () -> Unit = {}, onShow: () -> Unit): Boolean {
        dir.mkdirs()
        val portFile = File(dir, "instance.port")
        val channel = FileChannel.open(File(dir, "instance.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        val held = try {
            channel.tryLock()
        } catch (_: IOException) {
            null
        }
        if (held == null) {
            channel.close()
            knock(portFile)
            return false
        }
        lock = held
        runCatching {
            val socket = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
            server = socket
            portFile.writeText(socket.localPort.toString())
            thread(name = "single-instance", isDaemon = true) {
                while (!socket.isClosed) {
                    try {
                        val message = socket.accept().use { it.getInputStream().read() }
                        if (message == QUIT) onQuit() else onShow()
                    } catch (_: IOException) {
                        break
                    }
                }
            }
        }
        return true
    }

    private fun knock(portFile: File) {
        val port = runCatching { portFile.readText().trim().toInt() }.getOrNull() ?: return
        runCatching { Socket(InetAddress.getLoopbackAddress(), port).use { it.getOutputStream().write(SHOW) } }
    }
}
