package dev.echo.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DialogsTest {

    @Test
    fun newPlaylistIsNamedInAGlassPane() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        var created: String? = null
        var dismissed = false
        setContent {
            EchoTheme {
                NameDialog(S.newPlaylist, "", S.create, onConfirm = { created = it }, onDismiss = { dismissed = true })
            }
        }
        onNodeWithTag("dialog").assertIsDisplayed()
        onNodeWithText("Новый плейлист").assertIsDisplayed()
        onNodeWithTag("dialog-field").performTextInput("Ночь\n")
        onNodeWithTag("dialog-confirm").performClick()
        assertEquals("Ночь ", created)

        onNodeWithTag("dialog-cancel").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun deleteAsksWithARedButton() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        var deleted = false
        setContent {
            EchoTheme {
                DeleteDialog(dev.echo.player.data.Playlist("p", "Ночь", emptyList(), 0), onConfirm = { deleted = true }, onDismiss = {})
            }
        }
        onNodeWithText("Удалить").performClick()
        assertTrue(deleted)
    }
}
