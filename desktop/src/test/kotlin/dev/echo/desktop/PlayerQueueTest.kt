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

    private val player = Player.create(muted = true)!!
    private fun track(id: String) = Track(id, "Песня $id", "Артист", 200, null)
    private val abcde = "abcde".map { track(it.toString()) }

    private val ids get() = player.state.value.queue.joinToString("") { it.id }
    private val current get() = player.state.value.current?.id

    @After
    fun tearDown() = player.release()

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
        val until = System.currentTimeMillis() + 3_000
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
        assertEquals(Repeat.Off, player.state.value.repeat)
        player.cycleRepeat()
        assertEquals(Repeat.All, player.state.value.repeat)
        player.next()
        assertEquals("a", current)

        player.cycleRepeat()
        assertEquals(Repeat.One, player.state.value.repeat)
        player.next() // a manual "next" still moves on
        assertEquals("b", current)
        player.cycleRepeat()
        assertEquals(Repeat.Off, player.state.value.repeat)
    }
}
