package dev.echo.desktop

import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
                if (result.tracks.isEmpty()) error = S.nothingFound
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
        is ReCaptchaException -> S.youtubeLimited
        is IOException -> S.noYoutube
        // YouTube's own "nothing found" (or an age check it won't let us past).
        is org.schabi.newpipe.extractor.search.SearchExtractor.NothingFoundException -> S.nothingFound
        else -> S.searchError(e.message ?: e.javaClass.simpleName)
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
    soundOn: Boolean = true,
    bottomInset: Dp = 0.dp,
) {
    val list = rememberLazyListState()
    // Near the bottom: fetch the next page.
    val nearEnd by remember {
        derivedStateOf {
            val last = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= list.layoutInfo.totalItemsCount - 5
        }
    }
    LaunchedEffect(nearEnd, state.tracks.size) { if (nearEnd && state.tracks.isNotEmpty()) state.loadMore() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = PagePadding - 8.dp, end = PagePadding - 8.dp, bottom = bottomInset + 32.dp),
        ) {
            item(key = "field") {
                Column(Modifier.padding(horizontal = 8.dp).widthIn(max = PageMaxWidth)) {
                    LargeTitle(S.navSearch)
                    SearchField(state)
                    Box(Modifier.height(44.dp), contentAlignment = Alignment.CenterStart) {
                        when {
                            state.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp, color = Ink.Muted)
                                Spacer(Modifier.width(8.dp))
                                Text(S.searching, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
                            }
                            state.error != null -> Text(state.error!!, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
                        }
                    }
                }
            }
            if (state.tracks.isEmpty() && !state.loading) {
                if (state.history.isNotEmpty()) {
                    item(key = "historyTitle") {
                        Text(
                            S.recentSearches,
                            style = MaterialTheme.typography.titleMedium,
                            color = Ink.Text,
                            modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
                        )
                    }
                    items(state.history, key = { "q:$it" }) { q -> HistoryRow(q, state) }
                }
            } else {
                items(state.tracks, key = { it.id }) { track ->
                    Box(Modifier.widthIn(max = PageMaxWidth + 16.dp)) {
                        TrackRow(track, track.id == playingId, soundOn = soundOn, onClick = { onPlay(track, state.tracks) }) { close ->
                            menu(track, close)
                        }
                    }
                }
                if (state.loadingMore) {
                    item(key = "more") {
                        Box(Modifier.widthIn(max = PageMaxWidth).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Ink.Muted)
                        }
                    }
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(list), bottomInset)
    }
}

/** A quiet field: the hairline brightens while it has focus. */
@Composable
private fun SearchField(state: SearchState) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border by animateColorAsState(if (focused) Ink.Muted.copy(alpha = 0.5f) else Ink.Hairline, Motion.quick(), label = "field")
    val shape = RoundedCornerShape(12.dp)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(shape)
            .background(Ink.Surface)
            .border(1.dp, border, shape)
            .padding(start = 14.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Search, null, Modifier.size(20.dp), tint = Ink.Muted)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (state.query.isEmpty()) {
                Text(S.searchPlaceholder, style = MaterialTheme.typography.bodyLarge, color = Ink.Faint)
            }
            BasicTextField(
                value = state.query,
                onValueChange = { state.query = oneLine(it) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink.Text),
                cursorBrush = SolidColor(Ink.Text),
                interactionSource = source,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.search() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).textInput(),
            )
        }
        AnimatedVisibility(state.query.isNotEmpty(), enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
            IconAction(AppIcons.Close, S.clearSearch, size = 32.dp, iconSize = 18.dp, onClick = state::clear)
        }
    }
}

@Composable
private fun HistoryRow(q: String, state: SearchState) {
    val source = remember { MutableInteractionSource() }
    val background by animateColorAsState(if (source.hovered()) Ink.Hover else androidx.compose.ui.graphics.Color.Transparent, Motion.quick(), label = "q")
    Row(
        Modifier
            .widthIn(max = PageMaxWidth + 16.dp)
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .tappable(pressed = 0.99f, source = source) { state.search(q) }
            .padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.History, null, Modifier.size(18.dp), tint = Ink.Faint)
        Spacer(Modifier.width(12.dp))
        Text(q, style = MaterialTheme.typography.bodyLarge, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IconAction(AppIcons.Close, S.forgetSearch, size = 32.dp, iconSize = 16.dp, tint = Ink.Faint) { state.forget(q) }
    }
}
