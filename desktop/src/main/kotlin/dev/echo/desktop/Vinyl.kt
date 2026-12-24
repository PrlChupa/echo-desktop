package dev.echo.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** How the full player looks: the cover as a square, or as a record that spins. */
enum class PlayerStyle { Classic, Vinyl }

/** The look picked for the full player (a setting, saved by Main). */
object PlayerLook {
    var style by mutableStateOf(PlayerStyle.Classic)
}

/** Degrees a second at full speed: slow and calm, clearly turning. */
private const val SPIN_SPEED = 24f
/** How quickly the record gains and loses speed (1/s): it coasts to a stop on pause. */
private const val SPIN_EASE = 2.2f
/** The time arc reaches this far above and below the record's right-hand point. */
internal const val ARC_HALF_DEG = 38f

/**
 * The record as the full player: a big disc in the theme's colours, partly off the left edge, the
 * track's time as an arc around it, grey smoke behind, and the words and the buttons on the right.
 */
@Composable
internal fun VinylPlayer(
    track: Track,
    state: PlayerState,
    player: Player,
    subtitle: String,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onArtist: (() -> Unit)?,
    actions: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().testTag("vinyl")) {
        val turning = state.playing && !state.loading
        val clock = rememberSpin(turning)
        Smoke(track.id, clock::smoke, Modifier.fillMaxSize())
        Scene(Modifier.fillMaxSize())

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val radius = minOf(maxHeight * 0.56f, maxWidth * 0.36f)
            val centerX = radius * 0.32f
            val centerY = maxHeight / 2
            val arcRadius = radius + 28.dp
            val textStart = centerX + arcRadius + 60.dp

            Clearing(centerX, centerY, arcRadius)
            Box(Modifier.width(centerX + radius).fillMaxHeight()) {
                Record(
                    angle = clock::angle,
                    modifier = Modifier
                        .absoluteOffset(centerX - radius, centerY - radius)
                        .oversized(radius * 2)
                        .scrubFocus(overPicture = true),
                )
                ScrubReadout(Modifier.fillMaxSize())
            }
            TimeArc(state, player, centerX, centerY, arcRadius)

            Column(
                Modifier
                    .absoluteOffset(x = textStart)
                    .width(minOf(maxWidth - textStart - 48.dp, 720.dp))
                    .fillMaxHeight()
                    .padding(top = 76.dp, bottom = 36.dp),
            ) {
                // The words below keep 12dp for their highlight: the title starts on the same line.
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NowPlayingText(track, subtitle = subtitle, big = true, onArtist = onArtist, modifier = Modifier.weight(1f))
                    FavoriteButton(isFavorite, onToggleFavorite, size = 44.dp, iconSize = 24.dp)
                }
                Spacer(Modifier.height(16.dp))
                LyricsPanel(track, state, player, Modifier.weight(1f).fillMaxWidth().scrubFocus(overPicture = true))
                Spacer(Modifier.height(20.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Transport(state, player, big = true) }
                Spacer(Modifier.height(16.dp))
                actions()
            }
        }
    }
}

/** A square bigger than the room it's given, laid from its own corner: the record runs off the window's edge. */
internal fun Modifier.oversized(side: Dp): Modifier = layout { measurable, _ ->
    val px = side.roundToPx()
    val placeable = measurable.measure(Constraints.fixed(px, px))
    layout(0, 0) { placeable.place(0, 0) }
}

/** Turns the record and moves the smoke. Read only while drawing, so a frame redraws and nothing recomposes. */
internal class Spin {
    var angle by mutableFloatStateOf(0f)
    /** Seconds of smoke. */
    var smoke by mutableFloatStateOf(0f)
    var speed = 0f

    /** One step of [dt] seconds: the speed eases to where it should be, and the angle follows. */
    fun step(dt: Float, turning: Boolean) {
        val target = if (turning) SPIN_SPEED else 0f
        speed += (target - speed) * (dt * SPIN_EASE).coerceAtMost(1f)
        if (!turning && speed < 0.2f) speed = 0f
        angle = (angle + speed * dt) % 360f
        // The smoke lives with the music: it slows down with the record.
        smoke += dt * speed / SPIN_SPEED
    }
}

/** The clock of the record: runs only while something moves and the window can be seen. */
@Composable
internal fun rememberSpin(turning: Boolean): Spin {
    val spin = remember { Spin() }
    val onScreen = LocalOnScreen.current
    val lite = Graphics.lite
    LaunchedEffect(turning, onScreen, lite) {
        if (!onScreen) return@LaunchedEffect
        var last = 0L
        while (turning || spin.speed > 0f) {
            // Paused under test, like every endless animation; coasting to a stop ends by itself.
            val now = if (turning) androidx.compose.animation.core.withInfiniteAnimationFrameNanos { it } else withFrameNanos { it }
            if (last != 0L) spin.step(((now - last) / 1e9f).coerceIn(0f, 0.25f), turning)
            last = now
            // A slow turn needs no more than 60–75 pictures a second: a fast monitor's other
            // frames would only heat the computer.
            delay(if (lite) SPIN_FRAME_LITE_MS else SPIN_FRAME_MS)
        }
    }
    return spin
}

private const val SPIN_FRAME_LITE_MS = 50L
private const val SPIN_FRAME_MS = 9L

/**
 * Room around the record: the scene fades out before the time arc, so its waves, branches and rays
 * don't run across that line.
 */
@Composable
internal fun Clearing(centerX: Dp, centerY: Dp, arcRadius: Dp, reach: Dp = 136.dp) {
    val color = Ink.Background
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val inner = (arcRadius + 14.dp).toPx()
            val outer = inner + reach.toPx()
            val stops = Array(7) { k ->
                val f = k / 6f
                (inner + (outer - inner) * f) / outer to color.copy(alpha = 1f - f * f * (3 - 2 * f))
            }
            val center = Offset(centerX.toPx(), centerY.toPx())
            val fade = Brush.radialGradient(0f to color, *stops, center = center, radius = outer)
            onDrawBehind { drawCircle(fade, outer, center) }
        },
    )
}

/** The vinyl around the picture: black in the plain themes, in a colour theme a very deep shade of it. */
internal fun vinylOf(palette: Palette): Color = when {
    !palette.colored -> VinylBlack
    palette.light -> lerp(palette.text, Color.Black, 0.62f)
    else -> lerp(palette.background, palette.accent, 0.07f)
}

/**
 * The disc, as on Android: the picture of the theme (RecordArt.kt) pressed into the vinyl, the grooves
 * and the light resting on them. No cover: YouTube's are too small to be shown this big.
 */
@Composable
internal fun Record(angle: () -> Float, modifier: Modifier, shadow: Dp = 48.dp) {
    val palette = Ink.palette
    val mode = recordOf(Ink.mode, Ink.systemLight)
    Box(modifier.shadow(shadow, CircleShape, ambientColor = Color.Black, spotColor = Color.Black).clip(CircleShape).background(vinylOf(palette))) {
        // The picture is painted once; only that bitmap is turned, whatever the drawing costs.
        Box(
            Modifier.fillMaxSize().graphicsLayer { rotationZ = angle() }.drawWithCache {
                val side = (size.minDimension * PICTURE).roundToInt().coerceIn(1, MAX_PICTURE)
                val picture = ImageBitmap(side, side)
                CanvasDrawScope().draw(this, layoutDirection, androidx.compose.ui.graphics.Canvas(picture), Size(side.toFloat(), side.toFloat())) {
                    clipPath(Path().apply { addOval(Rect(Offset.Zero, size)) }) { recordArt(mode, side / 2f) }
                }
                // Finished: Skia then draws from these pixels and doesn't make a copy of them first.
                picture.asSkiaBitmap().setImmutable()
                val shown = (size.minDimension * PICTURE).roundToInt()
                val at = IntOffset(((size.width - shown) / 2).roundToInt(), ((size.height - shown) / 2).roundToInt())
                onDrawBehind { drawImage(picture, dstOffset = at, dstSize = IntSize(shown, shown), filterQuality = FilterQuality.Medium) }
            },
        )
        // What doesn't turn: the grooves look the same all around, and light stays where the lamp is.
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val r = size.minDimension / 2
                val middle = size.center
                val edge = r * PICTURE
                // The phone's lines at the phone's size of a record, and as much larger as this one is.
                val line = (r / PHONE_RADIUS).coerceAtLeast(0.5.dp.toPx())
                fun light(alpha: Float) = Color.White.copy(alpha = alpha)
                val sheen = Brush.sweepGradient(
                    0f to light(0.08f), 0.05f to light(0.03f), 0.13f to light(0f), 0.40f to light(0f), 0.47f to light(0.08f),
                    0.53f to light(0.08f), 0.60f to light(0f), 0.80f to light(0f), 0.90f to light(0.15f), 1f to light(0.08f),
                    center = middle,
                )
                onDrawBehind {
                    // Faint over the picture, clear on the bare vinyl.
                    var at = edge * 0.10f
                    while (at < edge) {
                        drawCircle(Color.Black.copy(alpha = 0.055f), at, style = Stroke(line))
                        at += 3 * line
                    }
                    while (at < r - 2 * line) {
                        drawCircle(Color.Black.copy(alpha = 0.45f), at, style = Stroke(line))
                        at += 2.5f * line
                    }
                    drawCircle(sheen)
                    drawCircle(Color.Black.copy(alpha = 0.45f), edge, style = Stroke(1.5f * line))
                    drawCircle(light(0.14f), r - line / 2, style = Stroke(line))
                    // The spindle.
                    drawCircle(VinylBlack, 6 * line)
                    drawCircle(Color(0xFFD8D8DC), 3.5f * line)
                }
            },
        )
    }
}

/** The picture's part of the record; the rest is the rim. */
private const val PICTURE = 0.87f
/** Larger than this a bitmap gains nothing but memory. */
private const val MAX_PICTURE = 1800
/** The radius of the record on a phone, in its dp: line widths are counted from it. */
private const val PHONE_RADIUS = 200f
private val VinylBlack = Color(0xFF0B0B0D)

/** 0..1 along the arc for an angle in degrees (0: straight right, positive: down); the track starts at the bottom. */
internal fun arcProgress(degrees: Float): Float = ((ARC_HALF_DEG - degrees) / (2 * ARC_HALF_DEG)).coerceIn(0f, 1f)

/** The angle of [progress] along the arc: [arcProgress] the other way. */
internal fun arcDegrees(progress: Float): Float = ARC_HALF_DEG - progress.coerceIn(0f, 1f) * 2 * ARC_HALF_DEG

/**
 * The track's time around the record: from the bottom up, with a knob that is dragged along it.
 * Dragging and the wheel work as on the straight bar (see [TimeScrubber]).
 */
@Composable
private fun TimeArc(state: PlayerState, player: Player, centerX: Dp, centerY: Dp, radius: Dp) {
    val length = state.lengthMs.coerceAtLeast(1)
    val seek = rememberSeekPreview(state)
    var held by remember { mutableStateOf(false) }
    var near by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(state)
    val knob by animateFloatAsState(if (held) 11f else if (near) 9f else 6.5f, Motion.quick(), label = "knob")
    val thickness by animateFloatAsState(if (held || near) 5f else 3.5f, Motion.quick(), label = "arc")
    val shown = seek.preview ?: (state.positionMs.toFloat() / length).coerceIn(0f, 1f)
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(centerX, centerY, radius) {
                val center = Offset(centerX.toPx(), centerY.toPx())
                fun degrees(p: Offset) = (atan2(p.y - center.y, p.x - center.x) * 180f / PI.toFloat())
                fun onArc(p: Offset) =
                    abs(hypot(p.x - center.x, p.y - center.y) - radius.toPx()) < 22.dp.toPx() &&
                        abs(degrees(p)) < ARC_HALF_DEG + 4f
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!onArc(down.position) || current.lengthMs <= 0) return@awaitEachGesture
                    down.consume()
                    held = true
                    var at = arcProgress(degrees(down.position))
                    seek.show(at)
                    val finished = drag(down.id) { change ->
                        change.consume()
                        at = arcProgress(degrees(change.position))
                        seek.show(at)
                    }
                    if (finished) player.seek((at * current.lengthMs).toLong())
                    seek.show(null)
                    held = false
                }
            }
            .pointerInput(centerX, centerY, radius) {
                val center = Offset(centerX.toPx(), centerY.toPx())
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val p = event.changes.firstOrNull()?.position ?: continue
                        val d = hypot(p.x - center.x, p.y - center.y)
                        when (event.type) {
                            PointerEventType.Move, PointerEventType.Enter ->
                                near = abs(d - radius.toPx()) < 22.dp.toPx() &&
                                    abs(atan2(p.y - center.y, p.x - center.x) * 180f / PI.toFloat()) < ARC_HALF_DEG + 4f
                            PointerEventType.Exit -> near = false
                            // Over the record or its arc, not over the words beside it.
                            PointerEventType.Scroll -> if (d < radius.toPx() + 24.dp.toPx()) {
                                val dy = event.changes.first().scrollDelta.y
                                if (dy != 0f) {
                                    seek.wheel(player, dy)
                                    event.changes.forEach { it.consume() }
                                }
                            }
                        }
                    }
                }
            }
            .testTag("time-arc"),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = radius.toPx()
            val center = Offset(centerX.toPx(), centerY.toPx())
            val topLeft = Offset(center.x - r, center.y - r)
            val box = Size(r * 2, r * 2)
            val stroke = Stroke(thickness.dp.toPx(), cap = StrokeCap.Round)
            drawArc(Ink.Text.copy(alpha = 0.2f), -ARC_HALF_DEG, 2 * ARC_HALF_DEG, false, topLeft, box, style = stroke)
            drawArc(Ink.Accent, ARC_HALF_DEG, -shown * 2 * ARC_HALF_DEG, false, topLeft, box, style = stroke)
            val a = arcDegrees(shown) * PI.toFloat() / 180f
            drawCircle(Ink.Accent, knob.dp.toPx(), Offset(center.x + r * cos(a), center.y + r * sin(a)))
        }
        val end = ARC_HALF_DEG * PI.toFloat() / 180f
        val x = centerX + radius * cos(end) - 12.dp
        val style = MaterialTheme.typography.labelMedium.merge(Figures)
        Text(
            formatTime((seek.preview?.let { (it * length).toLong() } ?: state.positionMs) / 1000),
            style = style, color = Ink.Muted,
            modifier = Modifier.absoluteOffset(x, centerY + radius * sin(end) + 14.dp),
        )
        Text(
            formatTime(state.lengthMs / 1000),
            style = style, color = Ink.Muted,
            modifier = Modifier.absoluteOffset(x, centerY - radius * sin(end) - 30.dp),
        )
    }
}

/**
 * Grey smoke: one picture of it, made once, drawn twice, each copy drifting its own way, so the
 * whole keeps changing without a shader running. Cheap enough for light graphics too. Every track
 * starts from its own place in it.
 */
@Composable
internal fun Smoke(seed: String, seconds: () -> Float, modifier: Modifier) {
    val picture by produceState(SmokeTexture.ready) {
        if (value == null) value = withContext(Dispatchers.Default) { SmokeTexture.get() }
    }
    val image = picture
    val appear by animateFloatAsState(if (image != null) 1f else 0f, Motion.smooth(), label = "smoke")
    val start = remember(seed) { abs(seed.hashCode() % 1000).toFloat() }
    val light = Ink.palette.light
    // White smoke on black; on the light theme the same smoke as shade; in a colour theme its own.
    val palette = Ink.palette
    val shade = remember(palette) {
        if (palette.colored) androidx.compose.ui.graphics.ColorFilter.tint(palette.accent) else if (light) SmokeShade else null
    }
    // Thinner when a living scene shares the place: stars shouldn't drown in it.
    val thick by animateFloatAsState(if (Scenery.shows()) 0.5f else 1f, Motion.smooth(), label = "smokeOverScene")
    Canvas(modifier) {
        drawRect(Ink.Background)
        if (image == null) return@Canvas
        val t = seconds() + start
        fun layer(scale: Float, mirrored: Boolean, dx: Float, dy: Float, turn: Float, alpha: Float) {
            // Always bigger than the window, whatever its shape, with room to drift.
            val fit = maxOf(size.width / image.width, size.height / image.height) * scale
            withTransform({
                translate(size.width / 2 + dx * size.width, size.height / 2 + dy * size.height)
                rotate(turn, Offset.Zero)
                scale(if (mirrored) -fit else fit, fit, Offset.Zero)
                translate(-image.width / 2f, -image.height / 2f)
            }) {
                drawImage(
                    image,
                    dstSize = IntSize(image.width, image.height),
                    alpha = alpha * appear * thick,
                    colorFilter = shade,
                    filterQuality = FilterQuality.Low,
                )
            }
        }
        layer(1.55f, false, 0.10f * sin(t / 17f), 0.08f * cos(t / 23f), 6f * sin(t / 41f), if (light) 0.16f else 0.30f)
        layer(1.8f, true, 0.12f * cos(t / 19f), 0.09f * sin(t / 13f), -8f * sin(t / 31f), if (light) 0.12f else 0.22f)
    }
}

private val SmokeShade by lazy { androidx.compose.ui.graphics.ColorFilter.tint(Color(0xFF1D1D1F)) }

/** The picture of smoke: noise folded into itself, white with the smoke in its transparency. */
internal object SmokeTexture {
    const val WIDTH = 480
    const val HEIGHT = 300

    @Volatile var ready: ImageBitmap? = null
        private set

    fun get(): ImageBitmap = ready ?: synchronized(this) {
        ready ?: draw().toComposeImageBitmap().also { ready = it }
    }

    internal fun draw(): BufferedImage {
        val image = BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val row = IntArray(WIDTH)
        for (y in 0 until HEIGHT) {
            for (x in 0 until WIDTH) {
                val a = (density(x / 110f, y / 110f) * 255).toInt().coerceIn(0, 255)
                row[x] = (a shl 24) or 0xFFFFFF
            }
            image.setRGB(0, y, WIDTH, 1, row, 0, WIDTH)
        }
        return image
    }

    /** 0..1, how thick the smoke is there: noise whose own coordinates are bent by noise, twice. */
    internal fun density(x: Float, y: Float): Float {
        val qx = fbm(x, y)
        val qy = fbm(x + 5.2f, y + 1.3f)
        val rx = fbm(x + 3.2f * qx + 1.7f, y + 3.2f * qy + 9.2f)
        val ry = fbm(x + 3.2f * qx + 8.3f, y + 3.2f * qy + 2.8f)
        val v = fbm(x + 3.4f * rx, y + 3.4f * ry)
        val s = ((v - 0.28f) / 0.5f).coerceIn(0f, 1f)
        return s * s * (3 - 2 * s)
    }

    private fun fbm(x: Float, y: Float): Float {
        var sum = 0f
        var amp = 0.5f
        var px = x
        var py = y
        repeat(4) {
            sum += amp * noise(px, py)
            px = px * 2.03f + 17.1f
            py = py * 2.01f + 4.7f
            amp *= 0.5f
        }
        return sum / 0.9375f
    }

    private fun noise(x: Float, y: Float): Float {
        val ix = floor(x).toInt()
        val iy = floor(y).toInt()
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3 - 2 * fx)
        val uy = fy * fy * (3 - 2 * fy)
        val a = hash(ix, iy)
        val b = hash(ix + 1, iy)
        val c = hash(ix, iy + 1)
        val d = hash(ix + 1, iy + 1)
        return (a + (b - a) * ux) * (1 - uy) + (c + (d - c) * ux) * uy
    }

    private fun hash(x: Int, y: Int): Float {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65535f
    }
}
