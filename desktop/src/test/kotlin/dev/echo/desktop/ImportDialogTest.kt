package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The import dialog with a pretend Spotify and a pretend YouTube: no network. */
@OptIn(ExperimentalTestApi::class)
class ImportDialogTest {
    private val source = SourcePlaylist(
        name = "Ночь",
        tracks = listOf(
            SourceTrack("Прованс", listOf("Ёлка"), 204),
            SourceTrack("Бросай", listOf("Ёлка"), 184),
            SourceTrack("Нигде нет", listOf("Никто"), 200),
        ),
        total = 150,
    )

    private fun search(query: String): List<Track> = when {
        "Прованс" in query -> listOf(Track("p", "Прованс", "Ёлка", 205, null))
        "Бросай" in query -> listOf(Track("b", "Бросай", "Ёлка", 184, null))
        else -> listOf(Track("x", "Что-то другое", "Кто-то", 100, null))
    }

    @Test
    fun importsALinkIntoAPlaylistAndNamesWhatIsMissing() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        var created: Pair<String, List<Track>>? = null
        var opened: String? = null
        setContent {
            EchoTheme {
                ImportDialog(
                    initialLink = "",
                    load = { link ->
                        assertEquals(ImportLink.Spotify(ImportLink.Spotify.Kind.Playlist, "37i9dQZF1DXcBWIGoYBM5M"), link)
                        source
                    },
                    search = ::search,
                    onCreate = { name, tracks -> created = name to tracks; "new-id" },
                    onOpen = { opened = it },
                    onDismiss = {},
                )
            }
        }
        onNodeWithTag("dialog-field").performTextInput("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=x")
        onNodeWithTag("dialog-confirm").performClick()
        waitUntil(timeoutMillis = 30_000) { onAllNodes(hasText("Плейлист готов")).fetchSemanticsNodes().isNotEmpty() }

        assertEquals("Ночь", created?.first)
        assertEquals(listOf("p", "b"), created?.second?.map { it.id })
        onNodeWithText("Найдено 2 из 3").assertIsDisplayed()
        onNodeWithText("Не нашлось: 1").assertIsDisplayed()
        onNodeWithText("Никто — Нигде нет").assertIsDisplayed()
        onNodeWithText("Без входа видны только первые 3 из 150 песен").assertIsDisplayed()

        onNodeWithTag("dialog-confirm").performClick()
        assertEquals("new-id", opened)
    }

    @Test
    fun aWrongLinkSaysSoAndCreatesNothing() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        var loaded = false
        setContent {
            EchoTheme {
                ImportDialog("https://www.youtube.com/watch?v=x", { loaded = true; source }, ::search, { _, _ -> "id" }, {}, {})
            }
        }
        onNodeWithTag("dialog-confirm").performClick()
        onNodeWithTag("import-error").assertIsDisplayed()
        assertTrue(!loaded)
    }

    @Test
    fun aPrivatePlaylistIsExplained() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        setContent {
            EchoTheme {
                ImportDialog(
                    "music.yandex.ru/users/someone/playlists/3",
                    { throw ImportException(ImportException.Reason.NotFound) },
                    ::search, { _, _ -> "id" }, {}, {},
                )
            }
        }
        onNodeWithTag("dialog-confirm").performClick()
        waitUntil(timeoutMillis = 30_000) { onAllNodes(hasText(S.importNotFound)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun cancellingMidwayCreatesNoPlaylist() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        var created: String? = null
        var dismissed = false
        val slow = SourcePlaylist("Долго", (1..30).map { SourceTrack("Song $it", listOf("A"), 100) }, 30)
        setContent {
            EchoTheme {
                ImportDialog(
                    "https://open.spotify.com/album/4LH4d3cOWNNsVw41Gqt2kv",
                    { slow },
                    { q -> Thread.sleep(300); listOf(Track(q, q.removePrefix("A "), "A", 100, null)) },
                    { name, _ -> created = name; "id" },
                    {},
                    { dismissed = true },
                )
            }
        }
        onNodeWithTag("dialog-confirm").performClick()
        waitUntil(timeoutMillis = 30_000) { onAllNodes(hasText("из 30", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("dialog-cancel").performClick()
        assertTrue(dismissed)
        Thread.sleep(500)
        assertNull(created)
    }

    @Test
    fun newPlaylistOffersTheImport() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        var importing = false
        setContent {
            EchoTheme {
                NameDialog(S.newPlaylist, "", S.create, onConfirm = {}, onDismiss = {}, extra = { ImportLinkRow { importing = true } })
            }
        }
        onNodeWithText("Импорт по ссылке").performClick()
        assertTrue(importing)
    }
}
