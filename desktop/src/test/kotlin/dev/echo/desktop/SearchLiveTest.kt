package dev.echo.desktop

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.YouTube
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** Searches real YouTube on the search screen and scrolls for the next page. Run with: gradlew :desktop:test */
@OptIn(ExperimentalTestApi::class)
class SearchLiveTest {

    @Test
    fun scrollingToTheEndLoadsMore() = runComposeUiTest {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        lateinit var search: SearchState
        setContent {
            val scope = rememberCoroutineScope()
            search = androidx.compose.runtime.remember { SearchState(scope) }
            EchoTheme { SearchScreen(search, playingId = null, onPlay = { _, _ -> }, menu = { _, _ -> }) }
        }

        onNode(hasSetTextAction()).performTextInput("lofi")
        onNode(hasSetTextAction()).performImeAction()
        // Until the search is over: the results land a moment before "can load more" is set.
        waitUntil(timeoutMillis = 30_000) { !search.loading && search.searched == "lofi" }
        // Now and then YouTube answers with a first page that has no next one; the screen then
        // rightly offers no more. That says nothing about scrolling: ask again, a couple of times.
        repeat(2) {
            if (search.tracks.isNotEmpty() && !search.canLoadMore) {
                runOnIdle { search.search("lofi") }
                waitUntil(timeoutMillis = 30_000) { !search.loading }
            }
        }
        assertTrue("поиск: ${search.error}", search.tracks.isNotEmpty())
        assertTrue("у выдачи должна быть следующая страница", search.canLoadMore)
        val firstPage = search.tracks.size

        onNode(hasScrollAction()).performScrollToIndex(firstPage - 1)
        waitUntil(timeoutMillis = 30_000) { search.tracks.size > firstPage }
        assertTrue(search.history.first() == "lofi")
    }
}
