package dev.echo.desktop

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import androidx.compose.animation.animateColorAsState
import dev.echo.player.data.Playlist
import dev.echo.player.data.Track

/** The "Моё" page: favorites, the playlists, and a tile to start a new one. */
@Composable
fun MineScreen(
    favorites: List<Track>,
    playlists: List<Playlist>,
    onOpenFavorites: () -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onNewPlaylist: () -> Unit,
    playlistMenu: @Composable ColumnScope.(Playlist, close: () -> Unit) -> Unit,
    bottomInset: Dp = 0.dp,
) {
    val grid = rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = grid,
            // Compact tiles: a shelf of covers, not a wall of posters.
            columns = GridCells.Adaptive(TILE_MIN),
            modifier = Modifier.fillMaxSize().smoothWheel(grid),
            contentPadding = PaddingValues(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) { LargeTitle(S.navMine, modifier = Modifier.padding(bottom = 0.dp)) }
            item(key = "favorites") {
                CollectionTile(S.favorites, tracksLabel(favorites.size), favorites, onOpenFavorites, emptyIcon = AppIcons.Heart)
            }
            items(playlists, key = { it.id }) { playlist ->
                CollectionTile(
                    playlist.name,
                    tracksLabel(playlist.tracks.size),
                    playlist.tracks,
                    onClick = { onOpenPlaylist(playlist) },
                    menu = { close -> playlistMenu(playlist, close) },
                )
            }
            item(key = "new") { NewPlaylistTile(onNewPlaylist) }
        }
        PageScrollbar(rememberScrollbarAdapter(grid), bottomInset)
    }
}

/** A square of covers: one, or four in a grid once there are enough. */
@Composable
fun Collage(tracks: List<Track>, size: Dp, corner: Dp, emptyIcon: androidx.compose.ui.graphics.vector.ImageVector = AppIcons.Note) {
    val shape = RoundedCornerShape(corner)
    val covers = tracks.mapNotNull { it.thumbnail }.distinct()
    Box(Modifier.size(size).clip(shape).background(Ink.SurfaceHigh), contentAlignment = Alignment.Center) {
        when {
            covers.size >= 4 -> Column {
                for (r in 0..1) Row {
                    for (c in 0..1) {
                        AsyncImage(covers[r * 2 + c], null, Modifier.size(size / 2), contentScale = ContentScale.Crop, colorFilter = Grayscale)
                    }
                }
            }
            covers.isNotEmpty() -> AsyncImage(covers.first(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, colorFilter = Grayscale)
            else -> Icon(emptyIcon, null, Modifier.size(size / 4), tint = Ink.Faint)
        }
    }
}

@Composable
private fun CollectionTile(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    onClick: () -> Unit,
    emptyIcon: androidx.compose.ui.graphics.vector.ImageVector = AppIcons.Note,
    menu: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
) {
    Column {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().tappable(pressed = 0.97f, onClick = onClick)) {
            Collage(tracks, maxWidth, 10.dp, emptyIcon)
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).tappable(pressed = 1f, onClick = onClick)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Ink.Muted)
            }
            if (menu != null) MoreMenu(content = menu)
        }
    }
}

@Composable
private fun NewPlaylistTile(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val background by animateColorAsState(if (source.hovered()) Ink.Surface else Ink.Raised, Motion.quick(), label = "new")
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.tappable(pressed = 0.97f, source = source, onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).background(background).border(0.75.dp, Ink.Hairline, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(AppIcons.Add, null, Modifier.size(26.dp), tint = Ink.Muted)
        }
        Text(
            S.newPlaylist,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Ink.Muted,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/** Favorites or one playlist: a header with the collage and actions, then the tracks. */
@Composable
fun CollectionScreen(
    title: String,
    tracks: List<Track>,
    playingId: String?,
    soundOn: Boolean,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    menu: @Composable ColumnScope.(Track, close: () -> Unit) -> Unit,
    headerMenu: (@Composable ColumnScope.(close: () -> Unit) -> Unit)? = null,
    emptyIcon: androidx.compose.ui.graphics.vector.ImageVector = AppIcons.Note,
    bottomInset: Dp = 0.dp,
    onMove: ((from: Int, to: Int) -> Unit)? = null,
    /** Under the title instead of the track count, e.g. a mix's artists. */
    subtitle: String? = null,
    /** In place of the collage, drawn at the size given (a mix brings its own cover). */
    cover: (@Composable (size: Dp) -> Unit)? = null,
) {
    val list = rememberLazyListState()
    // The order on screen: while a row is being dragged it runs ahead of the library, which
    // hears about the move once the row is let go. A change from outside starts it afresh.
    var order by remember(tracks) { mutableStateOf(tracks) }
    val (reorder, reorderable) = rememberReorder(
        list,
        canMove = { onMove != null && it != "header" },
        onMove = { from, to ->
            val a = order.indexOfFirst { it.id == from }
            val b = order.indexOfFirst { it.id == to }
            if (a >= 0 && b >= 0) order = order.toMutableList().apply { add(b, removeAt(a)) }
        },
        onDrop = { key ->
            val from = tracks.indexOfFirst { it.id == key }
            val to = order.indexOfFirst { it.id == key }
            if (from >= 0 && to >= 0 && from != to) onMove?.invoke(from, to)
        },
        bottomInset = bottomInset,
    )
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().smoothWheel(list).then(reorderable).testTag("collection"),
            state = list,
            contentPadding = PaddingValues(start = PagePadding - 8.dp, end = PagePadding - 8.dp, bottom = bottomInset + 32.dp),
        ) {
            item(key = "header") {
                Column(Modifier.padding(horizontal = 8.dp).widthIn(max = PageMaxWidth)) {
                    IconAction(AppIcons.Back, S.back, modifier = Modifier.padding(top = 20.dp), tint = Ink.Text, onClick = onBack)
                    Row(Modifier.padding(top = 16.dp, bottom = 28.dp), verticalAlignment = Alignment.Bottom) {
                        if (cover != null) cover(200.dp) else Collage(tracks, 200.dp, 16.dp, emptyIcon)
                        Spacer(Modifier.width(28.dp))
                        Column(Modifier.weight(1f)) {
                            Text(title, style = MaterialTheme.typography.displaySmall, color = Ink.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                subtitle ?: tracksLabel(tracks.size),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Ink.Faint,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(20.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (order.isNotEmpty()) {
                                    CapsuleButton(S.listen, AppIcons.Play, primary = true) { onPlay(order.first(), order) }
                                    CapsuleButton(S.shuffle, AppIcons.Shuffle) {
                                        val shuffled = order.shuffled()
                                        onPlay(shuffled.first(), shuffled)
                                    }
                                }
                                if (headerMenu != null) MoreMenu(content = headerMenu)
                            }
                        }
                    }
                    if (tracks.isEmpty()) {
                        Text(S.empty, style = MaterialTheme.typography.bodyMedium, color = Ink.Faint)
                    }
                }
            }
            items(order, key = { it.id }) { track ->
                val held = reorder.dragged == track.id
                val lift by animateFloatAsState(if (held) 1f else 0f, Motion.quick(), label = "lift")
                Box(
                    Modifier
                        .widthIn(max = PageMaxWidth + 16.dp)
                        // The row in hand follows the pointer itself; only the others glide.
                        .animateItem(fadeInSpec = null, placementSpec = if (held) null else Motion.smooth())
                        .zIndex(if (held || reorder.settlingKey == track.id) 1f else 0f)
                        .graphicsLayer {
                            translationY = reorder.offsetOf(track.id)
                            shadowElevation = lift * 16.dp.toPx()
                            shape = RoundedCornerShape(10.dp)
                            clip = false
                        }
                        .background(Ink.Raised.copy(alpha = lift), RoundedCornerShape(10.dp)),
                ) {
                    TrackRow(track, track.id == playingId, soundOn = soundOn, onClick = { onPlay(track, order) }) { close -> menu(track, close) }
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(list), bottomInset)
    }
}

/** The narrowest a library tile gets; the grid fits as many as the width allows. */
private val TILE_MIN = 136.dp
