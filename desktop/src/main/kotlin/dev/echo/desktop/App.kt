package dev.echo.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Library
import dev.echo.player.data.Track

sealed interface Screen {
    data object Search : Screen
    data object Mine : Screen
    data object Favorites : Screen
}

/** The whole window: tabs on top, the current screen, the player bar at the bottom. */
@Composable
fun App(library: Library, player: Player) {
    EchoTheme {
        val scope = rememberCoroutineScope()
        val search = remember { SearchState(scope) }
        var screen by remember { mutableStateOf<Screen>(Screen.Search) }
        val state by player.state.collectAsState()
        val favorites by library.favorites.collectAsState()
        val favoriteIds = remember(favorites) { favorites.map { it.id }.toHashSet() }
        val playingId = state.current?.id

        val trackMenu: @Composable ColumnScope.(Track, () -> Unit) -> Unit = { track, close ->
            val favorite = track.id in favoriteIds
            MenuItem(if (favorite) "Убрать из избранного" else "В избранное") {
                close()
                library.toggleFavorite(track)
            }
        }

        Column(Modifier.fillMaxSize().background(Ink.Background)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Tab("Поиск", screen == Screen.Search) { screen = Screen.Search }
                Tab("Моё", screen != Screen.Search) { screen = Screen.Mine }
            }
            Box(Modifier.weight(1f)) {
                when (screen) {
                    Screen.Search -> SearchScreen(search, playingId, player::play, trackMenu)
                    Screen.Mine -> MineScreen(favorites, onOpenFavorites = { screen = Screen.Favorites })
                    Screen.Favorites -> CollectionScreen(
                        title = "Избранное",
                        tracks = favorites,
                        playingId = playingId,
                        onBack = { screen = Screen.Mine },
                        onPlay = player::play,
                        menu = trackMenu,
                    )
                }
            }
            state.current?.let { current ->
                PlayerBar(state, player, current.id in favoriteIds) { library.toggleFavorite(current) }
            }
        }
    }
}

@Composable
private fun Tab(text: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(
            text,
            color = if (selected) Ink.Text else Ink.Muted,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
