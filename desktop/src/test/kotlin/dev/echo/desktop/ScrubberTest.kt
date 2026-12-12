package dev.echo.desktop

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class ScrubberTest {

    /**
     * The track changes while the bar stays on screen: a seek must use the new track's length.
     * The gesture handler used to keep the first track's, so a click at the middle of a 4:37 track
     * landed at the middle of the 3:30 one before it.
     */
    @Test
    fun seeksWithTheLengthOfTheTrackPlayingNow() = runDesktopComposeUiTest {
        var length by mutableLongStateOf(210_000L)
        var seekedTo = -1L
        setContent {
            // Like TimeScrubber: each composition makes a callback that holds that moment's length.
            val trackLength = length
            Scrubber(
                progress = 0f,
                onPreview = {},
                onSeek = { seekedTo = (it * trackLength).toLong() },
                modifier = Modifier.width(400.dp).testTag("bar"),
            )
        }
        // The handler is set up on the first touch, which happens while the first track plays.
        onNodeWithTag("bar").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(105_000.0, seekedTo.toDouble(), 2_000.0)

        length = 277_000L // next track
        waitForIdle()
        onNodeWithTag("bar").performMouseInput { click(center) }
        waitForIdle()
        assertEquals(138_500.0, seekedTo.toDouble(), 2_000.0)
    }
}
