package dev.echo.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The VLC inside the installer: found where the installer puts it; its plugin list made again only when the files change. */
class BundledVlcTest {

    private fun withResources(block: (vlc: File) -> Unit) {
        val root = File.createTempFile("echo-resources", "").apply { delete(); mkdirs() }
        val vlc = File(root, "vlc").apply { mkdirs() }
        val old = System.getProperty("compose.application.resources.dir")
        System.setProperty("compose.application.resources.dir", root.path)
        try {
            block(vlc)
        } finally {
            if (old == null) System.clearProperty("compose.application.resources.dir")
            else System.setProperty("compose.application.resources.dir", old)
        }
    }

    @Test
    fun withoutAWholeCopyTheInstalledVlcIsUsed() = withResources { vlc ->
        assertNull(BundledVlc.dir) // empty folder
        File(vlc, "libvlc.dll").writeText("x")
        assertNull(BundledVlc.dir) // no plugins
        File(vlc, "plugins").mkdirs()
        assertEquals(vlc.absolutePath, BundledVlc.dir?.absolutePath)
        assertEquals("bundled", BundledVlc.origin)
    }

    @Test
    fun thePluginListIsMadeOnceAfterEachInstall() = withResources { vlc ->
        File(vlc, "libvlc.dll").writeText("x")
        val plugins = File(vlc, "plugins/codec").apply { mkdirs() }.parentFile
        val codec = File(plugins, "codec/libavcodec_plugin.dll").apply { writeText("a") }
        var made = 0
        val start: (Array<String>) -> AutoCloseable = { args ->
            assertTrue("--reset-plugins-cache" in args)
            made++
            File(plugins, "plugins.dat").writeText("list")
            AutoCloseable {}
        }

        BundledVlc.refreshPluginList(start) // just installed: made
        BundledVlc.refreshPluginList(start) // next start: nothing to do
        assertEquals(1, made)

        // An update brings new files: made again.
        codec.writeText("bb")
        codec.setLastModified(codec.lastModified() + 5_000)
        BundledVlc.refreshPluginList(start)
        assertEquals(2, made)

        // The list itself gone: made again.
        File(plugins, "plugins.dat").delete()
        BundledVlc.refreshPluginList(start)
        assertEquals(3, made)
    }

    @Test
    fun aFailedAttemptIsTriedAgainNextTime() = withResources { vlc ->
        File(vlc, "libvlc.dll").writeText("x")
        File(vlc, "plugins").mkdirs()
        var tries = 0
        BundledVlc.refreshPluginList { tries++; error("VLC didn't start") }
        BundledVlc.refreshPluginList { tries++; AutoCloseable {} }
        assertEquals(2, tries)
    }
}
