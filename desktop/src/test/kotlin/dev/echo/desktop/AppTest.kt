package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import dev.echo.player.data.Library
import dev.echo.player.data.Track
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
        setContent { App(library, player) }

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
}
