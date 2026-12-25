package dev.echo.desktop

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

    /** The faders at the bottom of the sidebar open settings: the version, the theme, the language. */
    @Test
    fun settingsShowTheVersionAndSwitchThemeAndLanguage() = runComposeUiTest {
        try {
            setContent { App(library, player, Wave(library)) }
            onNode(hasTestTag("nav-settings")).performClick()
            onNode(hasTestTag("settings-Look")).performClick()
            onNode(hasTestTag("preview-look")).assertExists()
            onNode(hasTestTag("graphics-1")).performScrollTo().performClick()
            assertEquals(true, Graphics.lite)
            onNode(hasTestTag("graphics-0")).performClick()
            assertEquals(false, Graphics.lite)
            onNode(hasTestTag("nav-settings")).performClick()
            onNode(hasTestTag("settings-Mini")).performClick()
            onNode(hasTestTag("island-2")).performScrollTo().performClick()
            assertEquals(MiniPlayer.Off, Island.mode)
            onNode(hasTestTag("taskbar-side-0")).assertDoesNotExist()
            onNode(hasTestTag("island-1")).performScrollTo().performClick()
            assertEquals(MiniPlayer.Taskbar, Island.mode)
            onNode(hasTestTag("taskbar-side-1")).performScrollTo().performClick()
            assertEquals(TaskbarSide.Right, Island.taskbarSide)
            onNode(hasTestTag("island-0")).performScrollTo().performClick()
            assertEquals(MiniPlayer.Island, Island.mode)

            onNode(hasTestTag("nav-settings")).performClick()
            onNodeWithText("Версия ${AppVersion.name}").performScrollTo().assertIsDisplayed()
            assertEquals("версия читается из сборки", true, AppVersion.name.matches(Regex("""\d+\.\d+\.\d+""")))

            onNode(hasTestTag("settings-Look")).performClick()
            onNode(hasTestTag("theme-1")).performScrollTo().performClick()
            assertEquals(ThemeMode.Light, Ink.mode)
            assertEquals(Palette.Light.background, Ink.Background)

            // The icon follows the theme, until one is picked for good.
            assertEquals(ThemeMode.Light, ThemeIcon.current)
            onNode(hasTestTag("app-icon-Sakura")).performScrollTo().performClick()
            assertEquals(ThemeMode.Sakura, ThemeIcon.choice)
            onNode(hasTestTag("app-icon-auto-1")).performScrollTo().performClick()
            assertEquals(null, ThemeIcon.choice)

            onNode(hasTestTag("nav-settings")).performClick()
            onNode(hasTestTag("language")).performClick()
            onNode(hasTestTag("language-en")).performClick()
            onNodeWithTag("nav-settings").assertContentDescriptionEquals("Settings")
            onNodeWithText("Version ${AppVersion.name}").performScrollTo().assertIsDisplayed()
            // The whole window speaks it, not only this page.
            onNodeWithTag("nav-wave").assertContentDescriptionEquals("Wave")
            onNodeWithTag("rail-favorites").assertContentDescriptionEquals("Favorites").performClick()
            onAllNodesWithText("Favorites")[0].assertIsDisplayed() // the page title; the rail label may be up too
            onNodeWithText("0 tracks").assertIsDisplayed()
        } finally {
            Ink.mode = ThemeMode.Dark
            Lang.current = Language.Ru
            Graphics.lite = false
            Island.mode = MiniPlayer.Island
            Island.taskbarSide = TaskbarSide.Left
        }
    }

    @Test
    fun favoritesCanBeOpenedAndRemoved() = runComposeUiTest {
        library.toggleFavorite(track("a"))
        library.toggleFavorite(track("b"))
        setContent { App(library, player, Wave(library)) }

        onNodeWithTag("rail-favorites").performClick()
        onNodeWithText("2 трека").assertIsDisplayed()
        onNodeWithText("Песня a").assertIsDisplayed()

        // Newest first, so "b" is the first row.
        onAllNodesWithContentDescription("Ещё")[0].performClick()
        onNodeWithText("Убрать из избранного").performClick()
        onNodeWithText("Песня b").assertDoesNotExist()
        assertEquals(listOf("a"), library.favorites.value.map { it.id })
    }

    @Test
    fun playlistLifecycle() = runComposeUiTest {
        library.toggleFavorite(track("a"))
        setContent { App(library, player, Wave(library)) }

        // Create an empty playlist with the rail's "+": its cover joins the rail.
        onNodeWithTag("rail-new").performClick()
        onNode(hasSetTextAction()).performTextInput("Ночь")
        onNodeWithText("Создать").performClick()
        onNode(hasTestTag("rail-playlist") and hasContentDescription("Ночь")).assertExists()

        // Add a favorite to it through the track menu.
        onNodeWithTag("rail-favorites").performClick()
        onAllNodesWithContentDescription("Ещё")[0].performClick()
        onNodeWithText("В плейлист…").performClick()
        onNodeWithText("Ночь · 0 треков").performClick()
        onNodeWithText("Добавлено в «Ночь»").assertIsDisplayed()
        assertEquals(listOf("a"), library.playlists.value.single().tracks.map { it.id })

        // Open it from the rail, remove the track.
        onNode(hasTestTag("rail-playlist") and hasContentDescription("Ночь")).performClick()
        onNodeWithText("Песня a").assertIsDisplayed()
        onAllNodesWithContentDescription("Ещё")[1].performClick() // [0] is the playlist's own menu
        onNodeWithText("Убрать из плейлиста").performClick()
        onNodeWithText("Пока пусто").assertIsDisplayed()

        // Rename.
        onAllNodesWithContentDescription("Ещё")[0].performClick()
        onNodeWithText("Переименовать").performClick()
        onNode(hasSetTextAction()).performTextClearance()
        onNode(hasSetTextAction()).performTextInput("Город")
        onNodeWithText("Сохранить").performClick()
        onNodeWithText("Город").assertIsDisplayed()

        // Delete: back to the page before, and the playlist is gone from the rail.
        onAllNodesWithContentDescription("Ещё")[0].performClick()
        onNodeWithText("Удалить плейлист").performClick()
        onNodeWithText("Удалить").performClick()
        onNodeWithText("Моя волна").assertIsDisplayed()
        onNodeWithTag("rail-playlist").assertDoesNotExist()
        assertEquals(emptyList<Any>(), library.playlists.value)
    }

    @Test
    fun waveExplainsWhatItNeeds() = runComposeUiTest {
        setContent { App(library, player, Wave(library)) }

        onNodeWithText("Слушать").performClick()
        onNodeWithText("Добавь пару треков в избранное или послушай что-нибудь — волна подстроится").assertIsDisplayed()
    }

    @Test
    fun queueFromTheTrackMenu() = runComposeUiTest {
        library.toggleFavorite(track("a"))
        library.toggleFavorite(track("b")) // favorites: b, a
        setContent { App(library, player, Wave(library)) }

        onNodeWithTag("rail-favorites").performClick()
        onAllNodesWithContentDescription("Ещё")[1].performClick()
        onNodeWithText("В очередь").performClick() // empty queue: "a" starts
        onAllNodesWithContentDescription("Ещё")[0].performClick()
        onNodeWithText("Играть следующим").performClick()
        assertEquals(listOf("a", "b"), player.state.value.queue.map { it.id })

        onNodeWithContentDescription("Очередь").performClick()
        // The panel lies over the favorites page, which has its own "2 трека" and menus.
        val inQueue = hasAnyAncestor(hasTestTag("queue"))
        onNodeWithText("Очередь").assertIsDisplayed()
        onNode(hasText("2 трека") and inQueue).assertIsDisplayed()
        onAllNodes(hasContentDescription("Ещё") and inQueue)[1].performClick()
        onNodeWithText("Убрать из очереди").performClick()
        onNode(hasText("1 трек") and inQueue).assertIsDisplayed()
        onNodeWithText("Очистить").performClick()
        onNodeWithText("Пока пусто").assertIsDisplayed()
        assertEquals(emptyList<Track>(), player.state.value.queue)
    }

    @Test
    fun waveHintIsLeftOutAfterTheFirstLaunches() = runComposeUiTest {
        setContent { App(library, player, Wave(library), showWaveHint = false) }
        onNodeWithText("Моя волна").assertIsDisplayed()
        onNodeWithText("Пропущенное сразу", substring = true).assertDoesNotExist()
    }

    @Test
    fun waveTabShowsRecent() = runComposeUiTest {
        library.recordListen(track("a"), completed = true, skipped = false)
        setContent { App(library, player, Wave(library)) }

        onNodeWithText("Недавно").assertIsDisplayed()
        onNodeWithText("Песня a").performClick()
        assertEquals("a", player.state.value.current?.id)
    }
}
