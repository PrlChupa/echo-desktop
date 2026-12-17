package dev.echo.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dev.echo.player.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The cover's color, brought down to a calm tone behind the player and, barely, behind the app.
 * Echo is black and white: the color is only ever a background wash, never on text or controls,
 * and a grey cover leaves everything as it was.
 */
object CoverTint {
    /** Whether the background takes the cover's color at all (a setting). */
    var on by mutableStateOf(true)

    /** Hue buckets of [HUE_STEP] degrees. */
    private const val HUE_STEP = 15
    private const val BUCKETS = 360 / HUE_STEP

    /** Below this chroma (0..1) a pixel counts as grey. */
    private const val MIN_CHROMA = 0.16f
    /** Darker than this (max channel, 0..1) it's black whatever the hue. */
    private const val MIN_VALUE = 0.14f
    /** The share of colorful pixels a cover needs before it counts as colored. */
    private const val MIN_SHARE = 0.05f

    /** Relative luminance of the tone: dark enough under white text, pale enough under dark text. */
    internal const val DARK_LUMINANCE = 0.022f
    internal const val LIGHT_LUMINANCE = 0.89f

    /**
     * The cover's leading color, as 0xRRGGBB, from its pixels (ARGB); null when it's grey, black,
     * white or too little of it is colored. Hues are weighed by how colorful each pixel is,
     * so a small vivid patch can win over a large dull one, but not over a large vivid one.
     */
    fun dominant(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null
        val weight = FloatArray(BUCKETS)
        val red = FloatArray(BUCKETS)
        val green = FloatArray(BUCKETS)
        val blue = FloatArray(BUCKETS)
        var counted = 0
        var colorful = 0
        for (p in pixels) {
            if ((p ushr 24) < 128) continue
            counted++
            val r = (p shr 16 and 0xFF) / 255f
            val g = (p shr 8 and 0xFF) / 255f
            val b = (p and 0xFF) / 255f
            val hi = max(r, max(g, b))
            val chroma = hi - min(r, min(g, b))
            if (chroma < MIN_CHROMA || hi < MIN_VALUE) continue
            colorful++
            val bucket = (hueOf(r, g, b, hi, chroma) / HUE_STEP).toInt().coerceIn(0, BUCKETS - 1)
            val w = chroma * chroma
            weight[bucket] += w
            red[bucket] += r * w
            green[bucket] += g * w
            blue[bucket] += b * w
        }
        if (counted == 0 || colorful < counted * MIN_SHARE) return null
        // A hue that falls across two buckets still wins: score each with its neighbours.
        var best = -1
        var bestScore = 0f
        for (i in 0 until BUCKETS) {
            val score = weight[i] + 0.5f * (weight[(i + 1) % BUCKETS] + weight[(i + BUCKETS - 1) % BUCKETS])
            if (score > bestScore) {
                bestScore = score
                best = i
            }
        }
        if (best < 0) return null
        var w = 0f
        var r = 0f
        var g = 0f
        var b = 0f
        for (d in -1..1) {
            val i = (best + d + BUCKETS) % BUCKETS
            w += weight[i]; r += red[i]; g += green[i]; b += blue[i]
        }
        if (w <= 0f) return null
        fun channel(v: Float) = (v / w * 255f).toInt().coerceIn(0, 255)
        return (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    /**
     * [rgb] (0xRRGGBB) as a background tone: its hue, a moderate saturation, and a fixed
     * luminance, deep on [light] = false and pastel on true, so contrast with the theme's text
     * is the same for every hue.
     */
    fun tone(rgb: Int, light: Boolean): Color {
        val r = (rgb shr 16 and 0xFF) / 255f
        val g = (rgb shr 8 and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val chroma = hi - lo
        val hue = hueOf(r, g, b, hi, chroma)
        val l0 = (hi + lo) / 2f
        val s0 = if (chroma == 0f) 0f else chroma / (1f - abs(2f * l0 - 1f)).coerceAtLeast(1e-4f)
        val s = min(s0, if (light) 0.6f else 0.5f)
        val target = if (light) LIGHT_LUMINANCE else DARK_LUMINANCE
        // Luminance grows with lightness: find the lightness that lands on the target.
        var lo2 = if (light) 0.5f else 0f
        var hi2 = if (light) 1f else 0.5f
        repeat(24) {
            val mid = (lo2 + hi2) / 2f
            if (hsl(hue, s, mid).luminance() < target) lo2 = mid else hi2 = mid
        }
        return hsl(hue, s, (lo2 + hi2) / 2f)
    }

    /** WCAG contrast ratio between two opaque colors. */
    fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (max(x, y) + 0.05f) / (min(x, y) + 0.05f)
    }

    private fun hueOf(r: Float, g: Float, b: Float, hi: Float, chroma: Float): Float {
        if (chroma == 0f) return 0f
        val h = when (hi) {
            r -> ((g - b) / chroma).mod(6f)
            g -> (b - r) / chroma + 2f
            else -> (r - g) / chroma + 4f
        }
        return (h * 60f).mod(360f)
    }

    private fun hsl(h: Float, s: Float, l: Float): Color = Color.hsl(h.mod(360f), s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))

    /** Leading colors by track id; [NONE] marks a grey cover, so it isn't looked at again. */
    private const val NONE = -1
    private val known = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > 200
    }

    /** What's known for [id]: the color, null for a grey cover; or [Unknown] if it hasn't been read. */
    @Synchronized
    internal fun peek(id: String): Result = when (val v = known[id]) {
        null -> Result.Unknown
        NONE -> Result.Grey
        else -> Result.Colored(v)
    }

    @Synchronized
    internal fun remember(id: String, rgb: Int?) {
        known[id] = rgb ?: NONE
    }

    @Synchronized
    internal fun forget(id: String) {
        known.remove(id)
    }

    internal sealed interface Result {
        data object Unknown : Result
        data object Grey : Result
        data class Colored(val rgb: Int) : Result
    }

    /** Reads [track]'s cover through Coil (and its cache), small, and finds its color. Null on grey or failure. */
    suspend fun load(track: Track): Int? {
        when (val known = peek(track.id)) {
            is Result.Colored -> return known.rgb
            Result.Grey -> return null
            Result.Unknown -> Unit
        }
        val url = track.thumbnail ?: return null
        val pixels = runCatching {
            val context = PlatformContext.INSTANCE
            val request = ImageRequest.Builder(context).data(url).size(48).build()
            val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
            withContext(Dispatchers.Default) {
                val bitmap = result.image.toBitmap()
                val w = bitmap.width
                val h = bitmap.height
                IntArray(w * h) { i -> bitmap.getColor(i % w, i / w) }
            }
        }.getOrNull() ?: return null // Not remembered: next time it may load.
        val rgb = withContext(Dispatchers.Default) { dominant(pixels) }
        remember(track.id, rgb)
        return rgb
    }
}

/**
 * The tone for [track]'s cover in the current theme, moving smoothly from one track to the next;
 * the theme's own background when the setting is off, the cover is grey, or there's no track.
 */
@Composable
fun coverTone(track: Track?): Color {
    val on = CoverTint.on
    // The state outlives its keys: while the next cover loads the last color stays, no flash of grey.
    val rgb by produceState<Int?>(
        initialValue = track?.let { (CoverTint.peek(it.id) as? CoverTint.Result.Colored)?.rgb },
        track?.id, on,
    ) {
        value = if (!on || track == null) null else {
            when (val known = CoverTint.peek(track.id)) {
                is CoverTint.Result.Colored -> known.rgb
                CoverTint.Result.Grey -> null
                CoverTint.Result.Unknown -> CoverTint.load(track)
            }
        }
    }
    val light = Ink.palette.light
    val target = rgb?.takeIf { on && track != null }?.let { CoverTint.tone(it, light) } ?: Ink.Background
    return animateColorAsState(target, Motion.slow(), label = "coverTone").value
}

/**
 * Behind the app's pages: the cover's tone, faint, at the top only, fading out by mid-window.
 * Nothing when your own picture is behind the app; it speaks for itself.
 */
@Composable
fun CoverGlow(track: Track?) {
    val tone = coverTone(if (BackdropImage.showing) null else track)
    if (tone == Ink.Background) return
    Box(
        Modifier
            .fillMaxSize()
            .testTag("cover-glow")
            .background(Brush.verticalGradient(0f to tone.copy(alpha = 0.7f), 0.5f to tone.copy(alpha = 0f))),
    )
}
