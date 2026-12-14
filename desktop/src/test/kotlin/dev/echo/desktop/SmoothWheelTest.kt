package dev.echo.desktop

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class SmoothWheelTest {

    private fun LazyListState.pixels() = firstVisibleItemIndex * 40 + firstVisibleItemScrollOffset

    @Test
    fun aNotchGlidesIntoPlaceInsteadOfJumping() = runDesktopComposeUiTest {
        lateinit var list: LazyListState
        setContent {
            list = rememberLazyListState()
            LazyColumn(Modifier.size(300.dp, 400.dp).smoothWheel(list).testTag("list"), state = list) {
                items((1..200).toList()) { Text("Row $it", Modifier.fillMaxWidth().height(40.dp)) }
            }
        }
        mainClock.autoAdvance = false
        onNodeWithTag("list").performMouseInput { scroll(1f) }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val early = list.pixels()
        val notch = (120 * density.density).toInt()
        // A frame or two in: already moving, nowhere near the end of the notch.
        assertTrue("moving: $early", early in 1 until notch / 2)
        mainClock.advanceTimeBy(600)
        assertEquals(notch, list.pixels())

        // Three quick notches add up into one glide.
        onNodeWithTag("list").performMouseInput { scroll(1f); scroll(1f); scroll(1f) }
        mainClock.advanceTimeBy(800)
        assertEquals(notch * 4, list.pixels())

        // At the top it stops instead of pressing on.
        onNodeWithTag("list").performMouseInput { scroll(-20f) }
        mainClock.advanceTimeBy(1000)
        assertEquals(0, list.pixels())
    }
}
