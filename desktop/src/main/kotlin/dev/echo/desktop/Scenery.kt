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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asComposePaint
import androidx.compose.ui.graphics.skiaCanvas
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.VertexMode

/**
 * The living backgrounds of the colour themes: fireflies in the forest, stars at night, petals for
 * sakura (the drawing is in Scenes.kt). All of them share one clock, so the page and the player show the same moment.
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
 * Which of the screen's frames the scenes are drawn on. All of them, as long as they come evenly. On a
 * computer that can't keep up some come late, and that is what looks jerky, not a lower rate: then every
 * second frame is taken, or every third, but evenly. After a while it tries all of them again. On a
 * screen of 200 a second and more it's every second one from the start: more can't be told apart.
 */
internal class FramePace {
    /** 1: every frame; 2: every second one. */
    var every = 1
        private set
    private val gaps = LongArray(WINDOW)
    private var count = 0
    /** Since when they come unevenly; 0: they don't. */
    private var unevenSince = 0L
    private var last = 0L
    /** From one frame of the screen to the next. */
    private var beat = 0L
    private var retryAt = 0L
    private var patience = RETRY_NANOS

    /**
     * How long after a drawn frame not to ask for another: here every frame asked for draws the whole
     * window anew, so it won't do to ask for each and leave some out.
     */
    val restNanos: Long get() = if (every == 1) 0 else every * beat - beat / 2

    /** Whether to draw on the frame that starts at [now]. */
    fun due(now: Long): Boolean {
        if (last == 0L) {
            last = now
            return true
        }
        if (every > 1 && now >= retryAt) {
            every = 1
            count = 0
            unevenSince = 0
        }
        val gap = now - last
        if (every > 1 && gap < every * beat - beat / 2) return false
        last = now
        // The app stood still for a moment: that says nothing about drawing.
        if (gap > PAUSE_NANOS) count = 0 else gaps[count++] = gap
        if (count == WINDOW) judge(now)
        return true
    }

    private fun judge(now: Long) {
        count = 0
        gaps.sort()
        val typical = gaps[WINDOW / 2]
        if (every == 1 && typical < SHORTEST_NANOS) {
            beat = typical
            every = 2
            retryAt = Long.MAX_VALUE
            return
        }
        val uneven = gaps.count { abs(it - typical) > typical * 3 / 10 }
        if (uneven * 4 < WINDOW) {
            unevenSince = 0
            return
        }
        // For a moment it may be a page being opened or another program starting; for longer it is the computer.
        if (unevenSince == 0L) unevenSince = now
        if (now - unevenSince < PATIENCE_NANOS) return
        unevenSince = 0
        if (every == 1) beat = gaps[WINDOW / 10]
        if ((every + 1) * beat > LONGEST_NANOS) return
        if (every == 1) {
            retryAt = now + patience
            patience = (patience * 2).coerceAtMost(RETRY_NANOS * 16)
        }
        every++
    }

    private companion object {
        const val WINDOW = 60
        const val PATIENCE_NANOS = 2_000_000_000L
        const val PAUSE_NANOS = 200_000_000L
        const val SHORTEST_NANOS = 5_500_000L
        /** Never fewer than about 30 a second. */
        const val LONGEST_NANOS = 35_000_000L
        const val RETRY_NANOS = 30_000_000_000L
    }
}

/**
 * Moves the scenes: on every frame of the screen, about 30 times a second while the battery is low or
 * Windows saves energy, and 15 on light graphics. Rests while the window is hidden or another one is
 * being used: a frame of it redraws the window.
 */
@Composable
internal fun SceneClock() {
    // Without a scene there is nothing to watch either.
    if (!Scenery.shows()) return
    val run = LocalOnScreen.current && LocalWindowInfo.current.isWindowFocused
    val saving by produceState(Power.saving, run) {
        // Asking costs nothing, and the news isn't urgent.
        if (run) withContext(Dispatchers.IO) {
            while (true) {
                value = Power.read()
                delay(POWER_CHECK_MS)
            }
        }
    }
    val gap = when {
        Graphics.lite -> SCENE_GAP_LITE_MS
        saving -> SCENE_GAP_SAVING_MS
        else -> 0L
    }
    LaunchedEffect(run, gap) {
        if (!run) return@LaunchedEffect
        val pace = FramePace()
        var last = 0L
        while (true) {
            // Paused under test, like every endless animation.
            val now = withInfiniteAnimationFrameNanos { it }
            if (gap == 0L && !pace.due(now)) continue
            if (last != 0L) Scenery.seconds += ((now - last) / 1e9f).coerceIn(0f, 0.1f)
            last = now
            if (gap > 0) delay(gap)
            else if (pace.every > 1) withContext(Dispatchers.IO) {
                // A delay here is only good to 16 ms, which would make the frames uneven again.
                val left = pace.restNanos - (System.nanoTime() - now)
                if (left > 0) Thread.sleep(left / 1_000_000, (left % 1_000_000).toInt())
            }
        }
    }
}

private const val SCENE_GAP_SAVING_MS = 24L
private const val SCENE_GAP_LITE_MS = 58L
private const val POWER_CHECK_MS = 10_000L

/** The scene of the current theme, filling its place; nothing for the plain themes or when turned off. */
@Composable
internal fun Scene(modifier: Modifier = Modifier) {
    Crossfade(Ink.mode.takeIf { Scenery.shows(it) }, modifier, tween(600), label = "scene") { mode ->
        if (mode == null) return@Crossfade
        val art = remember(mode) { sceneOf(mode, Ink.paletteOf(mode), DesktopKit()) } ?: return@Crossfade
        Canvas(Modifier.fillMaxSize().clipToBounds().testTag("scene")) { with(art) { paint(Scenery.seconds) } }
    }
}

private class DesktopKit : SceneKit {
    override fun paint(): Paint = org.jetbrains.skia.Paint().apply {
        isAntiAlias = true
        isDither = true
    }.asComposePaint()

    private val cloth = org.jetbrains.skia.Paint().apply {
        isDither = true
        color = org.jetbrains.skia.Color.WHITE
    }

    override fun draw(canvas: androidx.compose.ui.graphics.Canvas, cloth: Cloth, size: Size) {
        canvas.skiaCanvas.drawVertices(VertexMode.TRIANGLES, cloth.points, cloth.colors, null, cloth.indices, BlendMode.MODULATE, this.cloth)
    }
}
