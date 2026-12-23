package dev.echo.desktop

import dev.echo.player.data.Track
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Position of the full-screen player: 0 open, 1 closed (a fraction of the window height).
 * Follows the mouse while dragged, then a spring carries on at the drag's speed.
 */
@Stable
class PlayerSheetState(private val scope: CoroutineScope) {
    val offset = Animatable(1f)
    var heightPx by mutableFloatStateOf(1f)

    val isOpen: Boolean get() = offset.targetValue < 0.5f
    val visible: Boolean get() = offset.value < 0.999f || offset.targetValue < 0.5f

    fun open(velocity: Float = 0f) = scope.launch { offset.animateTo(0f, Motion.sheet(), velocity) }
    fun close(velocity: Float = 0f) = scope.launch { offset.animateTo(1f, Motion.sheet(), velocity) }

    fun dragBy(deltaPx: Float) = scope.launch {
        offset.snapTo((offset.value + deltaPx / heightPx).coerceIn(0f, 1f))
    }

    /** Settles where the gesture was heading, not where the mouse let go. */
    fun settle(velocityPx: Float) {
        val velocity = velocityPx / heightPx
        val projected = offset.value + velocity / 1000f * 0.998f / (1f - 0.998f)
        if (projected > 0.5f) close(velocity) else open(velocity)
    }
}

@Composable
fun rememberPlayerSheetState(): PlayerSheetState {
    val scope = rememberCoroutineScope()
    return remember { PlayerSheetState(scope) }
}

/** The cover large, in its own grey light, with everything needed to listen beside it. */
@Composable
fun FullPlayer(
    state: PlayerState,
    player: Player,
    sheet: PlayerSheetState,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    waveFrom: Track? = null,
    onOpenArtist: ((Track) -> Unit)? = null,
) {
    val track = state.current
    if (track == null) {
        if (sheet.isOpen) sheet.close()
        return
    }
    val subtitle = state.error ?: if (state.endless) endlessSubtitle(waveFrom, track.artist) else track.artist
    val onArtist = onOpenArtist?.takeIf { state.error == null }?.let { open -> { open(track) } }

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { sheet.heightPx = it.height.toFloat().coerceAtLeast(1f) }
            .graphicsLayer { translationY = sheet.offset.value * sheet.heightPx }
            .background(Ink.Background)
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta -> sheet.dragBy(delta) },
                onDragStopped = { velocity -> sheet.settle(velocity) },
            ),
    ) {
        AnimatedContent(
            targetState = PlayerLook.style,
            transitionSpec = { fadeIn(Motion.smooth()) togetherWith fadeOut(Motion.smooth()) },
            label = "playerStyle",
        ) { style ->
            when (style) {
                PlayerStyle.Vinyl -> VinylPlayer(
                    track, state, player, subtitle, isFavorite, onToggleFavorite,
                    onArtist = onArtist,
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconAction(AppIcons.PlaylistAdd, S.addToPlaylist, size = 44.dp, iconSize = 22.dp, onClick = onAddToPlaylist)
                        SleepButton(player, size = 44.dp, iconSize = 22.dp)
                        IconAction(AppIcons.Queue, S.queue, size = 44.dp, iconSize = 22.dp, onClick = onOpenQueue)
                        VolumeControl(state.volume, player, sliderWidth = 140.dp, big = true)
                    }
                }
                PlayerStyle.Classic -> ClassicPlayer(
                    track, state, player, subtitle, isFavorite, onToggleFavorite, onAddToPlaylist, onOpenQueue, onArtist,
                )
            }
        }

        IconAction(
            AppIcons.ChevronDown, S.collapse,
            // The record's black edge or any cover may be under it: a veil keeps the arrow readable.
            modifier = Modifier.align(Alignment.TopStart).padding(20.dp).then(
                if (PlayerLook.style == PlayerStyle.Vinyl) Modifier.background(Ink.Background.copy(alpha = 0.6f), androidx.compose.foundation.shape.CircleShape) else Modifier,
            ),
            size = 44.dp, iconSize = 28.dp, tint = Ink.Text,
        ) { sheet.close() }
        IconAction(
            if (PlayerLook.style == PlayerStyle.Vinyl) AppIcons.Album else AppIcons.Vinyl,
            if (PlayerLook.style == PlayerStyle.Vinyl) S.playerClassic else S.playerVinyl,
            modifier = Modifier.align(Alignment.TopEnd).padding(20.dp).testTag("player-style"),
            size = 44.dp, iconSize = 24.dp, tint = Ink.Text,
        ) { PlayerLook.style = if (PlayerLook.style == PlayerStyle.Vinyl) PlayerStyle.Classic else PlayerStyle.Vinyl }
    }
}

/** The cover as a square with everything beside it, in the cover's own grey light. */
@Composable
private fun ClassicPlayer(
    track: Track,
    state: PlayerState,
    player: Player,
    subtitle: String,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenQueue: () -> Unit,
    onArtist: (() -> Unit)?,
) {
    // Like Apple Music: the cover steps back while paused and springs forward on play.
    val artScale by animateFloatAsState(if (state.playing || state.loading) 1f else 0.86f, Motion.lively(), label = "art")
    Box(Modifier.fillMaxSize()) {
        // Ambient light: the cover itself, blurred far out, in grey.
        AsyncImage(
            model = track.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = Grayscale,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = 0.4f; scaleX = 1.3f; scaleY = 1.3f }
                .blur(120.dp),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Ink.Background.copy(alpha = 0.3f), Ink.Background.copy(alpha = 0.85f)))),
        )
        Scene(Modifier.fillMaxSize())

        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 64.dp, vertical = 72.dp), contentAlignment = Alignment.Center) {
            val art = minOf(maxHeight, maxWidth * 0.45f, 560.dp)
            // The words take the cover's place, a little wider and the full height.
            val words = DpSize(maxOf(art, minOf(maxWidth * 0.5f, 600.dp)), maxHeight)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(64.dp)) {
                AnimatedContent(
                    targetState = LyricsView.shown,
                    transitionSpec = {
                        (fadeIn(Motion.smooth()) + scaleIn(Motion.smooth(), initialScale = 0.96f)) togetherWith
                            fadeOut(Motion.quick()) using SizeTransform(clip = false) { _, _ -> Motion.smooth() }
                    },
                    contentAlignment = Alignment.Center,
                    label = "coverOrWords",
                ) { lyrics ->
                    Box(Modifier.size(if (lyrics) words else DpSize(art, art)), contentAlignment = Alignment.Center) {
                        if (lyrics) {
                            LyricsPanel(track, state, player, Modifier.fillMaxSize().scrubFocus())
                        } else {
                            // While scrubbing the cover steps out of focus and the time takes its place.
                            AsyncImage(
                                model = track.thumbnail,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                colorFilter = Grayscale,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { scaleX = artScale; scaleY = artScale }
                                    .shadow(if (Ink.palette.light) 24.dp else 40.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black, spotColor = Color.Black)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Ink.SurfaceHigh)
                                    .scrubFocus(),
                            )
                        }
                        ScrubReadout()
                    }
                }
                Column(Modifier.width(420.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        NowPlayingText(
                            track,
                            subtitle = subtitle,
                            onArtist = onArtist,
                            big = true,
                            modifier = Modifier.weight(1f),
                        )
                        FavoriteButton(isFavorite, onToggleFavorite, size = 44.dp, iconSize = 24.dp)
                    }
                    Spacer(Modifier.height(24.dp))
                    TimeScrubber(state, player, compact = false)
                    Spacer(Modifier.height(20.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Transport(state, player, big = true) }
                    Spacer(Modifier.height(24.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally)) {
                        IconAction(AppIcons.PlaylistAdd, S.addToPlaylist, size = 44.dp, iconSize = 22.dp, onClick = onAddToPlaylist)
                        IconAction(
                            AppIcons.Lyrics, S.lyrics, size = 44.dp, iconSize = 22.dp,
                            tint = if (LyricsView.shown) Ink.Text else Ink.Muted,
                            modifier = Modifier.testTag("lyrics-toggle"),
                        ) { LyricsView.shown = !LyricsView.shown }
                        SleepButton(player, size = 44.dp, iconSize = 22.dp)
                        IconAction(AppIcons.Queue, S.queue, size = 44.dp, iconSize = 22.dp, onClick = onOpenQueue)
                    }
                    Spacer(Modifier.height(20.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        VolumeControl(state.volume, player, sliderWidth = 220.dp, big = true)
                    }
                }
            }
        }
    }
}
