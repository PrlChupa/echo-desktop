package dev.echo.desktop

import java.io.File

/**
 * The VLC that comes inside Echo's installer (build.gradle.kts, bundleVlc): libVLC and all its
 * plugins in the app's resources folder. With it nobody has to install VLC separately, and Echo
 * always plays with the VLC it was tested with, whatever version (if any) the computer has.
 */
object BundledVlc {
    /** The folder with libvlc.dll; null when running without it (tests, a build from before). */
    val dir: File?
        get() = System.getProperty("compose.application.resources.dir")
            ?.let { File(it, "vlc") }
            ?.takeIf { File(it, "libvlc.dll").isFile && File(it, "plugins").isDirectory }

    /**
     * Makes vlcj's search look in [dir] first. It tries the JNA library path before the installed
     * VLC (vlcj's DiscoveryProviderPriority), and points VLC at the plugins next to the library it
     * found. Without a bundled copy nothing changes: an installed VLC is used, as before.
     */
    fun prefer() {
        val dir = dir ?: return
        val old = System.getProperty("jna.library.path")?.takeIf { it.isNotBlank() }
        System.setProperty("jna.library.path", listOfNotNull(dir.absolutePath, old).joinToString(File.pathSeparator))
    }

    /**
     * VLC keeps a list of its plugins (plugins/plugins.dat), checked against each file's size and
     * time. Every copy on the way here (the build, the installer) gives the files new times, and
     * with a stale list VLC opens all 360 plugins at every start, hundreds of MB. So once after
     * each install or update, the list is made again for the files as they are here (VLC itself
     * does it, asked with --reset-plugins-cache), and a note of those files is left beside it.
     * Before the first sound: call after discovery, before the player's own VLC starts.
     */
    fun refreshPluginList(start: (Array<String>) -> AutoCloseable) {
        val plugins = dir?.resolve("plugins") ?: return
        val note = File(plugins, NOTE)
        val now = fingerprint(plugins)
        if (File(plugins, "plugins.dat").isFile && runCatching { note.readText() }.getOrNull() == now) return
        runCatching {
            start(arrayOf("--reset-plugins-cache", "--quiet", "--no-video")).close()
            note.writeText(now)
        }
    }

    /** Every plugin's name, size and time: changes whenever the files do. */
    internal fun fingerprint(plugins: File): String {
        val files = plugins.walkTopDown().filter { it.isFile && it.extension == "dll" }.sortedBy { it.path }
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        for (f in files) hash.update("${f.relativeTo(plugins).path}|${f.length()}|${f.lastModified()}\n".toByteArray())
        return hash.digest().joinToString("") { "%02x".format(it) }
    }

    private const val NOTE = "echo-plugins.note"

    /** Which VLC plays, for problem reports: Echo's own, or the one installed on the computer. */
    val origin: String get() = if (dir != null) "bundled" else "installed"
}
