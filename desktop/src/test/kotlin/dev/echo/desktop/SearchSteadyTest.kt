package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Typing in search moves nothing but the lines that change: no hopping field, no list collapsing between letters. */
@OptIn(ExperimentalTestApi::class)
class SearchSteadyTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val file = File(File.createTempFile("echo", "").apply { delete() }, "search-history.txt")

    /** YouTube's answers, handed out one per request, when the test says so. */
    private val answers = LinkedBlockingQueue<List<String>>()
    private fun state() = SearchState(scope, file) { answers.poll(10, TimeUnit.SECONDS) ?: throw java.io.IOException("no answer") }

    @After
    fun tearDown() = scope.cancel()

    // Like YouTube's: not every line starts with what's typed next.
    private val forB = listOf("billie eilish", "blinding lights", "bad guy", "bts", "blue", "bella ciao", "believer", "beggin")
    private val forBl = listOf("blinding lights", "blue", "black hole sun", "blur song 2", "bloc party", "blondie", "bleach", "blood")

    @Test
    fun fieldAndListHoldStillWhileTyping() = runDesktopComposeUiTest(1100, 700) {
        val state = state()
        setContent {
            EchoTheme {
                Box(Modifier.size(900.dp, 640.dp)) {
                    SearchScreen(state, null, { _, _ -> }, { _, _ -> }, bottomInset = 80.dp)
                }
            }
        }
        waitForIdle()
        val field = onNodeWithTag("search-field").getBoundsInRoot()
        fun rows() = onAllNodesWithTag("suggestion").fetchSemanticsNodes().size

        onNodeWithTag("search-field").performTextInput("b")
        waitForIdle()
        assertEquals("the field doesn't hop on the first letter", field.top, onNodeWithTag("search-field").getBoundsInRoot().top)
        assertEquals(field.bottom, onNodeWithTag("search-field").getBoundsInRoot().bottom)
        answers.put(forB)
        waitUntil(timeoutMillis = 5_000) { rows() == 8 }

        // The next letter: until YouTube answers, the old lines stay instead of most of them vanishing.
        onNodeWithTag("search-field").performTextInput("l")
        repeat(10) {
            mainClock.advanceTimeByFrame()
            waitForIdle()
            assertEquals("no lines dropped before the answer", 8, rows())
            assertEquals(field.top, onNodeWithTag("search-field").getBoundsInRoot().top)
        }
        answers.put(forBl)
        waitUntil(timeoutMillis = 5_000) { state.suggestions.map { it.text } == forBl }
        waitForIdle()
        assertEquals(8, rows())
        assertEquals(field.top, onNodeWithTag("search-field").getBoundsInRoot().top)
        assertEquals(field.bottom, onNodeWithTag("search-field").getBoundsInRoot().bottom)
    }

    @Test
    fun recentSearchesStayUntilTheFirstSuggestions() = runDesktopComposeUiTest(1100, 700) {
        file.parentFile.mkdirs()
        file.writeText("кино\nдайте танк")
        val state = state()
        setContent { EchoTheme { SearchScreen(state, null, { _, _ -> }, { _, _ -> }) } }
        waitForIdle()
        onNodeWithTag("search-field").performTextInput("x")
        repeat(10) {
            mainClock.advanceTimeByFrame()
            waitForIdle()
            // Not a blank page in between: what was there stays until there's something to show.
            assertEquals(1, onAllNodesWithText("кино").fetchSemanticsNodes().size)
        }
        answers.put(listOf("xxxtentacion", "x ambassadors"))
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithTag("suggestion").fetchSemanticsNodes().size == 2 }
        assertTrue(onAllNodesWithText("кино").fetchSemanticsNodes().isEmpty())
    }
}
