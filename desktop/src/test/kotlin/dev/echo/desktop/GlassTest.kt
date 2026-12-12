package dev.echo.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class GlassTest {

    /** A cover lay under the player bar: clicking the bar's empty part played it. */
    @Test
    fun theBarIsSolidToTheMouse() = runDesktopComposeUiTest {
        var played = false
        var hovered = false
        var buttonClicks = 0
        setContent {
            Box(Modifier.size(400.dp, 300.dp)) {
                Box(
                    Modifier.fillMaxSize()
                        .onPointerEvent(PointerEventType.Enter) { hovered = true }
                        .clickable { played = true },
                )
                Box(Modifier.fillMaxWidth().height(88.dp).align(Alignment.BottomCenter).glass(rim = false).testTag("bar")) {
                    Box(Modifier.size(40.dp).align(Alignment.CenterEnd).clickable { buttonClicks++ }.testTag("button"))
                }
            }
        }
        onNodeWithTag("bar").performMouseInput {
            moveTo(center)
            click(center)
        }
        waitForIdle()
        assertFalse("клик по панели дошёл до обложки", played)
        assertFalse("наведение на панель дошло до обложки", hovered)
        onNodeWithTag("button").performClick()
        waitForIdle()
        assertEquals("кнопки на панели работают", 1, buttonClicks)
    }
}
