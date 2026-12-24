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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.withStyle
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
class SearchState(
    private val scope: CoroutineScope,
    private val historyFile: File? = null,
    private val find: (String) -> SearchPage = { YouTube.search(it) },
    private val more: (SearchPage) -> SearchPage = { YouTube.more(it) },
    /** What people search for that starts like the text; YouTube's own suggestions by default. */
    private val suggest: (String) -> List<String> = YouTube::suggestions,
) {
    var query by mutableStateOf("")
        private set
    /** The query whose results are on screen; while the text differs, suggestions show instead. */
    var searched by mutableStateOf<String?>(null)
        private set
    /** Completions of what is being typed: past searches that fit first, then YouTube's. */
    var suggestions by mutableStateOf(emptyList<Suggestion>())
        private set
    /** The suggestion picked with the arrow keys, or -1 for the typed text itself. */
    var highlighted by mutableStateOf(-1)
        private set
    /**
     * The text was changed since the last search. Typed back to what was searched, it stays
     * suggestions (Enter brings the results back): the page doesn't flip between the two.
     */
    private var editing by mutableStateOf(false)
    val suggesting: Boolean get() = query.isNotBlank() && (editing || query.trim() != searched)
    /** Suggestions for the latest text are on their way. */
    var waiting by mutableStateOf(false)
        private set
    /**
     * Whether the lines under the field are suggestions. With none yet, what was there (recent
     * searches, results) stays until the first ones come, instead of the page going blank between.
     */
    val showingSuggestions: Boolean get() = suggesting && (suggestions.any { !it.mine } || !waiting)
    var tracks by mutableStateOf(emptyList<Track>())
        private set
    var loading by mutableStateOf(false)
        private set
    var loadingMore by mutableStateOf(false)
        private set
    var canLoadMore by mutableStateOf(false)
        private set
    /** Why the next page didn't come, until it does. The results so far stay. */
    var moreError by mutableStateOf<String?>(null)
        private set
    /** The next page didn't come because of the connection: worth asking again once it may be back. */
    var moreOffline by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var history by mutableStateOf(loadHistory())
        private set

    private var page: SearchPage? = null
    private var job: Job? = null
    private var suggestJob: Job? = null

    /** Every keystroke: the text changes at once, suggestions follow a moment later. */
    fun type(text: String) {
        if (text == query) return
        query = text
        if (searched != null) editing = true
        highlighted = -1
        suggestJob?.cancel()
        val q = text.trim()
        if (q.isEmpty()) {
            suggestions = emptyList()
            waiting = false
            return
        }
        // Past searches answer instantly; YouTube's list replaces the rest when it arrives.
        // Until then its old lines stay, so the list under the field doesn't shrink and grow
        // back with every letter (that read as the whole page shaking while typing).
        val mine = history.filter { it.startsWith(q, ignoreCase = true) && !it.equals(q, ignoreCase = true) }.take(MAX_MINE)
        val lowerMine = mine.map { it.lowercase() }.toSet()
        suggestions = (mine.map { Suggestion(it, mine = true) } +
            suggestions.filter { !it.mine && it.text.lowercase() !in lowerMine && !it.text.equals(q, ignoreCase = true) })
            .take(MAX_SUGGESTIONS)
        waiting = true
        suggestJob = scope.launch {
            // Fast typists don't need a request for every letter; a short pause is enough.
            kotlinx.coroutines.delay(SUGGEST_PAUSE_MS)
            val theirs = try {
                withContext(Dispatchers.IO) { suggest(q) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // No network: keep what still fits the text.
                suggestions = suggestions.filter { it.mine || it.text.startsWith(q, ignoreCase = true) }
                if (highlighted >= suggestions.size) highlighted = -1
                waiting = false
                return@launch
            }
            suggestions = (mine.map { Suggestion(it, mine = true) } +
                theirs.filter { it.lowercase() !in lowerMine && !it.equals(q, ignoreCase = true) }.map { Suggestion(it, mine = false) })
                .take(MAX_SUGGESTIONS)
            if (highlighted >= suggestions.size) highlighted = -1
            waiting = false
        }
    }

    /** Arrow keys walk the suggestions; past either end is the typed text again. */
    fun move(step: Int) {
        if (!suggesting || suggestions.isEmpty()) return
        val next = highlighted + step
        highlighted = when {
            next < -1 -> suggestions.lastIndex
            next > suggestions.lastIndex -> -1
            else -> next
        }
    }

    /** Enter: the highlighted suggestion, or what was typed. */
    fun submit() {
        val pick = suggestions.getOrNull(highlighted)?.text
        // Typed back to what is already on screen: just the results again, no new search.
        if (pick == null && query.trim() == searched && tracks.isNotEmpty() && !loading) {
            editing = false
            highlighted = -1
            return
        }
        search(pick ?: query)
    }

    fun search(text: String = query) {
        val q = text.trim()
        if (q.isEmpty()) return
        suggestJob?.cancel()
        query = q
        searched = q
        editing = false
        suggestions = emptyList()
        waiting = false
        highlighted = -1
        remember(q)
        job?.cancel()
        page = null
        tracks = emptyList()
        error = null
        moreError = null
        moreOffline = false
        canLoadMore = false
        loading = true
        job = scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { find(q) }
                page = result
                tracks = result.tracks.distinctBy { it.id }
                // The top results are the likeliest to be played: their audio links get looked
                // up now, so the one clicked starts without that wait.
                scope.launch(Dispatchers.IO) {
                    tracks.take(PREPARED_RESULTS).forEach { runCatching { YouTube.audioUrl(it.id, SoundQuality.stream.current(), whole = true) } }
                }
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

    /** Asked for again twice: one dropped answer must not end the list for good. */
    private suspend fun nextPage(current: SearchPage): SearchPage {
        for (pause in listOf(1_000L, 3_000L)) {
            try {
                return withContext(Dispatchers.IO) { more(current) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                kotlinx.coroutines.delay(pause)
            }
        }
        return withContext(Dispatchers.IO) { more(current) }
    }

    /** The next page of results, when the list is scrolled to its end. */
    fun loadMore() {
        val current = page ?: return
        if (!canLoadMore || loadingMore || loading) return
        loadingMore = true
        job = scope.launch {
            try {
                val next = nextPage(current)
                page = next
                tracks = (tracks + next.tracks).distinctBy { it.id }
                canLoadMore = next.hasMore && next.tracks.isNotEmpty()
                moreError = null
                moreOffline = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // There is still more: it is asked for again, not given up until a new search.
                moreError = describe(e)
                moreOffline = e is IOException
            } finally {
                loadingMore = false
            }
        }
    }

    fun clear() {
        job?.cancel()
        suggestJob?.cancel()
        page = null
        query = ""
        searched = null
        editing = false
        suggestions = emptyList()
        waiting = false
        highlighted = -1
        tracks = emptyList()
        error = null
        loading = false
        loadingMore = false
        moreError = null
        moreOffline = false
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
        const val MAX_MINE = 3
        const val MAX_SUGGESTIONS = 8
        const val SUGGEST_PAUSE_MS = 120L
    }
}

/** One line under the field while typing; [mine] marks a past search of this user's. */
data class Suggestion(val text: String, val mine: Boolean)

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
    // The connection was lost: while the end of the list is on screen, the next page comes by itself once it is back.
    LaunchedEffect(nearEnd, state.moreOffline, state.loadingMore) {
        if (nearEnd && state.moreOffline && !state.loadingMore) {
            kotlinx.coroutines.delay(OFFLINE_RETRY_MS)
            state.loadMore()
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().smoothWheel(list),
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
            if (state.showingSuggestions) {
                items(state.suggestions, key = { "s:${it.mine}:${it.text}" }) { s ->
                    SuggestionRow(s, state.query.trim(), state.suggestions.indexOf(s) == state.highlighted) { state.search(s.text) }
                }
            } else if (state.tracks.isEmpty() && !state.loading) {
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
                val moreError = state.moreError
                if (state.loadingMore || moreError != null) {
                    item(key = "more") {
                        Box(Modifier.widthIn(max = PageMaxWidth).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            // The words stay while it is asked for again: no blinking between the two.
                            if (moreError != null) Text(moreError, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
                            else CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Ink.Muted)
                        }
                    }
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(list), bottomInset)
    }
}

private const val OFFLINE_RETRY_MS = 5_000L

/** A quiet field: the hairline brightens while it has focus. */
@Composable
private fun SearchField(state: SearchState) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val border by animateColorAsState(if (focused) Ink.Muted.copy(alpha = 0.5f) else Ink.Hairline, Motion.quick(), label = "field")
    val shape = RoundedCornerShape(12.dp)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val lineHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
    // The field keeps its own cursor; when the text is replaced from outside (a suggestion
    // picked, the field cleared), the cursor goes to the end of the new text.
    var field by remember { mutableStateOf(TextFieldValue(state.query, TextRange(state.query.length))) }
    if (field.text != state.query) field = TextFieldValue(state.query, TextRange(state.query.length))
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
                value = field,
                onValueChange = {
                    field = it.copy(text = oneLine(it.text))
                    state.type(field.text)
                },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = Ink.Text),
                cursorBrush = SolidColor(Ink.Text),
                interactionSource = source,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { state.submit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    // An empty field measures a little taller than one with text: held to one
                    // line, the caret doesn't hop on the first letter.
                    .height(lineHeight)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> { state.move(1); state.suggesting }
                            Key.DirectionUp -> { state.move(-1); state.suggesting }
                            Key.Escape -> if (state.highlighted >= 0) { state.move(-state.highlighted - 1); true } else false
                            else -> false
                        }
                    }
                    .testTag("search-field")
                    .textInput(),
            )
        }
        AnimatedVisibility(state.query.isNotEmpty(), enter = fadeIn(Motion.quick()), exit = fadeOut(Motion.quick())) {
            IconAction(AppIcons.Close, S.clearSearch, size = 32.dp, iconSize = 18.dp, onClick = state::clear)
        }
    }
}

/**
 * A completion: the part already typed stays quiet, what it adds is bright, so the eye goes
 * straight to the difference ("bl" → bl**inding lights**). Hover or the arrow keys light it.
 */
@Composable
private fun SuggestionRow(s: Suggestion, typed: String, highlighted: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val background by animateColorAsState(
        if (highlighted || source.hovered()) Ink.Hover else androidx.compose.ui.graphics.Color.Transparent, Motion.quick(), label = "s",
    )
    val quiet = Ink.Muted
    val text = remember(s.text, typed, quiet) {
        androidx.compose.ui.text.buildAnnotatedString {
            val starts = typed.isNotEmpty() && s.text.startsWith(typed, ignoreCase = true)
            if (starts) {
                withStyle(androidx.compose.ui.text.SpanStyle(color = quiet)) { append(s.text.substring(0, typed.length)) }
                append(s.text.substring(typed.length))
            } else {
                append(s.text)
            }
        }
    }
    Row(
        Modifier
            .widthIn(max = PageMaxWidth + 16.dp)
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .tappable(pressed = 0.99f, source = source, onClick = onClick)
            .padding(start = 8.dp, end = 12.dp)
            .testTag("suggestion"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (s.mine) AppIcons.History else AppIcons.Search, null, Modifier.size(18.dp), tint = Ink.Faint)
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

/** How many of the top search results get their audio links looked up ahead of a click. */
private const val PREPARED_RESULTS = 3
