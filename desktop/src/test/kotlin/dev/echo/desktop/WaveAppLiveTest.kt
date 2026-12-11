package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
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

            onNodeWithText("▶  Слушать").performClick()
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
            onNodeWithText("⏸  Пауза").assertIsDisplayed()
        } finally {
            player.release()
        }
    }
}
