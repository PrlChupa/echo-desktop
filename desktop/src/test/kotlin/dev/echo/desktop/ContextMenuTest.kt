package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ContextMenuTest {

    @Test
    fun pastedLineBreaksBecomeSpaces() {
        assertEquals("фенибут 2.0 ", oneLine("фенибут 2.0\n"))
        assertEquals("a  b", oneLine("a\r\nb"))
        assertEquals("plain", oneLine("plain"))
        assertEquals("фенибут 2.0\n".length, oneLine("фенибут 2.0\n").length) // the cursor stays put
    }

    @Test
    fun rightClickOpensEchosOwnMenuInEchosLanguage() = runDesktopComposeUiTest {
        EchoContextMenu.install()
        Lang.current = Language.Ru
        var text by mutableStateOf("фенибут")
        setContent {
            EchoTheme {
                Box(Modifier.size(600.dp, 400.dp)) {
                    BasicTextField(text, { text = it }, Modifier.size(400.dp, 40.dp).testTag("field"))
                }
            }
        }
        onNodeWithTag("field").performMouseInput { rightClick(center) }
        waitForIdle()
        onNodeWithTag("context-menu").assertIsDisplayed()
        onNodeWithTag("context-${RuStrings.selectAll}").assertIsDisplayed()
        onNodeWithTag("context-${RuStrings.paste}").assertIsDisplayed()

        onNodeWithTag("context-${RuStrings.selectAll}").performClick()
        waitForIdle()
        assertEquals(0, onAllNodesWithTag("context-menu").fetchSemanticsNodes().size) // closed after the choice
    }
}
