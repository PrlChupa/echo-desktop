package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/** Where the import is: the dialog shows one of these at a time. */
private sealed interface ImportStep {
    data object Input : ImportStep
    data object Opening : ImportStep
    data class Matching(val name: String, val total: Int) : ImportStep
    data class Finished(
        val playlistId: String,
        val name: String,
        val found: Int,
        val total: Int,
        val missing: List<SourceTrack>,
        /** How many the source playlist really has: more than [total] when it showed only part. */
        val sourceTotal: Int,
    ) : ImportStep
}

/** How many of the songs not found are named in the summary; the rest are counted. */
private const val MISSING_SHOWN = 5

/**
 * Copies a playlist from Spotify or Yandex Music: a link goes in, the songs are looked up on
 * YouTube Music ("Найдено 37 из 52"), and a playlist of the same name comes out. Closing the
 * dialog midway stops the import and creates nothing.
 *
 * [load] and [search] block on the network; they run off the main thread here.
 */
@Composable
fun ImportDialog(
    initialLink: String,
    load: (ImportLink) -> SourcePlaylist,
    search: (String) -> List<Track>,
    onCreate: (name: String, tracks: List<Track>) -> String,
    onOpen: (playlistId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf(initialLink) }
    var error by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf<ImportStep>(ImportStep.Input) }
    // Songs looked for and found: apart from the step, so that a late report can't bring a finished import back.
    var progress by remember { mutableStateOf(0 to 0) }
    var job by remember { mutableStateOf<Job?>(null) }
    val focus = remember { FocusRequester() }

    fun start() {
        if (job?.isActive == true) return
        val parsed = ImportLink.parse(link)
        if (parsed == null) {
            error = S.importBadLink
            return
        }
        error = null
        step = ImportStep.Opening
        job = scope.launch {
            try {
                val source = withContext(Dispatchers.IO) { runInterruptible { load(parsed) } }
                val name = source.name.ifBlank { S.importTitle }
                progress = 0 to 0
                step = ImportStep.Matching(name, source.tracks.size)
                val matches = matchTracks(source.tracks, search) { done, found ->
                    // Progress comes from the search threads; the state is read on the main one.
                    scope.launch { if (done > progress.first) progress = done to found }
                }
                val tracks = matches.filterNotNull()
                if (tracks.isEmpty()) {
                    error = S.importNothingFound
                    step = ImportStep.Input
                    return@launch
                }
                val id = onCreate(name, tracks)
                step = ImportStep.Finished(
                    playlistId = id,
                    name = name,
                    found = tracks.size,
                    total = source.tracks.size,
                    missing = source.tracks.filterIndexed { i, _ -> matches[i] == null },
                    sourceTotal = source.total,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = when {
                    e is ReCaptchaException -> S.youtubeLimited
                    e is ImportException && e.reason == ImportException.Reason.NotFound -> S.importNotFound
                    e is ImportException && e.reason == ImportException.Reason.Empty -> S.importEmpty
                    else -> S.importUnavailable
                }
                step = ImportStep.Input
            }
        }
    }

    fun cancel() {
        job?.cancel()
        onDismiss()
    }

    val current = step
    EchoDialog(
        title = if (current is ImportStep.Finished) S.importDone else S.importTitle,
        onDismiss = ::cancel,
        confirm = {
            when (current) {
                ImportStep.Input -> CapsuleButton(
                    S.importStart,
                    primary = true,
                    enabled = link.isNotBlank(),
                    modifier = Modifier.testTag("dialog-confirm"),
                    onClick = ::start,
                )
                is ImportStep.Finished -> CapsuleButton(S.importOpen, primary = true, modifier = Modifier.testTag("dialog-confirm")) {
                    onOpen(current.playlistId)
                }
                else -> Unit
            }
        },
        dismiss = {
            if (current is ImportStep.Finished) {
                CapsuleButton(S.importClose, onClick = onDismiss, modifier = Modifier.testTag("dialog-cancel"))
            } else {
                CapsuleButton(S.cancel, onClick = ::cancel, modifier = Modifier.testTag("dialog-cancel"))
            }
        },
    ) {
        when (current) {
            ImportStep.Input -> Column {
                LaunchedEffect(Unit) { focus.requestFocus() }
                Text(S.importHint, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
                Spacer(Modifier.height(14.dp))
                DialogField(
                    value = link,
                    onValueChange = {
                        link = oneLine(it).trim()
                        error = null
                    },
                    placeholder = "open.spotify.com/playlist/…",
                    onDone = ::start,
                    modifier = Modifier.focusRequester(focus),
                )
                error?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Ink.Error, modifier = Modifier.testTag("import-error"))
                }
            }
            ImportStep.Opening -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Ink.Muted)
                Spacer(Modifier.width(12.dp))
                Text(S.importOpening, style = MaterialTheme.typography.bodyLarge, color = Ink.Muted)
            }
            is ImportStep.Matching -> Column {
                Text(current.name, style = MaterialTheme.typography.titleMedium, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    S.importFound(progress.second, current.total),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Ink.Muted,
                    modifier = Modifier.testTag("import-progress"),
                )
                Spacer(Modifier.height(14.dp))
                ProgressLine(if (current.total == 0) 0f else progress.first.toFloat() / current.total)
            }
            is ImportStep.Finished -> Column(Modifier.testTag("import-summary")) {
                Text(current.name, style = MaterialTheme.typography.titleMedium, color = Ink.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(S.importFound(current.found, current.total), style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
                if (current.sourceTotal > current.total) {
                    Spacer(Modifier.height(8.dp))
                    Text(S.importPartial(current.total, current.sourceTotal), style = MaterialTheme.typography.bodySmall, color = Ink.Faint)
                }
                if (current.missing.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Text(S.importMissing(current.missing.size), style = MaterialTheme.typography.bodyMedium, color = Ink.Text)
                    Spacer(Modifier.height(4.dp))
                    for (track in current.missing.take(MISSING_SHOWN)) {
                        Text(track.label, style = MaterialTheme.typography.bodySmall, color = Ink.Faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (current.missing.size > MISSING_SHOWN) {
                        Text(S.importAndMore(current.missing.size - MISSING_SHOWN), style = MaterialTheme.typography.bodySmall, color = Ink.Faint)
                    }
                }
            }
        }
    }
}

/** A thin bright line filling a hairline track, gliding to each new value. */
@Composable
private fun ProgressLine(fraction: Float) {
    val shown by animateFloatAsState(fraction.coerceIn(0f, 1f), Motion.smooth(), label = "import-progress")
    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Ink.Hairline)) {
        Box(Modifier.fillMaxWidth(shown).height(4.dp).clip(CircleShape).background(Ink.Text))
    }
}

/** "Импорт по ссылке" under the name of a new playlist: the way to the import dialog. */
@Composable
fun ImportLinkRow(onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val background by animateColorAsState(if (source.hovered()) Ink.Hover else Color.Transparent, Motion.quick(), label = "import-row")
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .tappable(pressed = 0.99f, source = source, onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag("import-link"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(AppIcons.Link, null, Modifier.size(18.dp), tint = Ink.Muted)
        Spacer(Modifier.width(10.dp))
        Text(S.importFromLink, style = MaterialTheme.typography.bodyMedium, color = Ink.Muted)
    }
}
