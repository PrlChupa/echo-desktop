package dev.echo.player.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.File
import java.io.IOException

/** How the wave reports a failed fetch. Made-up mixes: nothing goes to YouTube. */
class WaveTest {

    private fun track(id: String) = Track(id, "Песня $id", "Артист $id", 200, null)

    private fun library() = Library(File.createTempFile("library", ".json").apply { delete() }).apply {
        listOf("a", "b", "c", "d").forEach { toggleFavorite(track(it)) }
    }

    private fun caught(wave: Wave): Throwable? =
        try { runBlocking { wave.nextBatch() }; null } catch (e: Throwable) { e }

    @Test
    fun oneMixFailingIsFilledInByTheOthers() {
        val wave = Wave(library(), mix = { seed ->
            if (seed == "a") throw IOException("timeout") else (1..10).map { track("$seed-$it") }
        })
        wave.start()
        val batch = runBlocking { wave.nextBatch() }
        assertTrue(batch.isNotEmpty())
        assertTrue(batch.none { it.id.startsWith("a-") })
    }

    @Test
    fun youTubeLimitingUsIsReportedAsSuch() {
        // One seed fails on the connection, the rest are refused by YouTube: the refusal is what to tell.
        val wave = Wave(library(), mix = { seed ->
            if (seed == "a") throw IOException("timeout") else throw ReCaptchaException("429", "https://youtube.com")
        })
        wave.start()
        assertTrue(caught(wave) is ReCaptchaException)
    }

    @Test
    fun noConnectionIsNotMistakenForLimiting() {
        val wave = Wave(library(), mix = { throw IOException("no route to host") })
        wave.start()
        val e = caught(wave) ?: return fail("expected the failure to come through")
        assertEquals(IOException::class.java, e.javaClass)
    }

    @Test
    fun preparedMixesAreUsedOnceForTheNextBatch() {
        var asked = 0
        val wave = Wave(library(), mix = { seed -> asked++; (1..10).map { track("$seed-$it") } })
        runBlocking { wave.prepare() }
        val prepared = asked
        assertTrue(prepared > 0)
        wave.start()
        val first = runBlocking { wave.nextBatch() }
        assertTrue(first.isNotEmpty())
        assertEquals(prepared, asked) // the wave started on what was fetched ahead
        runBlocking { wave.nextBatch() }
        assertTrue(asked > prepared) // and only once
    }

    @Test
    fun aFailedPreparationIsNotKept() {
        var failing = true
        val wave = Wave(library(), mix = { seed -> if (failing) throw IOException("offline") else (1..10).map { track("$seed-$it") } })
        runBlocking { wave.prepare() }
        failing = false
        wave.start()
        assertTrue(runBlocking { wave.nextBatch() }.isNotEmpty())
    }

    // A track's wave: started from one song, it grows from that song's mix.

    private fun mixOf(seed: String, count: Int = 30) = (1..count).map { track("$seed-$it") }

    @Test
    fun aTracksWaveIsSeededByThatTrackAlone() {
        val asked = mutableListOf<String>()
        val wave = Wave(library(), mix = { seed -> synchronized(asked) { asked += seed }; mixOf(seed) })
        wave.start(from = track("x"))
        assertEquals("x", wave.from.value?.id)
        val batch = runBlocking { wave.nextBatch() }
        assertEquals(listOf("x"), asked) // not the favorites
        assertEquals(20, batch.size)
        assertTrue(batch.all { it.id.startsWith("x-") }) // and no favorite slipped in
    }

    @Test
    fun aTracksWaveLeavesOutDislikedServedTooShortAndRepeatedTracks() {
        val library = library()
        val disliked = track("x-1")
        repeat(2) { library.recordListen(disliked, completed = false, skipped = true) }
        val wave = Wave(library, mix = { seed ->
            listOf(
                track("x"), // the track itself
                disliked,
                track("x-2").copy(durationSec = 20), // a jingle
                track("x-3"),
                track("x-3b").copy(title = "Песня x-3 (Official Video)"), // the same song again
                track("x-4"),
            ) + mixOf("$seed-more", 4)
        })
        wave.start(from = track("x"))
        val ids = runBlocking { wave.nextBatch() }.map { it.id }
        assertTrue("x" !in ids)
        assertTrue("x-1" !in ids)
        assertTrue("x-2" !in ids)
        assertTrue("x-3" in ids != "x-3b" in ids)
        assertTrue("x-4" in ids)
        assertTrue(runBlocking { wave.nextBatch() }.none { it.id in ids }) // nothing twice
    }

    @Test
    fun aTracksWaveKeepsGrowingFromWhatWasHeard() {
        val asked = mutableListOf<String>()
        val wave = Wave(library(), mix = { seed -> synchronized(asked) { asked += seed }; mixOf(seed) })
        wave.start(from = track("x"))
        val first = runBlocking { wave.nextBatch() }
        wave.onListened(first[0], completed = true, skipped = false)
        wave.onListened(first[1], completed = false, skipped = true)
        asked.clear()
        val seen = first.map { it.id }.toMutableSet()
        repeat(4) {
            val batch = runBlocking { wave.nextBatch() }
            assertTrue(batch.isNotEmpty())
            assertTrue(batch.none { it.id in seen })
            seen += batch.map { it.id }
            wave.onListened(batch[0], completed = true, skipped = false)
        }
        assertTrue("x" in asked) // the track itself stays a seed
        assertTrue(first[0].id in asked) // what was heard to the end leads on
        assertTrue(first[1].id !in asked) // what was skipped doesn't
    }

    @Test
    fun myWaveIsTheSameAfterATracksWave() {
        val asked = mutableListOf<String>()
        val wave = Wave(library(), mix = { seed -> synchronized(asked) { asked += seed }; mixOf(seed) })
        wave.start(from = track("x"))
        runBlocking { wave.nextBatch() }
        wave.stop()
        assertEquals(null, wave.from.value)
        asked.clear()
        wave.start()
        assertEquals(null, wave.from.value)
        assertTrue(runBlocking { wave.nextBatch() }.isNotEmpty())
        assertTrue(asked.isNotEmpty() && asked.all { it in setOf("a", "b", "c", "d") }) // seeded by favorites again
    }

    @Test
    fun whatWasPreparedForMyWaveIsKeptThroughATracksWave() {
        var asked = 0
        val wave = Wave(library(), mix = { seed -> synchronized(this) { asked++ }; mixOf(seed) })
        runBlocking { wave.prepare() }
        wave.start(from = track("x"))
        runBlocking { wave.nextBatch() }
        wave.stop()
        val before = asked
        wave.start()
        assertTrue(runBlocking { wave.nextBatch() }.isNotEmpty())
        assertEquals(before, asked) // My wave starts on what was fetched ahead
    }
}
