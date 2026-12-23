package dev.echo.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SuggestionsTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val file = File(File.createTempFile("echo", "").apply { delete() }, "search-history.txt")
    private val asked = mutableListOf<String>()

    private fun state() = SearchState(scope, file) { q ->
        asked += q
        listOf("blinding lights", "billie eilish", "Blinding Lights the weeknd").filter { it.startsWith(q, ignoreCase = true) }
    }

    @After
    fun tearDown() = scope.cancel()

    private fun waitFor(check: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!check() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue(check())
    }

    @Test
    fun everyLetterBringsCompletions() {
        val s = state()
        s.type("b")
        waitFor { s.suggestions.isNotEmpty() }
        assertEquals(listOf("blinding lights", "billie eilish", "Blinding Lights the weeknd"), s.suggestions.map { it.text })
        assertTrue(s.suggesting)

        s.type("bli")
        // Until YouTube answers, the lines shown stay: the list doesn't shrink and grow back with every letter.
        assertEquals(listOf("blinding lights", "billie eilish", "Blinding Lights the weeknd"), s.suggestions.map { it.text })
        waitFor { asked.lastOrNull() == "bli" && !s.waiting }
        assertEquals(listOf("blinding lights", "Blinding Lights the weeknd"), s.suggestions.map { it.text })
    }

    @Test
    fun pastSearchesComeFirst() {
        file.parentFile.mkdirs()
        file.writeText("billie eilish bad guy\nкино")
        val s = state()
        s.type("bi")
        assertEquals(Suggestion("billie eilish bad guy", mine = true), s.suggestions.first())
        waitFor { s.suggestions.size == 2 }
        assertEquals(listOf("billie eilish bad guy", "billie eilish"), s.suggestions.map { it.text })
    }

    @Test
    fun arrowsPickAndEnterSearchesThePick() {
        val s = state()
        s.type("b")
        waitFor { s.suggestions.size == 3 }
        s.move(1)
        s.move(1)
        assertEquals(1, s.highlighted)
        s.move(-1); s.move(-1)
        assertEquals(-1, s.highlighted) // Back on the typed text.
        s.move(-1)
        assertEquals(2, s.highlighted) // And around to the last.
        s.move(-2)
        s.submit()
        assertEquals("blinding lights", s.query)
        assertEquals("blinding lights", s.searched)
        assertFalse(s.suggesting)
        assertTrue(s.suggestions.isEmpty())
    }

    @Test
    fun editingASearchDoesNotFlipBetweenResultsAndSuggestions() {
        val s = state()
        s.search("blinding") // what is on screen now (results, or the error saying why not)
        assertFalse(s.suggesting)
        s.type("blindin")
        // Until YouTube's suggestions come, the results stay rather than one line of history.
        assertTrue(s.suggesting)
        waitFor { !s.waiting }
        assertTrue(s.showingSuggestions)
        // Typed back to the searched text: still suggestions, the page doesn't jump to the results.
        s.type("blinding")
        assertTrue(s.suggesting)
        s.type("")
        assertFalse(s.suggesting)
    }

    @Test
    fun noNetworkKeepsTyping() {
        val s = SearchState(scope, file) { throw java.io.IOException("offline") }
        s.type("blinding")
        Thread.sleep(300)
        assertEquals("blinding", s.query)
        assertTrue(s.suggestions.isEmpty())
    }

    @Test
    fun aPastSearchIsNotRepeatedInAnotherCase() {
        file.parentFile.mkdirs()
        file.writeText("Billie Eilish")
        val s = state()
        s.type("bi")
        waitFor { asked.isNotEmpty() && !s.waiting }
        assertEquals(listOf(Suggestion("Billie Eilish", mine = true)), s.suggestions)
    }
}
