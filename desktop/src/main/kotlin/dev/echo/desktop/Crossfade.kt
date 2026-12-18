package dev.echo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/** The "smooth transition" setting: how long one track fades into the next; 0 is off. */
object TrackFade {
    /** The choices in settings, in seconds. Off by default: track endings stay as the artist made them. */
    val choices = listOf(0, 3, 6, 10)

    var seconds by mutableStateOf(0)
}

/** The "audio quality" setting as the screen shows it, and the one choice of stream it steers. */
object SoundQuality {
    var mode by mutableStateOf(dev.echo.player.data.QualityMode.Auto)

    /** Picks the quality of every stream the app fetches; Main keeps its mode in step with [mode]. */
    val stream = dev.echo.player.data.StreamQuality()
}

/**
 * The arithmetic of a crossfade, apart from the players that do it (see [Player]).
 *
 * Both tracks play through the same Windows audio session, so VLC's volume can't tell them
 * apart: turning one down turns both down. Each player's own gain is its equalizer's preamp
 * instead, which reaches down to [FLOOR_DB] only; below that a track is simply stopped.
 */
object CrossfadeCurve {
    /** The quietest a player's own gain goes, in dB (VLC's equalizer preamp limit). */
    const val FLOOR_DB = -20f
    /** A fade shorter than this sounds like a cut, not a fade: then there's none. */
    const val MIN_MS = 1_000L

    /**
     * How loud the outgoing and the incoming track are at [progress] (0..1) into the fade.
     * Equal power: the two together sound as loud as one all the way through, where a
     * straight line would dip in the middle.
     */
    fun gains(progress: Float): Pair<Float, Float> {
        val p = progress.coerceIn(0f, 1f) * (PI / 2).toFloat()
        return cos(p) to sin(p)
    }

    /** [gain] (0..1) as a preamp setting, in dB, within what VLC takes. */
    fun preampDb(gain: Float): Float =
        if (gain <= 0f) FLOOR_DB else (20 * log10(gain.coerceAtMost(1f))).coerceIn(FLOOR_DB, 0f)

    /**
     * How long the fade from a track of [outMs] into one of [inMs] lasts with [settingMs] set;
     * 0: none. Short tracks get a shorter fade, at most half of either, so neither is mostly
     * fading; an unknown length (0) doesn't limit it.
     */
    fun lengthMs(settingMs: Long, outMs: Long, inMs: Long): Long {
        if (settingMs <= 0 || outMs <= 0) return 0
        var ms = minOf(settingMs, outMs / 2)
        if (inMs > 0) ms = minOf(ms, inMs / 2)
        return if (ms < MIN_MS) 0 else ms
    }

    /** Where in a track of [outMs] a fade of [fadeMs] begins. */
    fun startAtMs(outMs: Long, fadeMs: Long): Long = (outMs - fadeMs).coerceAtLeast(0)
}
