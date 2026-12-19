package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import dev.echo.player.data.Library
import dev.echo.player.data.OkHttpDownloader
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import dev.echo.player.data.YouTube
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** Starts "My wave" from the window against real YouTube. Run with: gradlew :desktop:test */
@OptIn(ExperimentalTestApi::class)
class WaveAppLiveTest {

    @Test
    fun waveStartsFromFavorites() = runComposeUiTest {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val player = Player.create(muted = true)!!
        val library = Library(File.createTempFile("library", ".json").apply { delete() })
        library.toggleFavorite(Track("xKpzH5bxYsk", "Группа Крови", "Виктор Цой", 240, null))
        library.toggleFavorite(Track("5NV6Rdv1a3I", "Get Lucky", "Daft Punk", 240, null))
        try {
            setContent { App(library, player, Wave(library)) }

            onNodeWithText("Слушать").performClick()
            val started = System.currentTimeMillis()
            runCatching { waitUntil(timeoutMillis = 40_000) { player.state.value.playing } }.onFailure {
                val st = player.state.value
                throw AssertionError(
                    "за ${System.currentTimeMillis() - started} мс не заиграло: очередь ${st.queue.size}, " +
                        "loading=${st.loading}, error=${st.error}, endless=${st.endless}",
                    it,
                )
            }
            println("Волна заиграла за ${System.currentTimeMillis() - started} мс")
            val state = player.state.value
            assertTrue(state.endless)
            assertTrue("в волне ${state.queue.size} треков", state.queue.size >= 5)
            onNodeWithText("Пауза").assertIsDisplayed()
        } finally {
            player.release()
        }
    }

    @Test
    fun aTracksWaveStartsFromASearchResult() = runComposeUiTest {
        YouTube.init(OkHttpDownloader(http), Locale.forLanguageTag("ru-RU"))
        val player = Player.create(muted = true)!!
        val library = Library(File.createTempFile("library", ".json").apply { delete() })
        val wave = Wave(library)
        try {
            setContent { App(library, player, wave) }

            onNodeWithTag("nav-search").performClick()
            onNodeWithTag("search-field").performTextInput("Кино Группа крови")
            onNodeWithTag("search-field").performImeAction()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithContentDescription("Ещё").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithContentDescription("Ещё")[0].performClick()
            onNodeWithText("Волна по треку").performClick()

            val seed = wave.from.value ?: throw AssertionError("волна по треку не началась")
            waitUntil(timeoutMillis = 40_000) { player.state.value.queue.size >= 10 }
            val state = player.state.value
            println("Волна по «${seed.title}»: ${state.queue.joinToString { it.artist + " — " + it.title }}")
            assertTrue(state.endless)
            assertTrue(state.queue.first().id == seed.id)
            assertTrue(state.queue.map { it.id }.distinct().size == state.queue.size)

            // A couple of skips: it plays on, and the wave stays the same track's.
            waitUntil(timeoutMillis = 40_000) { player.state.value.playing }
            player.next()
            waitUntil(timeoutMillis = 40_000) { player.state.value.index == 1 && player.state.value.playing }
            player.next()
            waitUntil(timeoutMillis = 40_000) { player.state.value.index == 2 && player.state.value.playing }
            assertTrue(wave.from.value?.id == seed.id)
            onNodeWithText("Волна: ${seed.title}", substring = true).assertIsDisplayed()
        } finally {
            player.release()
        }
    }
}
