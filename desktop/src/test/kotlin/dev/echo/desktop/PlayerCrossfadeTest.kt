package dev.echo.desktop

import dev.echo.player.data.Track
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The smooth transition, with VLC really playing: short silent WAV files on disk stand in for
 * tracks, so nothing is heard and no network is needed.
 */
class PlayerCrossfadeTest {

    private val files = HashMap<String, File>()
    private val resolves = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Ids whose first lookup fails, like a stream that won't open in time. */
    private val failFirst = HashSet<String>()
    private val player = Player.create(muted = true, resolve = { id ->
        val n = resolves.merge(id, 1, Int::plus)!!
        if (id in failFirst && n == 1) throw java.io.IOException("not yet")
        files.getValue(id).absolutePath
    })!!
    private val left = mutableListOf<Triple<String, Boolean, Boolean>>()

    init {
        player.onLeave = { t, completed, skipped -> synchronized(left) { left += Triple(t.id, completed, skipped) } }
    }

    @After
    fun tearDown() {
        player.release()
        files.values.forEach { it.delete() }
    }

    /** A track of [seconds] of silence. */
    private fun track(id: String, seconds: Int): Track {
        val rate = 8000
        val n = rate * seconds
        val wav = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        wav.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        wav.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        wav.put("data".toByteArray()).putInt(n * 2)
        files[id] = File.createTempFile("echo-fade-$id-", ".wav").apply { writeBytes(wav.array()) }
        return Track(id, "Песня $id", "Артист", seconds.toLong(), null)
    }

    private fun waitFor(what: String, seconds: Int = 20, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + seconds * 1000L
        while (!condition()) {
            assertTrue("не дождался: $what", System.currentTimeMillis() < deadline)
            Thread.sleep(10)
        }
    }

    private val current get() = player.state.value.current?.id

    /** Watches the state in the background: which tracks it showed, in order, and whether two ever played. */
    private inner class Watch : Thread() {
        val shown = mutableListOf<String?>()
        var fadeSeen = false
        var twoPlaying = false
        @Volatile var on = true
        override fun run() {
            while (on) {
                val id = current
                synchronized(shown) { if (shown.lastOrNull() != id) shown += id }
                if (player.fading) fadeSeen = true
                if (player.playingCount() >= 2) twoPlaying = true
                sleep(15)
            }
        }
        fun done(): List<String?> { on = false; join(); return synchronized(shown) { shown.toList() } }
    }

    @Test
    fun theNextTrackFadesInBeforeTheLastEnds() {
        val tracks = listOf(track("a", 6), track("b", 6), track("c", 6))
        player.crossfadeMs = 2_000
        player.setRepeat(Repeat.Off)
        val watch = Watch().apply { start() }
        player.play(tracks[0], tracks)
        waitFor("играет a") { player.state.value.playing && current == "a" }
        val began = System.currentTimeMillis()
        waitFor("переход на b") { current == "b" }
        val after = System.currentTimeMillis() - began
        // The state moves to "b" as the fade begins, about two seconds before "a" ends.
        assertTrue("переключилось через $after мс", after in 3_000..5_700)
        val s = player.state.value
        assertTrue(s.playing)
        assertFalse(s.loading)
        assertTrue("позиция нового трека: ${s.positionMs}", s.positionMs < 1_500)
        assertEquals(6_000L, s.lengthMs)
        assertTrue(player.fading)
        assertEquals(2, player.playingCount())
        // "a" counted once, as played to the end.
        assertEquals(listOf(Triple("a", true, false)), synchronized(left) { left.toList() })
        waitFor("переход закончился", 15) { !player.fading }
        waitFor("старый трек остановлен", 10) { player.playingCount() == 1 }
        assertEquals("b", current)
        // On to "c" the same way, then the end of the queue.
        waitFor("переход на c") { current == "c" }
        waitFor("конец очереди") { !player.state.value.playing }
        assertEquals(listOf("a", "b", "c"), synchronized(left) { left.map { it.first } })
        assertTrue(synchronized(left) { left.all { it.second } })
        // The state never went back to an older track.
        assertEquals(listOf("a", "b", "c"), watch.done())
        assertTrue(watch.fadeSeen && watch.twoPlaying)
    }

    @Test
    fun skippingDuringAFadeEndsItAtOnce() {
        val tracks = listOf(track("a", 6), track("b", 6), track("c", 6))
        player.crossfadeMs = 3_000
        player.play(tracks[0], tracks)
        waitFor("переход на b") { current == "b" && player.fading }
        player.next()
        assertFalse(player.fading)
        assertEquals("c", current)
        waitFor("играет c") { player.state.value.playing }
        Thread.sleep(300)
        assertEquals(1, player.playingCount())
        assertEquals(listOf("a", "b"), synchronized(left) { left.map { it.first } })
    }

    @Test
    fun pausingDuringAFadeKeepsOnlyTheNewTrack() {
        val tracks = listOf(track("a", 6), track("b", 6))
        player.crossfadeMs = 3_000
        player.play(tracks[0], tracks)
        waitFor("переход на b") { current == "b" && player.fading }
        player.pause()
        assertFalse(player.fading)
        waitFor("пауза") { !player.state.value.playing }
        assertEquals(0, player.playingCount())
        player.resume()
        waitFor("снова играет") { player.state.value.playing }
        assertEquals("b", current)
        assertEquals(1, player.playingCount())
    }

    @Test
    fun offPlaysEachTrackToItsEnd() {
        val tracks = listOf(track("a", 3), track("b", 3))
        player.setRepeat(Repeat.Off)
        val watch = Watch().apply { start() }
        player.play(tracks[0], tracks)
        waitFor("играет a") { player.state.value.playing && current == "a" }
        val began = System.currentTimeMillis()
        waitFor("переход на b") { current == "b" }
        assertTrue(System.currentTimeMillis() - began >= 2_500)
        waitFor("конец") { !player.state.value.playing && player.state.value.current?.id == "b" && player.state.value.positionMs > 0 }
        watch.done()
        assertFalse(watch.fadeSeen)
        assertFalse(watch.twoPlaying)
    }

    @Test
    fun repeatOneDoesntFade() {
        val tracks = listOf(track("a", 4), track("b", 4))
        player.crossfadeMs = 1_500
        player.setRepeat(Repeat.One)
        val watch = Watch().apply { start() }
        player.play(tracks[0], tracks)
        waitFor("играет a") { player.state.value.playing }
        waitFor("a по второму кругу", 20) { synchronized(left) { left.isNotEmpty() } }
        assertEquals("a", current)
        watch.done()
        assertFalse(watch.fadeSeen)
    }

    @Test
    fun aNextTrackNotReadyInTimeGoesThePlainWay() {
        val tracks = listOf(track("a", 4), track("b", 4))
        failFirst += "b"
        player.crossfadeMs = 1_500
        player.setRepeat(Repeat.Off)
        val watch = Watch().apply { start() }
        player.play(tracks[0], tracks)
        waitFor("играет a") { player.state.value.playing && current == "a" }
        val began = System.currentTimeMillis()
        waitFor("переход на b") { current == "b" && player.state.value.playing }
        assertTrue(System.currentTimeMillis() - began >= 3_000)
        assertNull(player.state.value.error)
        watch.done()
        assertFalse(watch.fadeSeen)
    }
}
