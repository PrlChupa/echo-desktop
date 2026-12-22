package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Whether the music stops by itself, and when. */
sealed interface SleepState {
    data object Off : SleepState
    /** After a while; [leftMs] counts down. */
    data class In(val leftMs: Long) : SleepState
    /** When the track playing now ends. */
    data object EndOfTrack : SleepState
}

/**
 * The sleep timer: music goes quiet over the last seconds and pauses after a chosen time, or stops
 * where the track ends. Counts by the wall clock, so a computer that slept meanwhile is not late.
 */
class SleepTimer(
    private val scope: CoroutineScope,
    /** Fades out and pauses; returns once done. */
    private val quiet: suspend () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<SleepState>(SleepState.Off)
    val state: StateFlow<SleepState> = _state.asStateFlow()
    private var job: Job? = null

    @Synchronized
    fun start(minutes: Int) {
        job?.cancel()
        val until = clock() + minutes * 60_000L
        _state.value = SleepState.In(until - clock())
        job = scope.launch {
            while (true) {
                val left = until - clock()
                if (left <= 0) break
                _state.value = SleepState.In(left)
                delay(left.coerceAtMost(1000))
            }
            quiet()
            _state.value = SleepState.Off
        }
    }

    @Synchronized
    fun atEndOfTrack() {
        job?.cancel()
        _state.value = SleepState.EndOfTrack
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        _state.value = SleepState.Off
    }

    /** The track ended: true if the music stops here, and the timer has then done its work. */
    @Synchronized
    fun stopsHere(): Boolean = (_state.value == SleepState.EndOfTrack).also { if (it) _state.value = SleepState.Off }

    companion object {
        val choices = listOf(15, 30, 60)
    }
}

/** The moon: opens the timer's menu, and shows the time left beside it while it runs. */
@Composable
fun SleepButton(player: Player, size: Dp = 36.dp, iconSize: Dp = 20.dp) {
    val sleep = player.sleep
    val state by sleep.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val on = state != SleepState.Off
    Box {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconAction(
                AppIcons.Moon, S.sleepTimer, size = size, iconSize = iconSize,
                tint = if (on) Ink.Text else Ink.Muted,
                modifier = Modifier.testTag("sleep"),
            ) { open = true }
            (state as? SleepState.In)?.let {
                Text(
                    formatTime((it.leftMs + 999) / 1000),
                    style = MaterialTheme.typography.labelMedium.merge(Figures),
                    color = Ink.Muted,
                    maxLines = 1,
                    modifier = Modifier.testTag("sleep-left"),
                )
            }
        }
        EchoMenu(open, onDismiss = { open = false }) {
            SleepTimer.choices.forEach { minutes ->
                MenuItem(S.sleepMinutes(minutes), tag = "sleep-$minutes") { open = false; sleep.start(minutes) }
            }
            MenuItem(
                S.sleepEndOfTrack,
                color = if (state == SleepState.EndOfTrack) Ink.Bright else Ink.Text,
                tag = "sleep-end",
            ) { open = false; sleep.atEndOfTrack() }
            if (on) MenuItem(S.sleepOff, color = Ink.Muted, tag = "sleep-off") { open = false; sleep.cancel() }
        }
    }
}
