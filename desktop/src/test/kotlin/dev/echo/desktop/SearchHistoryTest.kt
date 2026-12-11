package dev.echo.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SearchHistoryTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val file = File(File.createTempFile("echo", "").apply { delete() }, "search-history.txt")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun recentQueriesAreKeptNewestFirstWithoutRepeats() {
        val search = SearchState(scope, file)
        search.search("кино")
        search.search("  daft punk ")
        search.search("кино")
        assertEquals(listOf("кино", "daft punk"), search.history)

        // Survives a restart, and forgetting one also sticks.
        val reopened = SearchState(scope, file)
        assertEquals(listOf("кино", "daft punk"), reopened.history)
        reopened.forget("кино")
        assertEquals(listOf("daft punk"), SearchState(scope, file).history)
    }

    @Test
    fun keepsTwentyAtMost() {
        val search = SearchState(scope, file)
        repeat(25) { search.search("запрос $it") }
        assertEquals(20, search.history.size)
        assertEquals("запрос 24", search.history.first())
    }
}
