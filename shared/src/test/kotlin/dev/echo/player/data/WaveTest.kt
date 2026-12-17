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
}
