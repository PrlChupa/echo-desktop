package dev.echo.player.data

/** Which audio stream of a track to fetch: the best one, or a light one for a slow connection. */
enum class AudioQuality { High, Light }

/** The "audio quality" setting: follow the connection, always the best, or always light. */
enum class QualityMode { Auto, High, Economy }

/**
 * How fast the connection is, from the audio we download anyway (no speed tests of its own):
 * every finished piece of a download is a sample, and the estimate follows them smoothly, so
 * one lucky or unlucky piece doesn't swing it.
 */
class Bandwidth(private val weight: Double = WEIGHT) {
    private var estimate = -1.0

    /** The smoothed speed in bits per second; null before the first sample. */
    val bitsPerSecond: Long? @Synchronized get() = estimate.takeIf { it >= 0 }?.toLong()

    /**
     * [bytes] arrived in [millis]. Short pieces are left out: on them the wait for the first
     * byte outweighs the speed, unless they took long enough to say the connection is slow.
     */
    @Synchronized
    fun record(bytes: Long, millis: Long) {
        if (bytes < MIN_BYTES && millis < MIN_MILLIS) return
        val sample = bytes * 8_000.0 / millis.coerceAtLeast(1)
        estimate = if (estimate < 0) sample else estimate + weight * (sample - estimate)
    }

    /** No more than [bps]: what we just saw says the connection is that slow at best. */
    @Synchronized
    fun capAt(bps: Long) {
        if (estimate < 0 || estimate > bps) estimate = bps.toDouble()
    }

    companion object {
        /** How far one sample moves the estimate. */
        const val WEIGHT = 0.3
        const val MIN_BYTES = 256L * 1024
        const val MIN_MILLIS = 2_000L
    }
}

/**
 * Picks the quality of the next stream. In [QualityMode.Auto] it starts at the best and goes
 * light once the connection measures slow or a track fell behind ([fellBehind]); it goes back
 * only once the connection measures fast again. The gap between the two lines keeps it from
 * flipping on every track.
 */
class StreamQuality(val bandwidth: Bandwidth = Bandwidth()) {
    @Volatile var mode: QualityMode = QualityMode.Auto
    @Volatile private var light = false

    fun current(): AudioQuality = when (mode) {
        QualityMode.High -> AudioQuality.High
        QualityMode.Economy -> AudioQuality.Light
        QualityMode.Auto -> if (light) AudioQuality.Light else AudioQuality.High
    }

    /** [bytes] of audio arrived in [millis]. */
    fun measured(bytes: Long, millis: Long) {
        bandwidth.record(bytes, millis)
        update()
    }

    /** A track couldn't download as fast as it plays: light from now on, until measured fast. */
    fun fellBehind() {
        bandwidth.capAt(LIGHT_BELOW_BPS)
        light = true
    }

    private fun update() {
        val bps = bandwidth.bitsPerSecond ?: return
        if (bps < LIGHT_BELOW_BPS) light = true
        if (bps > HIGH_ABOVE_BPS) light = false
    }

    companion object {
        /** Slower than this, tracks start light. */
        const val LIGHT_BELOW_BPS = 1_000_000L
        /** Faster than this, they're back to the best. */
        const val HIGH_ABOVE_BPS = 2_000_000L
    }
}

/**
 * Whether a download that a track plays from falls behind it in its first seconds. [elapsedMs]
 * since the track asked for it, [downloaded] bytes in all, [sinceAsked] of them in that time,
 * and the [bytesPerSecond] the track plays at. Behind: it isn't comfortably ahead of where the
 * track would be by now, and it isn't getting there quickly enough either.
 */
object FallingBehind {
    /** Give the connection this long to show what it can do. */
    const val GRACE_MS = 3_000L
    /** After this the track is under way: no more switching. */
    const val WINDOW_MS = 20_000L
    /** "Comfortably ahead": this much more audio than has had time to play. */
    const val LEAD_MS = 10_000L
    /** "Quickly enough": this many times faster than it plays. */
    const val MARGIN = 1.3

    fun check(elapsedMs: Long, downloaded: Long, sinceAsked: Long, bytesPerSecond: Double): Boolean {
        if (elapsedMs < GRACE_MS || elapsedMs > WINDOW_MS || bytesPerSecond <= 0) return false
        val aheadMs = downloaded * 1000.0 / bytesPerSecond
        val rate = sinceAsked * 1000.0 / elapsedMs
        return aheadMs < elapsedMs + LEAD_MS && rate < bytesPerSecond * MARGIN
    }
}
