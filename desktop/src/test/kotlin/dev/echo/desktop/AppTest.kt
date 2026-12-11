package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import dev.echo.player.data.Library
import dev.echo.player.data.Track
import dev.echo.player.data.Wave
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Clicks through the window without network: everything starts from a prepared library. */
@OptIn(ExperimentalTestApi::class)
class AppTest {

    private val player = Player.create(muted = true)!!
    private val library = Library(File.createTempFile("library", ".json").apply { delete() })

    private fun track(id: String) = Track(id, "Песня $id", "Артист $id", 200, null)

    @After
    fun tearDown() = player.release()

    @Test
    fun favoritesCanBeOpenedAndRemoved() = runComposeUiTest {
        library.toggleFavorite(track("a"))
        library.toggleFavorite(track("b"))
        setContent { App(library, player, Wave(library)) }

        onNodeWithText("Моё").performClick()
        onNodeWithText("2 трека").assertIsDisplayed()
        onNodeWithText("Избранное").performClick()
        onNodeWithText("Песня a").assertIsDisplayed()

        // Newest first, so "b" is the first row.
        onAllNodesWithText("⋯")[0].performClick()
        onNodeWithText("Убрать из избранного").performClick()
        onNodeWithText("Песня b").assertDoesNotExist()
        assertEquals(listOf("a"), library.favorites.value.map { it.id })
    }

    @Test
    fun playlistLifecycle() = runComposeUiTest {
        library.toggleFavorite(track("a"))
        setContent { App(library, player, Wave(library)) }

        // Create an empty playlist.
        onNodeWithText("Моё").performClick()
        onNodeWithText("+ Новый плейлист").performClick()
        onNode(hasSetTextAction()).performTextInput("Ночь")
        onNodeWithText("Создать").performClick()
        onNodeWithText("Ночь").assertIsDisplayed()

        // Add a favorite to it through the track menu.
        onNodeWithText("Избранное").performClick()
        onNodeWithText("⋯").performClick()
        onNodeWithText("В плейлист…").performClick()
        onNodeWithText("Ночь · 0 треков").performClick()
        onNodeWithText("Добавлено в «Ночь»").assertIsDisplayed()
        assertEquals(listOf("a"), library.playlists.value.single().tracks.map { it.id })

        // Open it, remove the track.
        onNodeWithText("← Назад").performClick()
        onNodeWithText("Ночь").performClick()
        onNodeWithText("Песня a").assertIsDisplayed()
        onAllNodesWithText("⋯")[1].performClick() // [0] is the playlist's own menu
        onNodeWithText("Убрать из плейлиста").performClick()
        onNodeWithText("Пока пусто").assertIsDisplayed()

        // Rename.
        onAllNodesWithText("⋯")[0].performClick()
        onNodeWithText("Переименовать").performClick()
        onNode(hasSetTextAction()).performTextClearance()
        onNode(hasSetTextAction()).performTextInput("Город")
        onNodeWithText("Сохранить").performClick()
        onNodeWithText("Город").assertIsDisplayed()

        // Delete: back to "Моё", and the playlist is gone.
        onAllNodesWithText("⋯")[0].performClick()
        onNodeWithText("Удалить плейлист").performClick()
        onNodeWithText("Удалить").performClick()
        onNodeWithText("+ Новый плейлист").assertIsDisplayed()
        onNodeWithText("Город").assertDoesNotExist()
        assertEquals(emptyList<Any>(), library.playlists.value)
    }

    @Test
    fun waveExplainsWhatItNeeds() = runComposeUiTest {
        setContent { App(library, player, Wave(library)) }

        onNodeWithText("▶  Слушать").performClick()
        onNodeWithText("Добавь пару треков в избранное или послушай что-нибудь — волна подстроится").assertIsDisplayed()
    }

    @Test
    fun queueFromTheTrackMenu() = runComposeUiTest {
        library.toggleFavorite(track("a"))
        library.toggleFavorite(track("b")) // favorites: b, a
        setContent { App(library, player, Wave(library)) }

        onNodeWithText("Моё").performClick()
        onNodeWithText("Избранное").performClick()
        onAllNodesWithText("⋯")[1].performClick()
        onNodeWithText("В очередь").performClick() // empty queue: "a" starts
        onAllNodesWithText("⋯")[0].performClick()
        onNodeWithText("Играть следующим").performClick()
        assertEquals(listOf("a", "b"), player.state.value.queue.map { it.id })

        onNodeWithText("☰").performClick()
        onNodeWithText("Очередь").assertIsDisplayed()
        onNodeWithText("2 трека").assertIsDisplayed()
        onAllNodesWithText("⋯")[1].performClick()
        onNodeWithText("Убрать из очереди").performClick()
        onNodeWithText("1 трек").assertIsDisplayed()
        onNodeWithText("Очистить").performClick()
        onNodeWithText("Пока пусто").assertIsDisplayed()
        assertEquals(emptyList<Track>(), player.state.value.queue)
    }

    @Test
    fun waveTabShowsRecentAndArtists() = runComposeUiTest {
        library.recordListen(track("a"), completed = true, skipped = false)
        setContent { App(library, player, Wave(library)) }

        onNodeWithText("Недавно").assertIsDisplayed()
        onNodeWithText("Твои исполнители").assertIsDisplayed()
        onNodeWithText("Песня a").performClick()
        assertEquals("a", player.state.value.current?.id)
    }
}
