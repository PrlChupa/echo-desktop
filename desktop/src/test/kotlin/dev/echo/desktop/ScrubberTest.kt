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

    /** The wheel over the time bar steps 5 seconds a notch: up forward, down back, never past the ends. */
    @Test
    fun wheelStepsThroughTheTrack() = runDesktopComposeUiTest {
        val player = Player.create(muted = true)!!
        try {
            val track = dev.echo.player.data.Track("t", "Песня", "Артист", 200, null)
            val state = PlayerState(queue = listOf(track), index = 0, positionMs = 60_000, lengthMs = 200_000)
            setContent {
                EchoTheme {
                    androidx.compose.foundation.layout.Box(Modifier.width(600.dp)) {
                        TimeScrubber(state, player, compact = true)
                    }
                }
            }
            // The clock stands still: notches come quicker than the time takes to hide.
            mainClock.autoAdvance = false
            mainClock.advanceTimeByFrame()
            val bar = onNodeWithTag("time-scrubber")
            bar.performMouseInput { moveTo(center); scroll(-1f) } // up: forward
            mainClock.advanceTimeByFrame()
            assertEquals(65_000L, player.state.value.positionMs)
            bar.performMouseInput { moveTo(center); scroll(-1f) } // notches add up from the last one
            mainClock.advanceTimeByFrame()
            assertEquals(70_000L, player.state.value.positionMs)
            bar.performMouseInput { moveTo(center); scroll(1f); scroll(1f); scroll(1f) } // down: back
            mainClock.advanceTimeByFrame()
            assertEquals(55_000L, player.state.value.positionMs)
            bar.performMouseInput { moveTo(center); scroll(-2f) } // two notches in one event
            mainClock.advanceTimeByFrame()
            assertEquals(65_000L, player.state.value.positionMs)
            repeat(20) { bar.performMouseInput { moveTo(center); scroll(1f) } }
            mainClock.advanceTimeByFrame()
            assertEquals(0L, player.state.value.positionMs)
        } finally {
            player.release()
        }
    }
}
