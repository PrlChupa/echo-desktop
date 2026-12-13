package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ReorderTest {
    private val five = (1..5).map { Track("t$it", "Track $it", "Artist $it", 200, null) }

    @Test
    fun aRowDraggedDownLandsWhereItWasDropped() = runDesktopComposeUiTest {
        var tracks by mutableStateOf(five)
        val moves = mutableListOf<Pair<Int, Int>>()
        var played: String? = null
        setContent {
            EchoTheme {
                Box(Modifier.size(700.dp, 900.dp)) {
                    CollectionScreen(
                        title = "Избранное", tracks = tracks, playingId = null, soundOn = false,
                        onBack = {}, onPlay = { t, _ -> played = t.id }, menu = { _, _ -> },
                        onMove = { from, to ->
                            moves += from to to
                            tracks = tracks.toMutableList().apply { add(to, removeAt(from)) }
                        },
                    )
                }
            }
        }
        fun centerY(title: String) = onNodeWithText(title).fetchSemanticsNode().boundsInRoot.center.y
        val from = centerY("Track 1")
        val to = centerY("Track 3")
        onNodeWithTag("collection").performMouseInput {
            moveTo(Offset(200f, from))
            press()
        }
        // In small steps, like a hand: the rows make way one by one.
        var y = from
        while (y < to + 10f) {
            y += 8f
            onNodeWithTag("collection").performMouseInput { moveTo(Offset(200f, y)) }
            waitForIdle()
        }
        onNodeWithTag("collection").performMouseInput { release() }
        waitForIdle()

        assertEquals(listOf(0 to 2), moves)
        assertEquals(listOf("t2", "t3", "t1", "t4", "t5"), tracks.map { it.id })
        assertNull("перетаскивание не включает трек", played)
        // On screen too, once it has settled.
        mainClock.advanceTimeBy(1_000)
        assert(centerY("Track 1") > centerY("Track 3"))
        assert(centerY("Track 3") > centerY("Track 2"))
    }

    @Test
    fun aClickStillPlays() = runDesktopComposeUiTest {
        var played: String? = null
        val moves = mutableListOf<Pair<Int, Int>>()
        setContent {
            EchoTheme {
                Box(Modifier.size(700.dp, 900.dp)) {
                    CollectionScreen(
                        title = "Избранное", tracks = five, playingId = null, soundOn = false,
                        onBack = {}, onPlay = { t, _ -> played = t.id }, menu = { _, _ -> },
                        onMove = { from, to -> moves += from to to },
                    )
                }
            }
        }
        val y = onNodeWithText("Track 2").fetchSemanticsNode().boundsInRoot.center.y
        onNodeWithTag("collection").performMouseInput {
            moveTo(Offset(200f, y))
            press()
            moveBy(Offset(0f, 2f))
            release()
        }
        waitForIdle()
        assertEquals("t2", played)
        assertEquals(emptyList<Pair<Int, Int>>(), moves)
    }
}
