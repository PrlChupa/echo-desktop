package dev.echo.desktop

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * How loud each band of a track is, [FPS] times a second, for the equalizer on the wave card.
 * Worked out from the whole track before it's drawn, so the bars land on the beat rather than
 * after it, and the audio path itself is left alone. Band 0 is the bass.
 */
class Levels(val frames: Int, private val data: ByteArray) {

    /** Level of [band] at [ms] into the track, 0..1. */
    fun at(ms: Long, band: Int): Float {
        if (frames == 0) return 0f
        // A frame is measured over a window starting at its time; its middle is what it hears.
        val exact = (ms - WINDOW * 500L / RATE) * FPS / 1000f
        val i = exact.toInt().coerceIn(0, frames - 1)
        val j = (i + 1).coerceAtMost(frames - 1)
        val t = (exact - i).coerceIn(0f, 1f)
        val a = (data[i * BANDS + band].toInt() and 0xFF) / 255f
        val b = (data[j * BANDS + band].toInt() and 0xFF) / 255f
        return a + (b - a) * t
    }

    companion object {
        const val BANDS = 20
        const val FPS = 60
        const val RATE = 22050

        private const val WINDOW = 1024
        private const val LOW_HZ = 45.0
        private const val HIGH_HZ = 10_000.0
        /** How far below a band's loud parts still shows: quieter is an empty bar. */
        private const val RANGE_DB = 30f
        /** A bar falls from full to empty in this long, so beats read as hits, not flicker. */
        private const val FALL_SECONDS = 0.28f

        /** Levels of mono 16-bit samples at [RATE]. */
        fun of(samples: ShortArray): Levels {
            val hop = RATE / FPS
            val frames = (samples.size - WINDOW).coerceAtLeast(0) / hop + 1
            if (samples.size < WINDOW) return Levels(0, ByteArray(0))
            val edges = bandEdges()
            val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }
            val re = FloatArray(WINDOW)
            val im = FloatArray(WINDOW)
            val db = FloatArray(frames * BANDS)
            for (f in 0 until frames) {
                val start = f * hop
                for (k in 0 until WINDOW) {
                    re[k] = samples[start + k] / 32768f * hann[k]
                    im[k] = 0f
                }
                fft(re, im)
                for (b in 0 until BANDS) {
                    var power = 0.0
                    for (bin in edges[b] until edges[b + 1]) power += re[bin] * re[bin] + im[bin] * im[bin]
                    power /= (edges[b + 1] - edges[b])
                    db[f * BANDS + b] = (10 * log10(power + 1e-12)).toFloat()
                }
            }
            // Each band against its own loud parts: bass is far louder than treble, and every
            // bar should still get to move.
            val out = ByteArray(frames * BANDS)
            val fall = 1f / (FALL_SECONDS * FPS)
            for (b in 0 until BANDS) {
                val column = FloatArray(frames) { db[it * BANDS + b] }
                val top = column.sorted()[(frames * 0.97).toInt().coerceAtMost(frames - 1)]
                var shown = 0f
                for (f in 0 until frames) {
                    val v = ((column[f] - (top - RANGE_DB)) / RANGE_DB).coerceIn(0f, 1f).pow(1.6f)
                    shown = if (v > shown) v else (shown - fall).coerceAtLeast(v)
                    out[f * BANDS + b] = (shown * 255).toInt().toByte()
                }
            }
            return Levels(frames, out)
        }

        /** FFT bins where each band starts; log-spaced, at least one bin each. */
        private fun bandEdges(): IntArray {
            val binHz = RATE.toDouble() / WINDOW
            val edges = IntArray(BANDS + 1)
            for (b in 0..BANDS) {
                val hz = LOW_HZ * (HIGH_HZ / LOW_HZ).pow(b.toDouble() / BANDS)
                edges[b] = (hz / binHz).toInt().coerceAtLeast(1)
                if (b > 0 && edges[b] <= edges[b - 1]) edges[b] = edges[b - 1] + 1
            }
            return edges
        }

        /** In-place radix-2 FFT; the size is a power of two. */
        internal fun fft(re: FloatArray, im: FloatArray) {
            val n = re.size
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
                j = j xor bit
                if (i < j) {
                    var t = re[i]; re[i] = re[j]; re[j] = t
                    t = im[i]; im[i] = im[j]; im[j] = t
                }
            }
            var len = 2
            while (len <= n) {
                val angle = -2 * PI / len
                val wr = cos(angle).toFloat()
                val wi = sin(angle).toFloat()
                var i = 0
                while (i < n) {
                    var cr = 1f
                    var ci = 0f
                    for (k in 0 until len / 2) {
                        val a = i + k
                        val b = a + len / 2
                        val tr = re[b] * cr - im[b] * ci
                        val ti = re[b] * ci + im[b] * cr
                        re[b] = re[a] - tr; im[b] = im[a] - ti
                        re[a] += tr; im[a] += ti
                        val ncr = cr * wr - ci * wi
                        ci = cr * wi + ci * wr
                        cr = ncr
                    }
                    i += len
                }
                len = len shl 1
            }
        }

        /** The samples of a 16-bit PCM WAV file, as VLC writes it. */
        fun readWav(file: File): ShortArray {
            RandomAccessFile(file, "r").use { raf ->
                val bytes = ByteArray(raf.length().toInt())
                raf.readFully(bytes)
                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                var pos = 12 // "RIFF", size, "WAVE"
                while (pos + 8 <= bytes.size) {
                    val id = String(bytes, pos, 4, Charsets.US_ASCII)
                    val size = buf.getInt(pos + 4)
                    if (id == "data") {
                        // A file cut short (or still being written) declares more than it holds.
                        val length = if (size <= 0 || pos + 8 + size > bytes.size) bytes.size - pos - 8 else size
                        val samples = ShortArray(length / 2)
                        buf.position(pos + 8)
                        buf.asShortBuffer().get(samples)
                        return samples
                    }
                    pos += 8 + size + (size and 1)
                }
                return ShortArray(0)
            }
        }
    }
}
