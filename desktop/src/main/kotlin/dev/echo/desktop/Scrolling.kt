package dev.echo.desktop

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.v2.ScrollbarAdapter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Cursor
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A row you can grab with the mouse and throw, like a list under a finger. The covers inside
 * still play on a click: once the mouse has moved past the touch slop the press stops being a
 * click (the movement is taken here, which cancels the click below), and on release the row
 * coasts on at the speed it was let go with.
 */
@Composable
fun Modifier.dragToScroll(state: ScrollableState): Modifier {
    val scope = rememberCoroutineScope()
    val slop = LocalViewConfiguration.current.touchSlop
    var coasting by remember { mutableStateOf<Job?>(null) }
    var dragging by remember { mutableStateOf(false) }
    return pointerHoverIcon(if (dragging) PointerIcon(Cursor(Cursor.MOVE_CURSOR)) else PointerIcon.Default)
        .pointerInput(state) {
            awaitPointerEventScope {
                while (true) {
                    val press = awaitPointerEvent(PointerEventPass.Main)
                    if (!press.buttons.isPrimaryPressed) continue
                    val down = press.changes.firstOrNull { it.changedToDownIgnoreConsumed() && it.type == PointerType.Mouse } ?: continue
                    // Grabbing a coasting row stops it where it is.
                    coasting?.cancel()
                    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                    var moved = 0f
                    var taken = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val dx = change.positionChange().x
                        if (!taken) {
                            moved += dx
                            if (abs(moved) > slop) {
                                taken = true
                                dragging = true
                                state.dispatchRawDelta(-(moved - slop * kotlin.math.sign(moved)))
                            }
                        } else {
                            state.dispatchRawDelta(-dx)
                        }
                        if (taken) change.consume()
                    }
                    if (taken) {
                        dragging = false
                        val velocity = -tracker.calculateVelocity().x
                        coasting = scope.launch {
                            state.scroll {
                                var last = 0f
                                AnimationState(0f, velocity).animateDecay(exponentialDecay(frictionMultiplier = 1.6f)) {
                                    val wanted = value - last
                                    last = value
                                    // At either end of the row: stop instead of pushing on.
                                    if (abs(scrollBy(wanted) - wanted) > 0.5f) cancelAnimation()
                                }
                            }
                        }
                    }
                }
            }
        }
}

/**
 * A scrollbar as quiet as the rest: a thin capsule of glass at the edge that shows while the page
 * moves or the mouse is near, and fades when it's still. Under the mouse it widens to be easy to
 * grab; it can be dragged, and a click on the track jumps there. Nothing shows when it all fits.
 */
@Composable
fun GlassScrollbar(adapter: ScrollbarAdapter, modifier: Modifier = Modifier, vertical: Boolean = true, tag: String? = null) {
    val density = LocalDensity.current
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    // Only the latest place matters: moves that come faster than the list scrolls are dropped.
    val requests = remember(adapter) { Channel<Double>(Channel.CONFLATED) }
    LaunchedEffect(adapter) { for (offset in requests) adapter.scrollTo(offset) }

    // Shows while the page moves, and for a moment after.
    LaunchedEffect(adapter) {
        var first = true
        snapshotFlow { adapter.scrollOffset }.collect {
            if (first) { first = false; return@collect }
            moving = true
            delay(900)
            moving = false
        }
    }

    val fits = adapter.contentSize <= adapter.viewportSize + 1
    val shown = !fits && (moving || hovered || dragging)
    val alpha by animateFloatAsState(if (shown) 1f else 0f, Motion.smooth(), label = "scrollbar")
    val wide = hovered || dragging
    val thickness by animateDpAsState(if (wide) 8.dp else 4.dp, Motion.quick(), label = "thickness")

    val area = Modifier.hoverable(hoverSource).let { if (tag != null) it.testTag(tag) else it }
    BoxWithConstraints(
        modifier
            .then(if (vertical) Modifier.width(16.dp).fillMaxHeight() else Modifier.height(16.dp).fillMaxWidth())
            .then(area)
            .alpha(alpha),
    ) {
        if (fits) return@BoxWithConstraints
        val track = with(density) { (if (vertical) maxHeight else maxWidth).toPx() }
        val content = adapter.contentSize
        val viewport = adapter.viewportSize
        val range = (content - viewport).coerceAtLeast(1.0)
        val minThumb = with(density) { 36.dp.toPx() }
        val thumb = (track * viewport / content).toFloat().coerceIn(minThumb, track)
        val travel = (track - thumb).coerceAtLeast(1f)
        val at = (adapter.scrollOffset / range * travel).toFloat().coerceIn(0f, travel)

        // Read fresh on every move: the list keeps refining its length as rows get measured, and
        // restarting the gesture on that would drop the grab mid-drag.
        val geometry by rememberUpdatedState(Geometry(at, thumb, travel, range))

        // The whole strip takes the mouse, not the thumb: the thumb moves under the pointer, so
        // measuring the drag against it would feed its own movement back in. Here a press on the
        // thumb keeps the spot it was grabbed at; a press beside it brings the thumb's middle
        // there, and from then on it follows the same way.
        Box(
            Modifier.matchParentSize().pointerInput(adapter, vertical) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    fun along(p: Offset) = if (vertical) p.y else p.x
                    val g = geometry
                    val pressed = along(down.position)
                    val grab = if (pressed >= g.at && pressed <= g.at + g.thumb) pressed - g.at else g.thumb / 2
                    fun follow(p: Float) {
                        val now = geometry
                        val start = (p - grab).coerceIn(0f, now.travel)
                        requests.trySend((start / now.travel * now.range).coerceIn(0.0, now.range))
                    }
                    dragging = true
                    try {
                        follow(pressed)
                        var last = pressed
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            // When the page moves under a still mouse, a move arrives at the same
                            // spot; following it again would chase the list's shifting estimate.
                            val now = along(change.position)
                            if (now != last) {
                                last = now
                                follow(now)
                            }
                        }
                    } finally {
                        dragging = false
                    }
                }
            },
        )
        val thumbLength = with(density) { thumb.toDp() }
        val shape = CircleShape
        Box(
            Modifier
                .align(if (vertical) Alignment.TopCenter else Alignment.CenterStart)
                .offset { if (vertical) IntOffset(0, at.roundToInt()) else IntOffset(at.roundToInt(), 0) }
                .then(if (vertical) Modifier.width(16.dp).height(thumbLength) else Modifier.height(16.dp).width(thumbLength)),
            contentAlignment = Alignment.Center,
        ) {
            val p = Ink.palette
            Box(
                Modifier
                    .then(if (vertical) Modifier.width(thickness).fillMaxHeight() else Modifier.height(thickness).fillMaxWidth())
                    .background(Ink.Text.copy(alpha = if (wide) 0.42f else 0.26f), shape)
                    // The same lit edge as the glass: light on dark, ink on light.
                    .border(0.5.dp, if (p.light) Color.Black.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.18f), shape),
            )
        }
    }
}

private class Geometry(val at: Float, val thumb: Float, val travel: Float, val range: Double)

/** The page's scrollbar, at its right edge, clear of the floating player at the bottom. */
@Composable
fun androidx.compose.foundation.layout.BoxScope.PageScrollbar(adapter: ScrollbarAdapter, bottomInset: androidx.compose.ui.unit.Dp = 0.dp) {
    GlassScrollbar(
        adapter,
        Modifier.align(Alignment.TopEnd).padding(top = 8.dp, bottom = bottomInset + 8.dp, end = 2.dp),
        tag = "scrollbar",
    )
}

/**
 * The mouse wheel glides instead of jumping. Each notch adds to where the list is heading, and
 * the list eases toward it (fast at first, slowing into place, like a browser): quick spins add
 * up into one long glide, and turning the wheel back stops it at once. Touchpads already scroll
 * smoothly and pinch or shift-scroll mean something else, so those are left as they are.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun Modifier.smoothWheel(state: ScrollableState): Modifier {
    val scope = rememberCoroutineScope()
    val notch = with(LocalDensity.current) { WHEEL_NOTCH.toPx() }
    val glide = remember(state) { WheelGlide(state, scope) }
    return onPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Scroll, PointerEventPass.Initial) { event ->
        val change = event.changes.firstOrNull() ?: return@onPointerEvent
        val dy = change.scrollDelta.y
        if (dy == 0f || change.isConsumed) return@onPointerEvent
        if (event.keyboardModifiers.isShiftPressed || event.keyboardModifiers.isCtrlPressed) return@onPointerEvent
        val awt = event.nativeEvent as? java.awt.event.MouseWheelEvent
        // A touchpad sends fractions of a notch, many times a second: it glides by itself.
        if (awt != null && awt.preciseWheelRotation != awt.wheelRotation.toDouble()) return@onPointerEvent
        glide.add(dy * notch)
        change.consume()
    }
}

private class WheelGlide(private val state: ScrollableState, private val scope: kotlinx.coroutines.CoroutineScope) {
    /** How far the list still has to go, in pixels. */
    private var pending = 0f
    private var job: Job? = null

    fun add(delta: Float) {
        // The other way: what was left of the old glide no longer matters.
        if (pending != 0f && kotlin.math.sign(delta) != kotlin.math.sign(pending)) pending = 0f
        pending += delta
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                state.scroll(androidx.compose.foundation.MutatePriority.UserInput) {
                    var last = androidx.compose.runtime.withFrameNanos { it }
                    while (abs(pending) > 0.5f) {
                        val now = androidx.compose.runtime.withFrameNanos { it }
                        val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
                        last = now
                        // Closes this share of the distance each frame: an ease-out of ~1/4 s.
                        var step = pending * (1f - kotlin.math.exp(-dt / GLIDE_SECONDS))
                        if (abs(step) < 0.5f) step = pending
                        val moved = scrollBy(step)
                        pending -= step
                        // At the top or the bottom: stop instead of pressing on.
                        if (abs(moved - step) > 0.5f) pending = 0f
                    }
                }
            } finally {
                pending = 0f
            }
        }
    }
}

/** One notch of the wheel: about three rows of a list. */
private val WHEEL_NOTCH = 120.dp
/** The glide's time constant: 95% of the way in three of these. */
private const val GLIDE_SECONDS = 0.075f
