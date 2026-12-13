package dev.echo.desktop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioOutputsTest {

    private val speakers = "speakers"
    private val headphones = "bt-headphones"

    @Test
    fun headphonesGoneIsALoss() {
        val listening = OutputSnapshot(headphones, setOf(speakers, headphones))
        // Bluetooth off: Windows drops the headphones and plays through the speakers.
        assertTrue(outputLost(listening, OutputSnapshot(speakers, setOf(speakers))))
        // Unplugged but still listed for a moment as the default: still gone.
        assertTrue(outputLost(listening, OutputSnapshot(headphones, setOf(speakers))))
    }

    @Test
    fun otherChangesAreNot() {
        val speakersOnly = OutputSnapshot(speakers, setOf(speakers))
        // Headphones plugged in: nothing was lost.
        assertFalse(outputLost(speakersOnly, OutputSnapshot(headphones, setOf(speakers, headphones))))
        // Output switched by hand while both still work.
        assertFalse(outputLost(OutputSnapshot(headphones, setOf(speakers, headphones)), OutputSnapshot(speakers, setOf(speakers, headphones))))
        // Another device leaving, not the one in use.
        assertFalse(outputLost(OutputSnapshot(speakers, setOf(speakers, headphones)), speakersOnly))
        // No output at all before: nothing to lose.
        assertFalse(outputLost(OutputSnapshot(null, emptySet()), speakersOnly))
    }

    @Test
    fun theSameOutputComingBackIsBack() {
        // Reconnected and Windows plays through it again.
        assertTrue(outputBack(headphones, OutputSnapshot(headphones, setOf(speakers, headphones))))
        // Still gone, even if Windows hasn't moved the default yet.
        assertFalse(outputBack(headphones, OutputSnapshot(headphones, setOf(speakers))))
        // Back, but the sound goes to the speakers: not ours to start.
        assertFalse(outputBack(headphones, OutputSnapshot(speakers, setOf(speakers, headphones))))
        // Some other headphones.
        assertFalse(outputBack(headphones, OutputSnapshot("other", setOf(speakers, "other"))))
    }

    @Test
    fun musicComesBackOnlyIfTheUnplugStoppedIt() {
        val guard = UnplugPause()
        assertTrue("играла — пауза", guard.lost(playing = true))
        assertTrue("наушники вернулись — играет дальше", guard.back(playing = false))
        assertFalse("второй раз само не включается", guard.back(playing = false))

        // Was paused already when the headphones went: they don't start it.
        assertFalse(guard.lost(playing = false))
        assertFalse(guard.back(playing = false))

        // Started on the speakers in between: nothing to do when the headphones return.
        guard.lost(playing = true)
        guard.played()
        assertFalse(guard.back(playing = true))
        guard.lost(playing = true)
        guard.played()
        assertFalse(guard.back(playing = false))
    }

    /** Asks the real Windows: there is a default output and it's among the working ones. */
    @Test
    fun readsTheOutputsOfThisComputer() {
        val now = AudioOutputs.snapshot()
        assertNotNull("Windows не отдал устройства вывода", now)
        now!!
        println("OUTPUTS default=${now.defaultId} active=${now.activeIds.size}")
        assertTrue("нет ни одного устройства вывода", now.activeIds.isNotEmpty())
        assertTrue("устройство по умолчанию не среди рабочих", now.defaultId in now.activeIds)
    }

    /** Windows takes the notification client: the watch gets going without an error. */
    @Test
    fun watchRegistersWithWindows() {
        val ready = java.util.concurrent.CountDownLatch(1)
        var error: Throwable? = null
        AudioOutputs.watch(onLost = {}, onWatching = { ready.countDown() }, onError = { error = it; ready.countDown() })
        assertTrue("наблюдение не запустилось", ready.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue("ошибка: ${error?.message}", error == null)
    }
}
