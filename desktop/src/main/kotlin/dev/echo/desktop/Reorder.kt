package dev.echo.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.awt.Cursor
import kotlin.math.roundToInt

/**
 * Rows of a list that can be picked up with the mouse and put somewhere else. Press on a row
 * and pull it up or down: it comes off the list and follows the pointer, the rows it passes
 * make way, and near the top or bottom edge the list scrolls along. Let go and it settles into
 * its new place. A press that doesn't move stays a click.
 */
@Stable
class ReorderState internal constructor(internal val list: LazyListState) {
    /** The key of the row in hand, or null. */
    var dragged by mutableStateOf<Any?>(null)
        internal set

    /** Where the row's top was when picked up, in the list's own coordinates, plus how far it's been pulled. */
    internal var grabbedTop = 0f
    internal var pulled by mutableFloatStateOf(0f)

    /** The row that was just let go, gliding from where it was dropped into its slot. */
    internal var settlingKey by mutableStateOf<Any?>(null)
    internal val settle = Animatable(0f)

    internal fun info(key: Any?): LazyListItemInfo? = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** How far a row is drawn away from its slot. Read while drawing, so it costs no recomposition. */
    fun offsetOf(key: Any): Float = when (key) {
        dragged -> info(key)?.let { grabbedTop + pulled - it.offset } ?: 0f
        settlingKey -> settle.value
        else -> 0f
    }
}

/**
 * [canMove] says which rows can be picked up (not the header). [onMove] is called with the
 * keys of the row in hand and the row it now covers, each time it passes one; [onDrop] when it's
 * let go. [bottomInset] is the strip at the bottom covered by the floating player: scrolling
 * starts above it.
 */
@Composable
fun rememberReorder(
    list: LazyListState,
    canMove: (Any) -> Boolean,
    onMove: (from: Any, to: Any) -> Unit,
    onDrop: (Any) -> Unit,
    bottomInset: Dp = 0.dp,
): Pair<ReorderState, Modifier> {
    val state = remember(list) { ReorderState(list) }
    val scope = rememberCoroutineScope()
    val canMoveNow by rememberUpdatedState(canMove)
    val onMoveNow by rememberUpdatedState(onMove)
    val onDropNow by rememberUpdatedState(onDrop)
    val inset = with(LocalDensity.current) { bottomInset.toPx() }
    val edge = with(LocalDensity.current) { 48.dp.toPx() }
    var settling by remember { mutableStateOf<Job?>(null) }

    // Swaps the row in hand with the one under its middle.
    fun follow() {
        val key = state.dragged ?: return
        val held = state.info(key) ?: return
        val middle = (state.grabbedTop + state.pulled + held.size / 2f).roundToInt()
        val target = state.list.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key != key && canMoveNow(it.key) && middle in it.offset until it.offset + it.size
        } ?: return
        // The list holds on to its first visible row; moving that row would drag the scroll with it.
        if (held.index == state.list.firstVisibleItemIndex || target.index == state.list.firstVisibleItemIndex) {
            state.list.requestScrollToItem(state.list.firstVisibleItemIndex, state.list.firstVisibleItemScrollOffset)
        }
        onMoveNow(key, target.key)
    }

    // Near an edge the list scrolls along, faster the further past the edge the row is.
    fun edgeSpeed(): Float {
        val held = state.info(state.dragged) ?: return 0f
        val top = state.grabbedTop + state.pulled
        val bottom = top + held.size
        val end = state.list.layoutInfo.viewportSize.height - inset
        return when {
            top < edge -> -((edge - top) / edge).coerceAtMost(1f) * 18f
            bottom > end - edge -> ((bottom - end + edge) / edge).coerceAtMost(1f) * 18f
            else -> 0f
        }
    }
    // Frames are asked for only while the row is at an edge and the list can still move.
    LaunchedEffect(state.dragged) {
        if (state.dragged == null) return@LaunchedEffect
        snapshotFlow { edgeSpeed() != 0f }.collectLatest { atEdge ->
            while (atEdge) {
                withFrameNanos { }
                val speed = edgeSpeed()
                if (speed == 0f || state.list.dispatchRawDelta(speed) == 0f) break
                follow()
            }
        }
    }

    val modifier = Modifier
        .pointerHoverIcon(if (state.dragged != null) PointerIcon(Cursor(Cursor.MOVE_CURSOR)) else PointerIcon.Default)
        .pointerInput(state) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val row = state.list.layoutInfo.visibleItemsInfo.firstOrNull {
                    down.position.y.toInt() in it.offset until it.offset + it.size
                } ?: return@awaitEachGesture
                if (!canMoveNow(row.key)) return@awaitEachGesture
                // Past the slop the press is a drag; taking the movement cancels the row's click.
                val start = awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    ?: return@awaitEachGesture
                settling?.cancel()
                state.settlingKey = null
                state.grabbedTop = row.offset.toFloat()
                state.pulled = start.position.y - down.position.y
                state.dragged = row.key
                follow()
                try {
                    drag(start.id) { change ->
                        state.pulled += change.positionChange().y
                        change.consume()
                        follow()
                    }
                } finally {
                    val key = row.key
                    val left = state.offsetOf(key)
                    state.dragged = null
                    onDropNow(key)
                    state.settlingKey = key
                    settling = scope.launch {
                        state.settle.snapTo(left)
                        state.settle.animateTo(0f, Motion.smooth())
                        state.settlingKey = null
                    }
                }
            }
        }
    return state to modifier
}
