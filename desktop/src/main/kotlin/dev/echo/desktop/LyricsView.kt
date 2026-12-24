package dev.echo.desktop

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.echo.player.data.Track
import kotlinx.coroutines.delay

/** Words instead of the cover in the full player (a toggle, kept for the session). */
object LyricsView {
    var shown by mutableStateOf(false)
}

/** Lines are lit this much before their time: VLC reports the position a little late. */
private const val LYRIC_LEAD_MS = 150L
/** After the listener scrolls the words, they are left alone this long. */
private const val USER_SCROLL_HOLD_MS = 4000L

/** The words of [track]: asked for once shown, null where there is no lyrics store. */
@Composable
fun lyricsOf(track: Track?): LyricsState? {
    val store = LyricsSource.store ?: return null
    if (track == null) return null
    LaunchedEffect(store, track.id) { store.request(track) }
    val states by store.states.collectAsState()
    return states[track.id] ?: LyricsState.Loading
}

/** The timed lines of [track], if it has them. */
@Composable
fun syncedLinesOf(track: Track?): List<LyricLine>? =
    ((lyricsOf(track) as? LyricsState.Ready)?.lyrics as? Lyrics.Synced)?.lines

/**
 * The line sung now. VLC reports the position about four times a second; between reports the
 * time runs on by the clock, and the next line is lit at its moment, not at the next report.
 */
@Composable
fun rememberLyricIndex(lines: List<LyricLine>, state: PlayerState): Int {
    var index by remember(lines) { mutableIntStateOf(Lrc.currentLine(lines, state.positionMs + LYRIC_LEAD_MS)) }
    val anchor = state.positionMs
    val running = state.playing && !state.loading
    LaunchedEffect(lines, anchor, running) {
        val start = System.nanoTime()
        while (true) {
            val elapsed = if (running) (System.nanoTime() - start) / 1_000_000 else 0L
            // Never run on far past a report: a stalled stream doesn't sing on.
            val position = anchor + elapsed.coerceAtMost(2000) + LYRIC_LEAD_MS
            index = Lrc.currentLine(lines, position)
            if (!running) break
            val next = lines.getOrNull(index + 1)?.timeMs ?: break
            val wait = next - position
            if (wait > 2000) break // a fresher report comes long before
            delay(wait.coerceAtLeast(1))
        }
    }
    return index
}

/**
 * The words of the playing track in the full player, like Apple Music: large lines, the one sung
 * now bright, the rest dimmed; they glide along by themselves, and a click on a line goes there.
 */
@Composable
fun LyricsPanel(track: Track, state: PlayerState, player: Player, modifier: Modifier = Modifier) {
    val lyrics = lyricsOf(track)
    AnimatedContent(
        targetState = track.id to lyrics.phase(),
        transitionSpec = { fadeIn(Motion.smooth()) togetherWith fadeOut(Motion.quick()) },
        contentAlignment = Alignment.CenterStart,
        label = "lyrics",
        modifier = modifier.testTag("lyrics"),
    ) { (_, phase) ->
        val ready = (lyrics as? LyricsState.Ready)?.lyrics
        when {
            phase == Phase.Synced && ready is Lyrics.Synced -> LyricsList(ready.lines, synced = true, state, player)
            phase == Phase.Plain && ready is Lyrics.Plain ->
                LyricsList(ready.lines.map { LyricLine(-1, it) }, synced = false, state, player)
            else -> LyricsNote(
                when (phase) {
                    Phase.Loading -> S.lyricsLoading
                    Phase.Instrumental -> S.lyricsInstrumental
                    else -> S.lyricsNotFound
                },
            )
        }
    }
}

private enum class Phase { Loading, Synced, Plain, Instrumental, Missing }

private fun LyricsState?.phase(): Phase = when (this) {
    null -> Phase.Missing
    LyricsState.Loading -> Phase.Loading
    is LyricsState.Failed -> Phase.Missing
    is LyricsState.Ready -> when (lyrics) {
        is Lyrics.Synced -> Phase.Synced
        is Lyrics.Plain -> Phase.Plain
        Lyrics.Instrumental -> Phase.Instrumental
        Lyrics.None -> Phase.Missing
    }
}

@Composable
private fun LyricsNote(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text,
            color = Ink.Muted,
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.testTag("lyrics-note"),
        )
    }
}

@Composable
private fun LyricsList(lines: List<LyricLine>, synced: Boolean, state: PlayerState, player: Player) {
    val list = rememberLazyListState()
    val current = if (synced) rememberLyricIndex(lines, state) else -1
    var userAt by remember { mutableLongStateOf(0L) }
    var placed by remember { mutableStateOf(false) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        // The line sung now sits a third of the way down, as in Apple Music.
        val anchor = maxHeight * 0.3f
        LaunchedEffect(current, userAt) {
            if (!synced) return@LaunchedEffect
            val held = System.currentTimeMillis() - userAt
            if (held < USER_SCROLL_HOLD_MS) delay(USER_SCROLL_HOLD_MS - held)
            val target = current.coerceAtLeast(0)
            if (!placed) {
                list.scrollToItem(target)
                placed = true
            } else {
                list.glideTo(target)
            }
        }
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(top = anchor, bottom = maxHeight - anchor),
            modifier = Modifier
                .fillMaxSize()
                .fadeEdges()
                .pointerInput(Unit) {
                    // The listener's own scrolling, seen before the list takes it.
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Scroll) userAt = System.currentTimeMillis()
                        }
                    }
                }
                .smoothWheel(list),
        ) {
            itemsIndexed(lines) { i, line ->
                LyricRow(
                    line,
                    active = !synced || i == current,
                    synced = synced,
                    nextMs = lines.getOrNull(i + 1)?.timeMs,
                    state = state.takeIf { synced && i == current },
                    onClick = if (synced) {
                        {
                            player.seek(line.timeMs)
                            userAt = 0L
                        }
                    } else null,
                )
            }
            item {
                Text(
                    S.lyricsSource,
                    color = Ink.Faint,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = 12.dp, top = 24.dp),
                )
            }
        }
    }
}

/** Scrolls so that [index] sits at the anchor, gliding if it's near, jumping if it's far. */
private suspend fun LazyListState.glideTo(index: Int) {
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    if (item == null) {
        scrollToItem(index)
        return
    }
    val distance = item.offset.toFloat()
    if (kotlin.math.abs(distance) < 1f) return
    animateScrollBy(distance, Motion.smooth())
}

/**
 * Where the song is now, for a line being sung: runs on by the clock between the player's reports, a
 * frame at a time, and only until [endMs]: then nothing in the line moves any more.
 */
@Composable
private fun rememberSungTo(state: PlayerState?, endMs: Long): LongState {
    val at = remember { mutableLongStateOf(Long.MIN_VALUE) }
    val anchor = (state ?: return at).positionMs + LYRIC_LEAD_MS
    val running = state.playing && !state.loading
    // Sung again (a jump back): not a frame of how it was left.
    remember(at) { at.longValue = anchor }
    val onScreen = LocalOnScreen.current
    LaunchedEffect(anchor, running, endMs, onScreen) {
        val start = System.nanoTime()
        // A report a little behind the clock doesn't take back words already lit; a jump back does.
        val ahead = at.longValue - anchor
        at.longValue = if (ahead in 0..REPORT_SLACK_MS) at.longValue else anchor
        while (running && onScreen && at.longValue < endMs) {
            withInfiniteAnimationFrameNanos { }
            val elapsed = (System.nanoTime() - start) / 1_000_000
            // Never run on far past a report: a stalled stream doesn't sing on.
            if (elapsed > 2000) break
            at.longValue = maxOf(at.longValue, anchor + elapsed)
            if (Graphics.lite) delay(LITE_WORD_GAP_MS)
        }
    }
    return at
}

/** How far a report may lag behind the clock without being a jump. */
private const val REPORT_SLACK_MS = 400L
private const val LITE_WORD_GAP_MS = 60L
/** The light crosses a word while it is sung, but not faster or slower than this. */
private const val WORD_MIN_MS = 140L
private const val WORD_MAX_MS = 700L

/** How long the light takes over word [i]. */
private fun sungFor(starts: List<Long>, i: Int): Long =
    ((starts.getOrNull(i + 1) ?: (starts[i] + 400)) - starts[i]).coerceIn(WORD_MIN_MS, WORD_MAX_MS)

@Composable
private fun LyricRow(
    line: LyricLine,
    active: Boolean,
    synced: Boolean,
    nextMs: Long?,
    /** The player, for the line sung now; null for the others. */
    state: PlayerState?,
    onClick: (() -> Unit)?,
) {
    val dim = Ink.Text.copy(alpha = if (Ink.palette.light) 0.28f else 0.32f)
    val bright = Ink.Text
    // Bigger without reflowing: the line is scaled from its left edge.
    val scale by animateFloatAsState(if (active && synced) 1f else 0.94f, Motion.smooth(), label = "lyricScale")
    // The line lights up word by word and goes dark as a whole.
    val glow by animateFloatAsState(if (active) 1f else 0f, if (active) snap() else Motion.smooth(), label = "lyricGlow")
    val words = remember(line.text) { LyricWords.of(line.text.ifEmpty { LyricWords.PAUSE }) }
    val starts = remember(line, nextMs) { LyricWords.starts(line, nextMs) }
    val sungTo = rememberSungTo(state, if (starts.isEmpty()) line.timeMs else starts.last() + sungFor(starts, starts.lastIndex))
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val source = remember { MutableInteractionSource() }
    val hover by animateColorAsState(
        if (onClick != null && source.hovered()) Ink.Hover else Color.Transparent,
        Motion.quick(),
        label = "lyricHover",
    )
    val pause = line.text.isEmpty()
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(hover)
            .then(if (onClick != null) Modifier.tappable(pressed = 0.98f, source = source, onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = if (synced) 10.dp else 4.dp),
    ) {
        if (pause && !synced) {
            Box(Modifier.height(12.dp))
        } else {
            Text(
                if (pause) LyricWords.PAUSE else line.text,
                color = if (synced) dim else bright,
                fontSize = if (synced) 30.sp else 24.sp,
                lineHeight = if (synced) 36.sp else 32.sp,
                fontWeight = FontWeight.Bold,
                onTextLayout = { layout = it },
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }.drawWithContent {
                    drawContent()
                    val text = layout
                    if (synced && glow > 0f && text != null) sing(text, words, starts, sungTo.longValue, bright, glow)
                },
            )
        }
    }
}

/** The words of a line sung by [at], over the dimmed ones: the light runs along each in its turn, with a soft edge. */
private fun DrawScope.sing(text: TextLayoutResult, words: List<IntRange>, starts: List<Long>, at: Long, color: Color, alpha: Float) {
    val length = text.layoutInput.text.length
    val soft = 18.dp.toPx()
    for ((i, word) in words.withIndex()) {
        if (word.last >= length || at < starts[i]) return
        val sung = ((at - starts[i]) / sungFor(starts, i).toFloat()).coerceIn(0f, 1f)
        val rows = text.getLineForOffset(word.first)..text.getLineForOffset(word.last)
        // A word longer than the line is broken: it may take several.
        for (row in rows) {
            val from = maxOf(word.first, text.getLineStart(row))
            val to = minOf(word.last, text.getLineEnd(row, visibleEnd = true) - 1)
            if (to < from) continue
            val a = text.getBoundingBox(from)
            val b = text.getBoundingBox(to)
            val left = minOf(a.left, b.left) - 1f
            val right = maxOf(a.right, b.right) + 1f
            clipRect(left, text.getLineTop(row), right, text.getLineBottom(row)) {
                if (sung >= 1f) {
                    drawText(text, color, alpha = alpha)
                } else {
                    val edge = left + (right - left + soft) * sung
                    // Right-to-left scripts are sung from the other side.
                    val back = text.getBidiRunDirection(from) == ResolvedTextDirection.Rtl
                    val (x0, x1) = if (back) left + right - edge + soft to left + right - edge else edge - soft to edge
                    drawText(text, Brush.linearGradient(listOf(color, color.copy(alpha = 0f)), Offset(x0, 0f), Offset(x1, 0f)), alpha = alpha)
                }
            }
        }
    }
}

/** The words fade out at the top and bottom edges instead of being cut. */
private fun Modifier.fadeEdges(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val edge = 0.12f
        drawRect(
            Brush.verticalGradient(
                0f to Color.Transparent,
                edge to Color.Black,
                1f - edge to Color.Black,
                1f to Color.Transparent,
                startY = 0f,
                endY = size.height,
            ),
            topLeft = Offset.Zero,
            size = size,
            blendMode = BlendMode.DstIn,
        )
    }
