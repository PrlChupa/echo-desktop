package dev.echo.desktop

import dev.echo.player.data.Track
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Queue editing, shuffle and repeat. Made-up tracks: nothing actually plays, only the queue is checked. */
class PlayerQueueTest {

    // Each track stays "loading" until the test is over: nothing plays, and nothing fails and moves on.
    private val over = java.util.concurrent.CountDownLatch(1)
    private val player = Player.create(muted = true, resolve = {
        over.await(10, java.util.concurrent.TimeUnit.SECONDS)
        throw java.io.IOException("test over")
    })!!
    private fun track(id: String) = Track(id, "Песня $id", "Артист", 200, null)
    private val abcde = "abcde".map { track(it.toString()) }

    private val ids get() = player.state.value.queue.joinToString("") { it.id }
    private val current get() = player.state.value.current?.id

    @After
    fun tearDown() {
        over.countDown()
        player.release()
    }

    @Test
    fun anEndlessQueueGrowsWhenAskedEvenWithTracksAhead() {
        var batch = 0
        val asked = java.util.concurrent.atomic.AtomicInteger()
        player.play(abcde[0], abcde) {
            asked.incrementAndGet()
            batch++
            (1..5).map { track("w$batch-$it") }
        }
        // Four tracks ahead: more than the queue keeps by itself, so it doesn't grow yet.
        Thread.sleep(300)
        assertEquals(0, asked.get())
        // Scrolled to the end of the list: the next batch comes now.
        player.loadMore()
        val until = System.currentTimeMillis() + 20_000
        while (player.state.value.queue.size < 10 && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(10, player.state.value.queue.size)
        assertFalse(player.state.value.growing)
        // Not an endless queue: nothing to ask.
        player.play(abcde[0], abcde)
        player.loadMore()
        Thread.sleep(200)
        assertEquals(1, asked.get())
    }

    @Test
    fun playNextGoesRightAfterTheCurrentTrack() {
        player.play(abcde[1], abcde) // playing "b"
        player.playNext(track("x"))
        assertEquals("abxcde", ids)
        player.playNext(track("e")) // already queued: moves up instead of doubling
        assertEquals("abexcd", ids)
        player.playNext(track("b")) // the playing one stays put
        assertEquals("abexcd", ids)
        assertEquals("b", current)
    }

    @Test
    fun addToQueueAppendsOrStartsPlaying() {
        player.addToQueue(track("x"))
        assertEquals("x", current)
        player.addToQueue(track("y"))
        assertEquals("xy", ids)
    }

    @Test
    fun removingKeepsTheRightTrackPlaying() {
        player.play(abcde[2], abcde) // "c"
        player.remove(0)
        assertEquals("bcde", ids)
        assertEquals("c", current)
        player.remove(1) // the playing one: moves on to "d"
        assertEquals("bde", ids)
        assertEquals("d", current)
        player.clear()
        assertEquals("", ids)
        assertNull(current)
    }

    @Test
    fun skipToJumps() {
        player.play(abcde[0], abcde)
        player.skipTo(3)
        assertEquals("d", current)
    }

    @Test
    fun shuffleKeepsThePastAndRestoresTheOrder() {
        val many = (1..30).map { track("t$it") }
        player.play(many[4], many)
        player.toggleShuffle()
        val shuffled = player.state.value.queue
        assertTrue(player.state.value.shuffle)
        assertEquals(many.take(5), shuffled.take(5)) // played and current stay
        assertEquals(many.toSet(), shuffled.toSet())
        assertNotEquals(many, shuffled) // 25! orders: a fixed result would be a bug

        player.addToQueue(track("new"))
        player.skipTo(10)
        val playing = current
        player.toggleShuffle()
        assertFalse(player.state.value.shuffle)
        assertEquals(many.map { it.id } + "new", player.state.value.queue.map { it.id })
        assertEquals(playing, current) // the same track keeps playing
    }

    @Test
    fun repeatCyclesAndAllWrapsAround() {
        player.play(abcde[4], abcde) // the last one
        assertEquals(Repeat.All, player.state.value.repeat) // a finite queue loops out of the box
        player.next()
        assertEquals("a", current)

        player.cycleRepeat()
        assertEquals(Repeat.One, player.state.value.repeat)
        player.next() // a manual "next" still moves on
        assertEquals("b", current)
        player.cycleRepeat()
        assertEquals(Repeat.Off, player.state.value.repeat)
        player.cycleRepeat()
        assertEquals(Repeat.All, player.state.value.repeat)
    }

    @Test
    fun previousOnTheFirstTrackGoesToTheLast() {
        player.play(abcde[0], abcde)
        player.previous()
        assertEquals("e", current)
        player.previous()
        assertEquals("d", current)
    }

    @Test
    fun repeatOffStopsAtTheEnd() {
        player.setRepeat(Repeat.Off)
        player.play(abcde[4], abcde)
        player.next()
        assertEquals("e", current)
        assertFalse(player.state.value.playing)
        player.play(abcde[0], abcde)
        player.previous() // the start of "a" again, not "e"
        assertEquals("a", current)
    }

    @Test
    fun anEndlessQueueNeverWraps() {
        val wave = abcde.take(2)
        player.play(wave[1], wave) { emptyList() } // the wave has nothing more right now
        player.next()
        assertEquals("b", current) // waits for more instead of going back to "a"
        player.play(wave[0], wave) { emptyList() }
        player.previous()
        assertEquals("a", current)
    }

    @Test
    fun aShuffledQueueGoesRoundToo() {
        player.play(abcde[0], abcde)
        player.toggleShuffle()
        val order = ids
        repeat(5) { player.next() }
        assertEquals(order.first().toString(), current) // round and back to the start
        assertEquals(order, ids)
    }
}

/** A track that won't play is passed over, like a radio would; several in a row stop playback with the reason. */
class PlayerFailureTest {

    private fun track(id: String) = Track(id, "Песня $id", "Артист", 200, null)
    private val abcde = "abcde".map { track(it.toString()) }
    private val release = java.util.concurrent.CountDownLatch(1)
    private var player: Player? = null

    @After
    fun tearDown() {
        release.countDown()
        player?.release()
    }

    private fun waitFor(what: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!what() && System.currentTimeMillis() < until) Thread.sleep(20)
    }

    @Test
    fun aBrokenTrackIsPassedOver() {
        // "a" is gone from YouTube; "b" takes its time to load, long enough to look at.
        val p = Player.create(muted = true, resolve = { id ->
            if (id == "a") throw java.io.IOException("Video unavailable")
            release.await(5, java.util.concurrent.TimeUnit.SECONDS)
            throw java.io.IOException("test over")
        })!!
        player = p
        p.play(abcde[0], abcde)
        waitFor { p.state.value.current?.id == "b" }
        assertEquals("b", p.state.value.current?.id)
        assertNull(p.state.value.error)
    }

    @Test
    fun severalBrokenInARowStopWithTheReason() {
        val p = Player.create(muted = true, resolve = {
            throw org.schabi.newpipe.extractor.exceptions.ReCaptchaException("429", "https://youtube.com")
        })!!
        player = p
        p.play(abcde[0], abcde)
        waitFor { p.state.value.error != null }
        // a, b and c passed over; d is where it gives up.
        assertEquals("d", p.state.value.current?.id)
        assertEquals(S.youtubeLimited, p.state.value.error)
        assertFalse(p.state.value.loading)
    }
}
