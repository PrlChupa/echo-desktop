package dev.echo.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.echo.player.data.SearchPage
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.File
import java.io.IOException

/**
 * Lives above the screen, so results survive switching tabs.
 * Recent queries are kept in [historyFile], one per line; without a file they last for the session.
 */
class SearchState(private val scope: CoroutineScope, private val historyFile: File? = null) {
    var query by mutableStateOf("")
    var tracks by mutableStateOf(emptyList<Track>())
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var canLoadMore by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var history by mutableStateOf(loadHistory())
        private set

    private var page: SearchPage? = null
    private var job: Job? = null

    fun search(text: String = query) {
        val q = text.trim()
        if (q.isEmpty()) return
        query = q
        remember(q)
        job?.cancel()
        page = null
        tracks = emptyList()
        error = null
        canLoadMore = false
        loading = true
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { YouTube.search(q) }
                page = result
                tracks = result.tracks.distinctBy { it.id }
                canLoadMore = result.hasMore
                if (result.tracks.isEmpty()) error = "Ничего не нашлось"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = describe(e)
            } finally {
                loading = false
            }
        }
    }

    /** The next page of results, when the list is scrolled to its end. */
    fun loadMore() {
        val current = page ?: return
        if (!canLoadMore || loadingMore || loading) return
        loadingMore = true
        job = scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { YouTube.more(current) }
                page = next
                tracks = (tracks + next.tracks).distinctBy { it.id }
                canLoadMore = next.hasMore && next.tracks.isNotEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                canLoadMore = false
            } finally {
                loadingMore = false
            }
        }
    }

    fun clear() {
        job?.cancel()
        page = null
        query = ""
        tracks = emptyList()
        error = null
        loading = false
        loadingMore = false
        canLoadMore = false
    }

    fun forget(q: String) {
        history = history - q
        saveHistory()
    }

    private fun remember(q: String) {
        history = (listOf(q) + (history - q)).take(MAX_HISTORY)
        saveHistory()
    }

    private fun loadHistory(): List<String> =
        historyFile?.takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }.orEmpty()

    private fun saveHistory() {
        val file = historyFile ?: return
        runCatching {
            file.absoluteFile.parentFile.mkdirs()
            file.writeText(history.joinToString("\n"))
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is ReCaptchaException -> "YouTube временно ограничил запросы. Попробуй позже"
        is IOException -> "Нет соединения с YouTube"
        else -> "Ошибка поиска: ${e.message ?: e.javaClass.simpleName}"
    }

    private companion object {
        const val MAX_HISTORY = 20
    }
}

@Composable
fun SearchScreen(
    state: SearchState,
    playingId: String?,
    onPlay: (Track, List<Track>) -> Unit,
    menu: @Composable ColumnScope.(Track, close: () -> Unit) -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        OutlinedTextField(
            value = state.query,
            onValueChange = { state.query = it },
            placeholder = { Text("Поиск музыки") },
            singleLine = true,
            trailingIcon = if (state.query.isNotEmpty()) {
                { TextButton(onClick = state::clear) { Text("✕", color = Ink.Muted) } }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { state.search() }),
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            state.loading -> Text("Ищу…", Modifier.padding(vertical = 12.dp), color = Ink.Muted)
            state.error != null -> Text(state.error!!, Modifier.padding(vertical = 12.dp), color = Ink.Muted)
        }
        if (state.tracks.isEmpty() && !state.loading) {
            History(state)
            return@Column
        }

        val list = rememberLazyListState()
        // Near the bottom: fetch the next page.
        val nearEnd by remember {
            derivedStateOf {
                val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                last >= list.layoutInfo.totalItemsCount - 5
            }
        }
        LaunchedEffect(nearEnd, state.tracks.size) { if (nearEnd) state.loadMore() }

        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp), state = list) {
            items(state.tracks, key = { it.id }) { track ->
                TrackRow(track, track.id == playingId, onClick = { onPlay(track, state.tracks) }) { close ->
                    menu(track, close)
                }
            }
            if (state.loadingMore) {
                item { Text("Загружаю ещё…", Modifier.padding(12.dp), color = Ink.Muted) }
            }
        }
    }
}

@Composable
private fun History(state: SearchState) {
    if (state.history.isEmpty()) return
    Text(
        "Недавние запросы",
        color = Ink.Text,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp),
    )
    LazyColumn {
        items(state.history, key = { it }) { q ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { state.search(q) }.padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(q, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = { state.forget(q) }) { Text("✕", color = Ink.Muted) }
            }
        }
    }
}
