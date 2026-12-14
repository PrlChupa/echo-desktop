package dev.echo.desktop

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import dev.echo.player.data.Library
import dev.echo.player.data.Track

/** "Your mixes" under the wave card: a row of covers, each a mix built from what you listen to. */
@Composable
fun MixesRow(library: Library, onOpen: (index: Int) -> Unit) {
    // TODO(mixes agent)
}

/** One mix opened: its cover, play, and its tracks. */
@Composable
fun MixScreen(
    index: Int,
    library: Library,
    playingId: String?,
    soundOn: Boolean,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    menu: @Composable ColumnScope.(Track, () -> Unit) -> Unit,
    bottomInset: Dp,
) {
    // TODO(mixes agent)
}
