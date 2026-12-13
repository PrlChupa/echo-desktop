package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ScrollingTest {

    private val recent = (1..12).map { Track("t$it", "Track $it", "Artist $it", 200, null) }

    /** Pulling the recent row with the mouse moves it and plays nothing; a plain click still plays. */
    @Test
    fun recentRowFollowsTheMouseAndClicksStillPlay() = runDesktopComposeUiTest {
        var played: String? = null
        setContent {
            EchoTheme {
                Box(Modifier.size(900.dp, 700.dp)) {
                    WaveScreen(WaveStatus.Idle, null, {}, {}, recent, { t, _ -> played = t.id })
                }
            }
        }
        fun leftOf(title: String) = onAllNodesWithText(title).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.left
        val before = leftOf("Track 3")!!
        val row = onNodeWithTag("recent-row")
        row.performMouseInput {
            moveTo(center)
            press()
            moveBy(Offset(-60f, 0f))
            moveBy(Offset(-200f, 0f))
            moveBy(Offset(-200f, 0f))
            release()
        }
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertNull("перетаскивание — не клик", played)
        // The covers moved left with the mouse (the third may have left the row altogether).
        val after = leftOf("Track 3")
        assertTrue("ряд сдвинулся влево: было $before, стало $after", after == null || after < before - 300f)

        row.performMouseInput { click(center) }
        waitForIdle()
        assertTrue("обычный клик включает трек", played != null && played != "t1")
    }

    /** The scrollbar can be dragged: pulling its thumb down scrolls the page down. */
    @Test
    fun scrollbarThumbScrollsThePage() = runDesktopComposeUiTest {
        var first = -1
        setContent {
            EchoTheme {
                Box(Modifier.size(400.dp, 300.dp)) {
                    val list = rememberLazyListState()
                    androidx.compose.foundation.lazy.LazyColumn(state = list) {
                        items(200) { androidx.compose.material3.Text("Row $it", Modifier.size(300.dp, 30.dp)) }
                    }
                    PageScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(list))
                    first = list.firstVisibleItemIndex
                }
            }
        }
        assertEquals(0, first)
        onNodeWithTag("scrollbar").performMouseInput {
            moveTo(Offset(width - 8f, 20f))
            press()
            moveBy(Offset(0f, 60f))
            moveBy(Offset(0f, 60f))
            release()
        }
        waitForIdle()
        assertTrue("страница прокрутилась, первая строка $first", first > 20)
    }

    /** Rows of different heights, like search: the list's length estimate shifts as it scrolls. */
    @Test
    fun thumbFollowsTheMouseSteadilyOverUnevenRows() = runDesktopComposeUiTest {
        lateinit var list: androidx.compose.foundation.lazy.LazyListState
        setContent {
            EchoTheme {
                Box(Modifier.size(400.dp, 300.dp)) {
                    list = rememberLazyListState()
                    androidx.compose.foundation.lazy.LazyColumn(state = list) {
                        items(150) { i ->
                            val h = if (i % 7 == 0) 140.dp else if (i % 3 == 0) 64.dp else 30.dp
                            androidx.compose.material3.Text("Row $i", Modifier.size(300.dp, h))
                        }
                    }
                    PageScrollbar(androidx.compose.foundation.rememberScrollbarAdapter(list))
                }
            }
        }
        fun position() = list.firstVisibleItemIndex * 100_000 + list.firstVisibleItemScrollOffset
        val seen = mutableListOf(position())
        onNodeWithTag("scrollbar").performMouseInput {
            moveTo(Offset(width - 8f, 20f))
            press()
        }
        repeat(40) {
            onNodeWithTag("scrollbar").performMouseInput { moveBy(Offset(0f, 5f)) }
            waitForIdle()
            seen += position()
        }
        onNodeWithTag("scrollbar").performMouseInput { release() }
        val back = seen.zipWithNext().filter { (a, b) -> b < a }
        assertTrue("страница ни разу не дёрнулась назад: $back", back.isEmpty())
        assertTrue("страница ушла вниз: ${list.firstVisibleItemIndex}", list.firstVisibleItemIndex > 30)
    }
}
