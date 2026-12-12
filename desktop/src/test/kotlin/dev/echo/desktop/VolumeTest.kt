package dev.echo.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class VolumeTest {
    private val player = Player.create(muted = true)!!

    @After
    fun tearDown() = player.release()

    private val volume get() = player.state.value.volume

    @Test
    fun volumeStaysWithinRange() {
        player.setVolume(140)
        assertEquals(100, volume)
        player.setVolume(-3)
        assertEquals(0, volume)
        player.setVolume(37)
        assertEquals(37, volume)
    }

    @Test
    fun muteRemembersTheLevel() {
        player.setVolume(42)
        player.toggleMute()
        assertEquals(0, volume)
        player.toggleMute()
        assertEquals(42, volume)
    }

    @Test
    fun volumeSurvivesARestart() {
        val file = File.createTempFile("echo-settings", ".properties").apply { delete(); deleteOnExit() }
        assertEquals(100, Settings(file).volume) // nothing saved yet: full
        Settings(file).volume = 35
        assertEquals(35, Settings(file).volume)
    }
}
