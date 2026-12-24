package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.SearchPage
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor

/** The next page of results still comes after the connection was lost for a while. */
@OptIn(ExperimentalTestApi::class)
class SearchMoreTest {
    /**
     * As in the app, the search changes only on the window's thread, here the test's: changed from
     * another one while a frame is drawn, a line can stay on screen until the next change.
     */
    private val posted = ConcurrentLinkedQueue<Runnable>()
    private val scope = CoroutineScope(SupervisorJob() + Executor(posted::add).asCoroutineDispatcher())

    private fun runPosted() {
        while (true) (posted.poll() ?: return).run()
    }

    @Volatile private var failure: Exception? = null

    /** Even an extractor that asks nothing wants this first. */
    @Before
    fun setUp() = YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))

    @After
    fun tearDown() = scope.cancel()

    /** A page as YouTube would give it; its constructor is the shared module's own. */
    private fun page(ids: IntRange, last: Boolean) = SearchPage::class.java.constructors.first { it.parameterCount == 3 }.newInstance(
        ids.map { Track(id = "id$it", title = "Song $it", artist = "Artist", durationSec = 200, thumbnail = null) },
        ServiceList.YouTube.getSearchExtractor("lofi"),
        if (last) null else Page("https://example.invalid/next"),
    ) as SearchPage

    private fun state() = SearchState(
        scope,
        find = { page(1..20, last = false) },
        more = { failure?.let { e -> throw e }; page(21..40, last = true) },
    )

    @Test
    fun thePageComesByItselfOnceTheConnectionIsBack() = runDesktopComposeUiTest(1100, 700) {
        val search = state()
        setContent {
            EchoTheme { Box(Modifier.size(900.dp, 640.dp)) { SearchScreen(search, null, { _, _ -> }, { _, _ -> }) } }
        }
        failure = IOException("offline")
        runOnIdle { search.search("lofi") }
        waitUntil(timeoutMillis = 10_000) { runPosted(); search.tracks.size == 20 && !search.loading }

        onNode(hasScrollAction()).performScrollToIndex(20)
        waitUntil(timeoutMillis = 15_000) { runPosted(); search.moreError != null }
        // Its line is under the last song.
        onNode(hasScrollAction()).performScrollToIndex(21)
        waitUntil(timeoutMillis = 5_000) { runPosted(); onAllNodesWithText(S.noYoutube).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("the results so far stay", 20, search.tracks.size)
        assertTrue(search.canLoadMore)

        failure = null
        waitUntil(timeoutMillis = 20_000) { runPosted(); search.tracks.size == 40 }
        waitUntil(timeoutMillis = 5_000) { runPosted(); onAllNodesWithText(S.noYoutube).fetchSemanticsNodes().isEmpty() }
        assertNull(search.moreError)
        assertFalse("the last page has none after it", search.canLoadMore)
    }

    /** Any other trouble isn't asked about every few seconds, but scrolling to the end again does ask. */
    @Test
    fun anotherFailureDoesNotEndTheListEither() {
        val search = state()
        failure = IllegalStateException("odd answer")
        search.search("lofi")
        await { search.tracks.size == 20 && !search.loading }
        search.loadMore()
        await { search.moreError != null && !search.loadingMore }
        assertFalse(search.moreOffline)

        failure = null
        search.loadMore()
        await { search.tracks.size == 40 }
        assertNull(search.moreError)
    }

    private fun await(done: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "took too long" }
            Thread.sleep(20)
            runPosted()
        }
    }
}
