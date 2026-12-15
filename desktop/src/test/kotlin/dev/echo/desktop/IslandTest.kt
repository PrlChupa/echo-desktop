package dev.echo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class IslandTest {
    private val track = Track("1", "Midnight City", "M83", 243, null)
    private val state = PlayerState(queue = listOf(track), index = 0, playing = true, positionMs = 61_000, lengthMs = 243_000)

    @Test
    fun shapeFollowsHoverThenPeek() {
        assertEquals(IslandShape.Rest, islandShape(hovered = false, peeking = false))
        assertEquals(IslandShape.Peek, islandShape(hovered = false, peeking = true))
        assertEquals(IslandShape.Open, islandShape(hovered = true, peeking = false))
        assertEquals(IslandShape.Open, islandShape(hovered = true, peeking = true))
    }

    @Test
    fun shapesGrowInOrder() {
        val shapes = IslandShape.entries
        assertEquals(listOf(IslandShape.Rest, IslandShape.Peek, IslandShape.Open), shapes)
        shapes.zipWithNext().forEach { (a, b) ->
            assert(a.width < b.width && a.height < b.height && a.corner < b.corner)
        }
    }

    /** The pill in [shape] with no player behind it, settled, then [checks]. */
    private fun pill(
        shape: IslandShape,
        s: PlayerState = state,
        onOpen: () -> Unit = {},
        checks: ComposeUiTest.() -> Unit,
    ) = runDesktopComposeUiTest(500, 220) {
        setContent {
            EchoTheme { IslandPill(s, null, shape, shape.width, shape.height, shape.corner, onOpen) }
        }
        mainClock.advanceTimeBy(600)
        checks()
    }

    @Test
    fun restShowsNoText() {
        pill(IslandShape.Rest) {
            onNodeWithTag("island-rest").assertExists()
            onNodeWithText("Midnight City", substring = true).assertDoesNotExist()
            onNodeWithText("M83", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun peekShowsTitleAndArtistOnOneLine() {
        pill(IslandShape.Peek) {
            onNodeWithTag("island-peek").assertExists()
            onNodeWithText("Midnight City · M83").assertExists()
            // No player: the button is there and does nothing.
            onNodeWithContentDescription(S.pause).performClick()
        }
    }

    @Test
    fun openShowsNameTimesAndButtons() {
        var opened = 0
        pill(IslandShape.Open, onOpen = { opened++ }) {
            onNodeWithTag("island-open").assertExists()
            onNodeWithText("Midnight City").assertExists()
            onNodeWithText("M83").assertExists()
            onNodeWithText("1:01").assertExists()
            onNodeWithText("4:03").assertExists()
            onNodeWithContentDescription(S.previous).performClick()
            onNodeWithContentDescription(S.next).performClick()
            onNodeWithContentDescription(S.pause).performClick()
            onNodeWithTag("island-progress").performClick()
            onNodeWithContentDescription(S.openEcho).performClick()
            runOnIdle { assertEquals(1, opened) }
        }
    }

    @Test
    fun nothingPlayingIsAnEmptyPill() {
        pill(IslandShape.Open, s = PlayerState()) {
            onNodeWithTag("island-rest").assertDoesNotExist()
            onNodeWithTag("island-peek").assertDoesNotExist()
            onNodeWithTag("island-open").assertDoesNotExist()
        }
    }

    @Test
    fun changingShapeCrossFadesToTheNewContent() = runDesktopComposeUiTest(500, 220) {
        var shape by mutableStateOf(IslandShape.Rest)
        setContent {
            EchoTheme { IslandPill(state, null, shape, shape.width, shape.height, shape.corner, {}) }
        }
        onNodeWithTag("island-rest").assertExists()
        shape = IslandShape.Open
        mainClock.advanceTimeBy(1000)
        onNodeWithTag("island-open").assertExists()
        onNodeWithTag("island-rest").assertDoesNotExist()
        shape = IslandShape.Peek
        mainClock.advanceTimeBy(1000)
        onNodeWithTag("island-peek").assertExists()
        onNodeWithTag("island-open").assertDoesNotExist()
    }
}
