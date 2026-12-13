package dev.echo.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GraphicsTest {

    private val gb = 1024L * 1024 * 1024

    @Test
    fun weakMachinesAreFewCoresOrLittleMemory() {
        assertTrue(Graphics.isWeak(cores = 4, memoryBytes = 8 * gb)) // a 2015 dual-core i5, 4 threads
        assertTrue(Graphics.isWeak(cores = 8, memoryBytes = 4 * gb)) // 4 GB of memory
        assertFalse(Graphics.isWeak(cores = 6, memoryBytes = 8 * gb))
        assertFalse(Graphics.isWeak(cores = 8, memoryBytes = 0)) // memory unknown: by cores only
    }

    @Test
    fun theChoiceIsRemembered() {
        val file = File(File.createTempFile("echo", "").apply { delete() }, "settings.properties")
        assertEquals(Graphics.weakMachine, Settings(file).liteGraphics) // the machine decides at first
        Settings(file).liteGraphics = true
        assertTrue(Settings(file).liteGraphics)
        Settings(file).liteGraphics = false
        assertFalse(Settings(file).liteGraphics)
    }

    @Test
    fun meterBarsBobBetweenAQuarterAndFull() {
        assertEquals(0.25f, bob(0, 500), 1e-4f)
        assertEquals(1f, bob(500, 500), 1e-4f)
        assertEquals(0.625f, bob(750, 500), 1e-4f)
        assertEquals(0.25f, bob(1000, 500), 1e-4f)
    }
}
