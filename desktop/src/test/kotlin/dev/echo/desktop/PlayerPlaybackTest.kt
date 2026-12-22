package dev.echo.desktop

import dev.echo.player.data.Track
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch

/**
 * The queue and the volume with VLC really playing. Silent WAV files on disk stand in for
 * tracks: YouTube now and then refuses a stream link (HTTP 403), which has nothing to do with
 * what is checked here, and nothing is heard.
 */
class PlayerPlaybackTest {

    private val files = HashMap<String, File>()
    /** Ids whose lookup waits until the test is over: they never start. */
    private val held = HashSet<String>()
    private val over = CountDownLatch(1)
    private val player = Player.create(muted = true, resolve = { id ->
        if (id in held) over.await()
        files.getValue(id).absolutePath
    })!!

    @After
    fun tearDown() {
        player.release()
        over.countDown()
        files.values.forEach { it.delete() }
    }

    /** A track of [seconds] of silence. */
    private fun track(id: String, seconds: Int = 60): Track {
        val rate = 8000
        val n = rate * seconds
        val wav = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        wav.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(n * 2)
        files[id] = File.createTempFile("echo-play-$id-", ".wav").apply { writeBytes(wav.array()) }
        return Track(id, "Песня $id", "Артист", seconds.toLong(), null)
    }

    /** The timer "at the end of the track" stops there, whatever repeat or crossfade say, and only once. */
    @Test
    fun sleepAtTheEndOfTheTrack() {
        val a = track("a", 4)
        val b = track("b", 4)
        player.crossfadeMs = 2_000
        player.setRepeat(Repeat.All)
        val heard = mutableListOf<Pair<String, Long>>()
        player.onHeard = { t, ms -> synchronized(heard) { heard += t.id to ms } }
        player.play(a, listOf(a, b))
        waitFor("заиграл") { player.state.value.playing }
        player.sleep.atEndOfTrack()
        waitFor("остановился") { player.sleep.state.value == SleepState.Off && !player.state.value.playing }
        Thread.sleep(1500)
        assertEquals("a", player.state.value.current?.id)
        assertEquals(false, player.state.value.playing)
        val (id, ms) = synchronized(heard) { heard.single() }
        assertEquals("a", id)
        assertTrue("засчитано $ms мс из 4000", ms in 2500..4500)
        // Used up: started again, it goes on to the next one as usual.
        player.toggle()
        waitFor("следующий") { player.state.value.current?.id == "b" }
    }

    /** After the chosen time the music pauses where it is, and the volume is what it was. */
    @Test
    fun sleepAfterAWhile() {
        val a = track("a")
        player.setVolume(70)
        player.play(a, listOf(a))
        waitFor("заиграл") { player.state.value.playing }
        player.sleep.start(0)
        waitFor("пауза") { player.sleep.state.value == SleepState.Off }
        assertEquals(false, player.state.value.playing)
        assertEquals(70, player.state.value.volume)
        assertTrue(player.state.value.positionMs > 3_000)
    }

    @Test
    fun endlessQueueGrowsAndSkipsAreReported() {
        val (a, b, c) = listOf(track("a"), track("b"), track("c"))
        // "b" can't start before it's skipped, however slow this computer is between the skips.
        held += "b"
        val left = mutableListOf<Triple<String, Boolean, Boolean>>()
        player.onLeave = { track, completed, skipped -> synchronized(left) { left += Triple(track.id, completed, skipped) } }

        // One track and a source of two more: the queue is already low, so it grows at once.
        player.play(a, listOf(a), source = { listOf(b, c) })
        waitFor("очередь выросла") { player.state.value.queue.size == 3 }
        assertTrue(player.state.value.endless)

        waitFor("играет") { player.state.value.positionMs > 1_000 }
        player.next() // after a second: a skip
        assertEquals("b", player.state.value.current?.id)
        assertEquals(listOf(Triple("a", false, true)), synchronized(left) { left.toList() })

        // A track that never started doesn't count.
        player.next()
        assertEquals("c", player.state.value.current?.id)
        assertEquals(1, synchronized(left) { left.size })
    }

    /** The level set by hand holds when the next track starts; VLC used to come back at 100. */
    @Test
    fun volumeHoldsAcrossTracks() {
        val tracks = listOf(track("a"), track("b"), track("c"))
        player.setVolume(30)
        player.play(tracks[0], tracks)
        waitFor("играет") { player.state.value.positionMs > 1_000 }
        player.next()
        waitFor("второй трек") { player.state.value.index == 1 && player.state.value.positionMs > 0 }
        assertVolumeHolds(30)
        assertEquals("громкость в UI", 30, player.state.value.volume)
        player.clear()
        assertEquals("громкость после очистки очереди", 30, player.state.value.volume)
    }

    /**
     * A level set while nothing plays (VLC has no sound output then) is the one the next track
     * plays at. VLC opens a new output for every track, after "playing", at the level Windows
     * keeps for the app: a change made in between used to be lost.
     */
    @Test
    fun volumeSetWhileStoppedHoldsOnTheNextTrack() {
        val tracks = listOf(track("a"), track("b"))
        player.setVolume(30)
        player.play(tracks[0], tracks)
        waitFor("играет") { player.state.value.positionMs > 1_000 }
        waitFor("громкость VLC 30") { player.outputVolume() == 30 }
        player.clear()
        waitFor("вывод звука закрыт") { player.outputVolume() < 0 }
        player.setVolume(55)
        player.play(tracks[1], tracks)
        waitFor("играет снова") { player.state.value.positionMs > 1_000 }
        assertVolumeHolds(55)
    }

    /**
     * The level VLC's output really has stays at [expected]. A new output opens a moment after
     * the track starts (-1 until then) and gets our level right after: give it a few seconds to
     * get there, then watch that it stays.
     */
    private fun assertVolumeHolds(expected: Int) {
        val settle = System.currentTimeMillis() + 10_000
        while (player.outputVolume() != expected && System.currentTimeMillis() < settle) Thread.sleep(50)
        val seen = mutableListOf<Int>()
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until) {
            seen += player.outputVolume()
            Thread.sleep(100)
        }
        assertTrue("громкость VLC: $seen", seen.filter { it >= 0 }.let { it.isNotEmpty() && it.all { v -> v == expected } })
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 30_000
        while (!condition()) {
            if (System.currentTimeMillis() >= deadline) throw AssertionError("не дождался: $what; ${player.state.value.copy(queue = emptyList())}")
            Thread.sleep(50)
        }
    }
}
