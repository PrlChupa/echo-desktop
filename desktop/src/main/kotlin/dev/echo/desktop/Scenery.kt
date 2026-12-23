package dev.echo.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposePaint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.VertexMode
import androidx.compose.ui.graphics.Vertices
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * The living backgrounds of the colour themes: fireflies in the forest, stars at night, petals for
 * sakura. All of them share one clock, so the page and the player show the same moment.
 */
object Scenery {
    /** Chosen in settings. */
    var on by mutableStateOf(false)

    /** Seconds the scenes have lived. Read only while drawing: a frame redraws and nothing recomposes. */
    internal var seconds by mutableFloatStateOf(START)

    /** Whether [mode] has a scene to show now. Your own picture wins over it. */
    fun shows(mode: ThemeMode = Ink.mode): Boolean = on && mode >= ThemeMode.Forest && !BackdropImage.showing

    /** Far enough in that nothing is just being born on the first frame. */
    private const val START = 40f
}

/**
 * Moves the scenes, about 30 pictures a second (15 on light graphics): everything in them is slow.
 * Rests while the window is hidden or another one is being used: a frame of it redraws the window.
 */
@Composable
internal fun SceneClock() {
    val run = Scenery.shows() && LocalOnScreen.current && LocalWindowInfo.current.isWindowFocused
    val gap = if (Graphics.lite) SCENE_GAP_LITE_MS else SCENE_GAP_MS
    LaunchedEffect(run, gap) {
        if (!run) return@LaunchedEffect
        var last = 0L
        while (true) {
            // Paused under test, like every endless animation.
            val now = withInfiniteAnimationFrameNanos { it }
            if (last != 0L) Scenery.seconds += ((now - last) / 1e9f).coerceIn(0f, 0.1f)
            last = now
            delay(gap)
        }
    }
}

private const val SCENE_GAP_MS = 24L
private const val SCENE_GAP_LITE_MS = 58L

/** The scene of the current theme, filling its place; nothing for the plain themes or when turned off. */
@Composable
internal fun Scene(modifier: Modifier = Modifier) {
    Crossfade(Ink.mode.takeIf { Scenery.shows(it) }, modifier, tween(600), label = "scene") { mode ->
        if (mode != null) {
            val palette = Ink.paletteOf(mode)
            val petal = remember { Path() }
            val shape = remember { Path() }
            Canvas(Modifier.fillMaxSize().clipToBounds().testTag("scene")) {
                val t = Scenery.seconds
                when (mode) {
                    ThemeMode.Forest -> forest(palette, t, shape)
                    ThemeMode.Night -> night(palette, t)
                    ThemeMode.Aurora -> aurora(palette, t)
                    ThemeMode.Ember -> ember(palette, t)
                    ThemeMode.Ocean -> ocean(palette, t, shape)
                    ThemeMode.Latte -> latte(palette, t)
                    ThemeMode.Sakura -> sakura(palette, t, petal)
                    else -> Unit
                }
            }
        }
    }
}

// ---- What the scenes are made of ----

/** One of many: where it is and how it differs from the others, 0..1 each. */
private class Mote(random: Random) {
    val x = random.nextFloat()
    val y = random.nextFloat()
    val size = random.nextFloat()
    val pace = random.nextFloat()
    val phase = random.nextFloat()
}

private fun motes(count: Int, seed: Int): List<Mote> = Random(seed).let { r -> List(count) { Mote(r) } }

private const val TAU = (2 * PI).toFloat()

/** The fraction part, for something that starts over. */
private fun wrap(v: Float): Float = v - kotlin.math.floor(v)

/** 0 at both ends of a life, 1 in the middle of it: appears and goes without a jump. */
internal fun breath(life: Float, edge: Float = 0.2f): Float {
    val v = (minOf(life, 1f - life) / edge).coerceIn(0f, 1f)
    return v * v * (3 - 2 * v)
}

/** A soft light around a point. */
private fun DrawScope.glow(color: Color, center: Offset, radius: Float, alpha: Float) {
    if (alpha <= 0.004f || radius <= 0f) return
    val light = Brush.radialGradient(
        0f to color.copy(alpha = alpha),
        0.35f to color.copy(alpha = alpha * 0.42f),
        0.7f to color.copy(alpha = alpha * 0.1f),
        1f to color.copy(alpha = 0f),
        center = center,
        radius = radius,
    )
    light.applyTo(size, GlowPaint, 1f)
    drawIntoCanvas { it.drawCircle(center, radius, GlowPaint) }
}

/** Dithered: a wide faint light would show as rings otherwise. */
private val GlowPaint by lazy { org.jetbrains.skia.Paint().apply { isDither = true }.asComposePaint() }

private val MeshPaint by lazy { org.jetbrains.skia.Paint().apply { isDither = true }.asComposePaint().apply { color = Color.White } }

/**
 * A cloth of [cols] by [rows] points, each with its own colour, smooth in between: light that bends
 * can't be made of straight gradients.
 */
private fun DrawScope.mesh(cols: Int, rows: Int, point: (col: Int, row: Int) -> Offset, color: (col: Int, row: Int) -> Color) {
    val points = ArrayList<Offset>(cols * rows)
    val colors = ArrayList<Color>(cols * rows)
    for (r in 0 until rows) for (c in 0 until cols) {
        points += point(c, r)
        colors += color(c, r)
    }
    val indices = MeshIndices.of(cols, rows)
    drawIntoCanvas { it.drawVertices(Vertices(VertexMode.Triangles, points, points, colors, indices), BlendMode.Modulate, MeshPaint) }
}

private object MeshIndices {
    private val made = HashMap<Pair<Int, Int>, List<Int>>()

    fun of(cols: Int, rows: Int): List<Int> = made.getOrPut(cols to rows) {
        buildList {
            for (r in 0 until rows - 1) for (c in 0 until cols - 1) {
                val a = r * cols + c
                addAll(listOf(a, a + 1, a + cols, a + 1, a + cols + 1, a + cols))
            }
        }
    }
}

// ---- The scenes ----

private val Fireflies = motes(34, 11)

private val Pines = listOf(motes(46, 21), motes(34, 22))

/** Two rows of pines in the dusk and fireflies wandering between them. */
private fun DrawScope.forest(p: Palette, t: Float, path: Path) {
    glow(p.accent, Offset(size.width * 0.72f, size.height * 1.05f), size.width * 0.62f, 0.13f)
    Pines.forEachIndexed { row, trees ->
        path.rewind()
        val floor = size.height
        trees.forEachIndexed { i, tree ->
            val x = (i + 0.5f + (tree.x - 0.5f) * 0.9f) / trees.size * size.width
            val h = size.height * (if (row == 0) 0.30f else 0.19f) * (0.62f + 0.6f * tree.size)
            val w = h * 0.2f
            // The tops give way to the wind a little, the trunks don't.
            val lean = h * 0.012f * sin(t * 0.55f + tree.phase * 1.6f + x / size.width * 5f)
            path.moveTo(x + lean, floor - h)
            for (step in 1..4) {
                val down = step / 4f
                path.lineTo(x + w * down + lean * (1 - down), floor - h * (1 - down))
                if (step < 4) path.lineTo(x + w * down * 0.55f + lean * (1 - down), floor - h * (1 - down) - h * 0.01f)
            }
            path.lineTo(x - w, floor)
            for (step in 3 downTo 1) {
                val down = step / 4f
                path.lineTo(x - w * down * 0.55f + lean * (1 - down), floor - h * (1 - down) - h * 0.01f)
                path.lineTo(x - w * down + lean * (1 - down), floor - h * (1 - down))
            }
            path.close()
        }
        drawPath(path, if (row == 0) lerp(p.background, p.accent, 0.075f) else lerp(p.background, Color.Black, 0.35f))
    }
    for (f in Fireflies) {
        val a = t * (0.10f + 0.12f * f.pace) + f.phase * TAU
        val x = (f.x + 0.055f * sin(a) + 0.03f * sin(a * 2.3f + f.y * 9f)) * size.width
        val y = (0.12f + 0.84f * f.y.pow(0.7f) + 0.05f * cos(a * 1.3f) + 0.02f * sin(a * 3.1f)) * size.height
        // Lights up, holds, goes dark for a while.
        val lit = ((sin(t * (0.55f + 0.5f * f.pace) + f.phase * 40f) + 0.35f) / 1.35f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val r = (1.3f + 1.3f * f.size) * density
        glow(p.accent, Offset(x, y), r * 11f, 0.34f * lit)
        drawCircle(lerp(p.accent, Color.White, 0.45f).copy(alpha = 0.85f * lit), r, Offset(x, y))
    }
}

private val Stars = motes(190, 31)

/** Stars that twinkle in place, and now and then one that falls. */
private fun DrawScope.night(p: Palette, t: Float) {
    glow(p.accent, Offset(size.width * 0.82f, size.height * 0.02f), size.width * 0.55f, 0.12f)
    glow(Color(0xFF7A5CFF), Offset(size.width * 0.12f, size.height * 0.9f), size.width * 0.5f, 0.09f)
    for (s in Stars) {
        // The whole sky moves, too slowly to notice.
        val x = wrap(s.x + t * 0.0006f) * size.width
        val y = s.y * size.height
        val big = s.size.pow(6)
        val twinkle = 0.62f + 0.38f * sin(t * (0.5f + 1.5f * s.pace) + s.phase * TAU)
        val r = (0.55f + 0.5f * s.size + 0.8f * big) * density
        val a = (0.22f + 0.6f * s.size * s.size) * twinkle
        if (big > 0.45f) glow(p.accent, Offset(x, y), r * 8f, 0.32f * twinkle)
        drawCircle(p.text.copy(alpha = a), r, Offset(x, y))
    }
    // A falling star every STAR_FALL seconds, each time from another place.
    val turn = kotlin.math.floor(t / STAR_FALL)
    val since = t - turn * STAR_FALL
    if (since < STAR_FLIGHT) {
        val from = Random(turn.toInt())
        val k = since / STAR_FLIGHT
        val start = Offset((0.15f + 0.6f * from.nextFloat()) * size.width, (0.04f + 0.3f * from.nextFloat()) * size.height)
        val way = Offset(size.width * 0.26f, size.width * 0.11f)
        val head = start + way * k
        val tail = start + way * (k - 0.32f).coerceAtLeast(0f)
        val alpha = breath(k, 0.35f) * 0.85f
        drawLine(
            Brush.linearGradient(listOf(p.text.copy(alpha = 0f), p.text.copy(alpha = alpha)), tail, head),
            tail, head, 1.6f * density, StrokeCap.Round,
        )
    }
}

private const val STAR_FALL = 11f
private const val STAR_FLIGHT = 1.1f

/** Curtains of light over the upper half of the sky, folding and fading along their length. */
private fun DrawScope.aurora(p: Palette, t: Float) {
    for (s in Stars) {
        if (s.pace > 0.45f) continue
        val a = (0.12f + 0.35f * s.size * s.size) * (0.7f + 0.3f * sin(t * (0.4f + s.pace) + s.phase * TAU))
        drawCircle(p.text.copy(alpha = a), (0.5f + 0.5f * s.size) * density, Offset(s.x * size.width, s.y * size.height))
    }
    curtain(t, Color(0xFF7C6BFF), base = 0.44f, height = 0.46f, seed = 4.1f, strength = 0.24f)
    curtain(t, Color(0xFF37C9D8), base = 0.60f, height = 0.50f, seed = 1.7f, strength = 0.22f)
    curtain(t, p.accent, base = 0.52f, height = 0.44f, seed = 0f, strength = 0.32f)
}

private fun DrawScope.curtain(t: Float, color: Color, base: Float, height: Float, seed: Float, strength: Float) {
    val cols = 84
    // Where the light is between the hem and the top: a quick edge below, a long fade above.
    val shape = CurtainShape
    mesh(cols, shape.size, { c, r ->
        val u = c / (cols - 1f)
        val fold = 0.055f * sin(u * 5.2f + t * 0.16f + seed) + 0.03f * sin(u * 11f - t * 0.23f + seed * 2) + 0.012f * sin(u * 27f + t * 0.4f)
        val tall = height * (0.8f + 0.2f * sin(u * 7f - t * 0.13f + seed))
        // Folds lean, so the rays aren't all upright.
        val lean = 0.02f * sin(u * 6f + t * 0.11f + seed) * shape[r].first
        Offset((u + lean) * size.width * 1.04f - size.width * 0.02f, (base + fold - tall * shape[r].first) * size.height)
    }) { c, r ->
        val u = c / (cols - 1f)
        val rays = 0.62f + 0.2f * sin(u * 43f + t * 0.5f + seed) + 0.18f * sin(u * 71f - t * 0.37f + seed)
        val patch = (0.55f + 0.45f * sin(u * 4.3f - t * 0.12f + seed * 3)).coerceAtLeast(0f)
        color.copy(alpha = (strength * shape[r].second * rays * patch).coerceIn(0f, 1f))
    }
}

/** Height along the curtain, and how bright it is there. */
private val CurtainShape = listOf(0f to 0f, 0.05f to 0.55f, 0.12f to 1f, 0.3f to 0.62f, 0.6f to 0.22f, 1f to 0f)

private val Sparks = motes(54, 41)

/** The glow of a fire below the window and the sparks it gives off. */
private fun DrawScope.ember(p: Palette, t: Float) {
    val fire = 0.9f + 0.06f * sin(t * 1.1f) + 0.04f * sin(t * 2.7f + 1f)
    glow(Color(0xFFFF7A2E), Offset(size.width * 0.5f, size.height * 1.12f), size.width * 0.66f, 0.26f * fire)
    glow(p.accent, Offset(size.width * 0.2f, size.height * 1.1f), size.width * 0.4f, 0.12f * fire)
    for (s in Sparks) {
        val turns = t * (0.045f + 0.06f * s.pace) + s.phase
        val life = wrap(turns)
        // A new place every time it's born.
        val x0 = wrap(s.x + kotlin.math.floor(turns) * 0.381f)
        val x = (x0 + 0.03f * sin(t * (0.5f + s.pace) + s.y * TAU) * (0.3f + life)) * size.width
        val y = (1.03f - life * (0.55f + 0.5f * s.y)) * size.height
        val a = breath(life, 0.25f) * (1f - 0.6f * life) * (0.75f + 0.25f * sin(t * 5f * (0.6f + s.pace) + s.phase * 30f))
        val r = (0.8f + 1.3f * s.size * s.size) * density * (1f - 0.45f * life)
        glow(Color(0xFFFF8A3C), Offset(x, y), r * 8f, 0.34f * a)
        drawCircle(lerp(Color(0xFFFFD9A0), Color(0xFFFF7A2E), life).copy(alpha = 0.95f * a), r, Offset(x, y))
    }
}

/** Swells crossing each other at their own pace, paler the farther they are. */
private fun DrawScope.ocean(p: Palette, t: Float, path: Path) {
    glow(Color.White, Offset(size.width * 0.75f, 0f), size.width * 0.5f, 0.8f)
    for (i in 0 until 5) {
        val top = 0.50f + 0.095f * i
        val dir = if (i % 2 == 0) 1f else -1f
        path.rewind()
        path.moveTo(0f, size.height)
        for (c in 0..SWELL) {
            val u = c / SWELL.toFloat()
            path.lineTo(u * size.width, (top + swell(u, t * dir, i)) * size.height)
        }
        path.lineTo(size.width, size.height)
        path.close()
        // Solid tones, not veils over veils: those add up to stripes. None is dark enough to
        // trouble the grey text.
        drawPath(path, lerp(p.background, OceanDeep, 0.34f + 0.165f * i))
    }
}

private val OceanDeep = Color(0xFFC6E8FA)
private const val SWELL = 72

private fun swell(u: Float, t: Float, i: Int): Float =
    0.021f * sin(u * (5f + i * 0.9f) + t * (0.34f + 0.05f * i) + i * 1.9f) + 0.009f * sin(u * (12f - i) - t * 0.52f + i)

private val Wisps = motes(7, 51)

/** Steam rising from a cup somewhere below: ribbons that curl and thin out. */
private fun DrawScope.latte(p: Palette, t: Float) {
    glow(Color(0xFFD9A26B), Offset(size.width * 0.5f, size.height * 1.1f), size.width * 0.6f, 0.30f)
    glow(Color.White, Offset(size.width * 0.3f, size.height * 0.1f), size.width * 0.5f, 0.45f)
    val rows = 36
    Wisps.forEachIndexed { i, w ->
        val x0 = (i + 0.5f + (w.x - 0.5f) * 0.6f) / Wisps.size
        val tall = 0.75f + 0.35f * w.size
        val wide = 0.035f + 0.03f * w.pace
        mesh(5, rows, { c, r ->
            val v = r / (rows - 1f)
            val up = v * tall
            // The curl travels up with the steam and grows as it goes.
            val curl = (0.012f + 0.06f * v) * sin(v * 6.5f - t * (0.42f + 0.2f * w.pace) + w.phase * TAU) +
                0.025f * v * sin(v * 13f - t * 0.6f + w.y * TAU)
            val half = wide * (0.35f + 1.2f * v) * (1f + 0.45f * sin(v * 8f - t * 0.5f + w.phase * 9f))
            Offset((x0 + curl + (c / 4f - 0.5f) * 2 * half) * size.width, (1.04f - up) * size.height)
        }) { c, r ->
            val v = r / (rows - 1f)
            val side = SteamEdge[c]
            val puff = 0.65f + 0.35f * sin(v * 9f - t * 0.7f + w.y * TAU)
            p.accent.copy(alpha = 0.155f * side * puff * breath(v, 0.4f))
        }
    }
}

private val SteamEdge = floatArrayOf(0f, 0.55f, 1f, 0.55f, 0f)

private val Petals = motes(38, 61)

/** Petals coming down, swaying and turning over as they fall. */
private fun DrawScope.sakura(p: Palette, t: Float, petal: Path) {
    glow(Color(0xFFFF9DBB), Offset(size.width * 0.88f, 0f), size.width * 0.55f, 0.28f)
    glow(Color(0xFFFFC2D4), Offset(size.width * 0.1f, size.height), size.width * 0.5f, 0.30f)
    // One petal of unit length, with the notch at its tip.
    petal.rewind()
    petal.moveTo(0f, 0.5f)
    petal.cubicTo(-0.42f, 0.22f, -0.40f, -0.34f, -0.13f, -0.5f)
    petal.lineTo(0f, -0.38f)
    petal.lineTo(0.13f, -0.5f)
    petal.cubicTo(0.40f, -0.34f, 0.42f, 0.22f, 0f, 0.5f)
    petal.close()
    for (s in Petals) {
        val turns = t * (0.028f + 0.03f * s.pace) * (0.7f + 0.6f * s.size) + s.phase
        val life = wrap(turns)
        val x0 = wrap(s.x + kotlin.math.floor(turns) * 0.381f)
        val sway = sin(t * (0.5f + 0.4f * s.pace) + s.y * TAU)
        // The wind carries them to the left; the near ones are bigger, faster and paler at the edge.
        val x = (x0 * 1.25f - 0.16f * life + 0.022f * sway) * size.width
        val y = (life * 1.12f - 0.06f) * size.height
        val side = (11f + 17f * s.size * s.size) * density
        val over = cos(t * (0.7f + 0.7f * s.pace) + s.phase * TAU)
        withTransform({
            translate(x, y)
            rotate(s.y * 360f + t * (10f + 18f * s.pace) + 22f * sway, Offset.Zero)
            // Turning over: narrow, but never a line.
            scale(side * (0.28f + 0.72f * kotlin.math.abs(over)), side, Offset.Zero)
        }) {
            drawPath(petal, lerp(Color(0xFFFF9FBC), Color(0xFFF27DA2), (1 - over) / 2).copy(alpha = 0.34f + 0.3f * s.size))
        }
    }
}
