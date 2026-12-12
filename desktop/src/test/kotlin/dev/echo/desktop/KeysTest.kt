package dev.echo.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class KeysTest {

    @Test
    fun playerKeys() {
        assertEquals(KeyAction.Toggle, keyAction(Key.Spacebar, ctrl = false, typing = false))
        assertEquals(KeyAction.Next, keyAction(Key.DirectionRight, ctrl = true, typing = false))
        assertEquals(KeyAction.Previous, keyAction(Key.DirectionLeft, ctrl = true, typing = false))
        assertEquals(KeyAction.Louder, keyAction(Key.DirectionUp, ctrl = true, typing = false))
        assertEquals(KeyAction.Quieter, keyAction(Key.DirectionDown, ctrl = true, typing = false))
        // Bare arrows are left to lists and scrolling.
        assertNull(keyAction(Key.DirectionUp, ctrl = false, typing = false))
        assertNull(keyAction(Key.DirectionRight, ctrl = false, typing = false))
    }

    /** Typing in search used to pause or start the music on every space. */
    @Test
    fun typingKeepsTheKeys() {
        assertNull(keyAction(Key.Spacebar, ctrl = false, typing = true))
        assertNull(keyAction(Key.DirectionRight, ctrl = true, typing = true))
        assertNull(keyAction(Key.DirectionUp, ctrl = true, typing = true))
        assertEquals(KeyAction.Back, keyAction(Key.Escape, ctrl = false, typing = true))
    }

    @Test
    fun aFocusedFieldCountsAsTyping() = runDesktopComposeUiTest {
        var shown by mutableStateOf(true)
        setContent {
            Column {
                if (shown) {
                    var text by remember { mutableStateOf("") }
                    BasicTextField(text, { text = it }, Modifier.width(200.dp).testTag("field").textInput())
                }
            }
        }
        assertFalse(TextInput.active)
        onNodeWithTag("field").performClick()
        waitForIdle()
        assertTrue(TextInput.active)
        // Removed while focused: it must not leave the keys switched off.
        shown = false
        waitForIdle()
        assertFalse(TextInput.active)
    }
}
