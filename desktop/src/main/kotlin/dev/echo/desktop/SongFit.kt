package dev.echo.desktop

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * What a recording sounds like, [FPS] times a second, in semitone steps: the notes and their
 * loudness against the frame's own average, so volume and equalization matter little.
 */
class SongPrint(val frames: Int, internal val data: FloatArray) {
    companion object {
        const val FPS = 10
        const val BANDS = 60
        private const val LOW_HZ = 180.0
        private const val WINDOW = 2048

        /** The print of mono 16-bit samples at [Levels.RATE]. */
        fun of(samples: ShortArray): SongPrint {
            val hop = Levels.RATE / FPS
            val frames = if (samples.size < WINDOW) 0 else (samples.size - WINDOW) / hop + 1
            val hann = FloatArray(WINDOW) { (0.5 - 0.5 * cos(2 * PI * it / (WINDOW - 1))).toFloat() }
            val binHz = Levels.RATE.toDouble() / WINDOW
            val edges = DoubleArray(BANDS + 1) { LOW_HZ * 2.0.pow((it - 0.5) / 12) / binHz }
            val re = FloatArray(WINDOW)
            val im = FloatArray(WINDOW)
            val out = FloatArray(frames * BANDS)
            for (f in 0 until frames) {
                for (k in 0 until WINDOW) {
                    re[k] = samples[f * hop + k] / 32768f * hann[k]
                    im[k] = 0f
                }
                Levels.fft(re, im)
                for (b in 0 until BANDS) {
                    // Low semitones are narrower than a bin: at least the nearest one counts.
                    val from = edges[b].roundToInt()
                    val to = maxOf(edges[b + 1].roundToInt(), from + 1)
                    var power = 0.0
                    for (bin in from until to) power += re[bin] * re[bin] + im[bin] * im[bin]
                    out[f * BANDS + b] = (10 * log10(power / (to - from) + 1e-7)).toFloat()
                }
            }
            // Against each band's own average: what changes in the song, not how it was mixed.
            for (b in 0 until BANDS) {
                var sum = 0.0
                for (f in 0 until frames) sum += out[f * BANDS + b]
                val mean = (sum / maxOf(frames, 1)).toFloat()
                for (f in 0 until frames) out[f * BANDS + b] -= mean
            }
            return SongPrint(frames, out)
        }
    }

    /**
     * This print as it would be if played [ratio] times faster, [fps] frames a second and with
     * the notes moved by [semitones]; every frame has length 1, so a product of two is their likeness.
     */
    internal fun played(ratio: Double, semitones: Double, fps: Int = FPS): SongPrint {
        val step = ratio * FPS / fps
        val n = if (frames == 0) 0 else ((frames - 1) / step).toInt() + 1
        val out = FloatArray(n * BANDS)
        for (f in 0 until n) {
            val at = f * step
            val i = at.toInt().coerceAtMost(frames - 1)
            val j = (i + 1).coerceAtMost(frames - 1)
            val t = (at - i).toFloat()
            var sum = 0f
            var count = 0
            for (b in 0 until BANDS) {
                val from = b - semitones
                val lo = floor(from).toInt()
                if (lo < 0 || lo + 1 >= BANDS) continue
                val u = (from - lo).toFloat()
                val a = data[i * BANDS + lo] * (1 - u) + data[i * BANDS + lo + 1] * u
                val c = data[j * BANDS + lo] * (1 - u) + data[j * BANDS + lo + 1] * u
                val v = a * (1 - t) + c * t
                out[f * BANDS + b] = v
                sum += v
                count++
            }
            val mean = if (count > 0) sum / count else 0f
            var norm = 0f
            for (b in 0 until BANDS) {
                val from = floor(b - semitones).toInt()
                if (from < 0 || from + 1 >= BANDS) continue
                val v = out[f * BANDS + b] - mean
                out[f * BANDS + b] = v
                norm += v * v
            }
            norm = sqrt(norm)
            if (norm > 1e-3f) for (b in 0 until BANDS) out[f * BANDS + b] /= norm
        }
        return SongPrint(n, out)
    }
}

/**
 * How one recording was made of another: [speed] times faster, out of [pieces]. Between and
 * around them is something the original doesn't have. [covered] is the share of it that was found.
 */
data class SongFit(val speed: Double, val likeness: Double, val covered: Double, val pieces: List<Piece>) {
    /** From [startMs] to [endMs] this recording plays the original from [originalMs] on. */
    data class Piece(val startMs: Long, val endMs: Long, val originalMs: Long)

    /** The original's [lines] where they are sung here; the lines that were cut out are gone. */
    fun lines(lines: List<LyricLine>): List<LyricLine> {
        val out = ArrayList<LyricLine>()
        for ((n, piece) in pieces.withIndex()) {
            val from = piece.originalMs
            val to = from + ((piece.endMs - piece.startMs) * speed).toLong()
            for ((i, line) in lines.withIndex()) {
                val end = lines.getOrNull(i + 1)?.timeMs ?: Long.MAX_VALUE
                if (line.timeMs >= to) break
                // A line the cut goes through belongs here when most of it is still heard.
                val heardFrom = if (line.timeMs >= from) line.timeMs
                else if (end > from && from - line.timeMs < minOf(end - line.timeMs, 6_000L) * 0.4) from else continue
                // Too little of it is left before the next cut.
                if (to - heardFrom < 400 && end > to) continue
                fun here(ms: Long) = piece.startMs + ((ms - from) / speed).toLong()
                out += LyricLine(here(heardFrom), line.text, line.words?.takeIf { heardFrom == line.timeMs }?.map(::here))
            }
            // What follows isn't in the original: the last line doesn't stay lit through it.
            val next = pieces.getOrNull(n + 1)?.startMs
            if (next != null && next - piece.endMs > 3_000 && out.isNotEmpty()) out += LyricLine(piece.endMs, "")
        }
        // Tidied the way a text from the server is: no two pauses in a row, none at the end.
        return Lrc.parse(Lrc.write(out))
    }

    companion object {
        private const val B = SongPrint.BANDS
        private const val COARSE_FPS = 5
        /** What a second that isn't in the original scores: a piece has to do better than this. */
        private const val STRANGER = 0.32f
        /** What a jump to another place of the original costs, in seconds of perfect likeness. */
        private const val JUMP = 2.2f
        /** At least this alike, and this much of the recording, or it isn't the same song. */
        private const val MIN_LIKENESS = 0.38
        private const val MIN_COVERED = 0.5

        /** Works out how [here] was made of [original]; null when it doesn't seem to be. Takes a second or two. */
        fun of(here: SongPrint, original: SongPrint): SongFit? =
            closest(here, original)?.takeIf { it.likeness >= MIN_LIKENESS && it.covered >= MIN_COVERED }

        /** The best that can be made of the two, however unlike they are. */
        internal fun closest(here: SongPrint, original: SongPrint): SongFit? {
            if (here.frames < 20 * SongPrint.FPS || original.frames < 20 * SongPrint.FPS) return null
            val (speed, pitch) = speed(here, original)
            return pieces(here, original, speed, pitch)
        }

        /** The speed and how the notes moved, in semitones: with the speed (a record spun faster), or not at all. */
        private fun speed(here: SongPrint, original: SongPrint): Pair<Double, Double> {
            // Stretches of this recording, looked for all over the original at every speed.
            val coarse = here.played(1.0, 0.0, COARSE_FPS)
            val length = 12 * COARSE_FPS
            val starts = listOf(0.15, 0.3, 0.45, 0.6, 0.75).map { ((coarse.frames - length) * it).toInt() }
            var best = Triple(1.0, 0.0, -1f)
            fun consider(ratio: Double, semitones: Double) {
                val o = original.played(ratio, semitones, COARSE_FPS)
                val found = starts.map { s -> bestAt(coarse, s, length, o) }.sortedDescending()
                // Some stretches may be cut through or not be there: the best three decide.
                val score = found.take(3).sum() / 3
                if (score > best.third) best = Triple(ratio, semitones, score)
            }
            var ratio = 0.6
            while (ratio < 1.75) {
                consider(ratio, 12 * log2(ratio))
                if (abs(ratio - 1) > 0.02) consider(ratio, 0.0)
                ratio *= 1.012
            }
            val (rough, moved) = best
            val withPitch = moved != 0.0 || abs(rough - 1) <= 0.02
            for (k in -6..6) {
                val r = rough * (1 + k * 0.002)
                consider(r, if (withPitch) 12 * log2(r) else 0.0)
            }
            return best.first to best.second
        }

        private fun bestAt(a: SongPrint, start: Int, length: Int, b: SongPrint): Float {
            var best = -1f
            for (o in 0..b.frames - length) {
                var sum = 0f
                val x = start * B
                val y = o * B
                for (i in 0 until length * B) sum += a.data[x + i] * b.data[y + i]
                if (sum > best) best = sum
            }
            return best / length
        }

        /**
         * Which second of this recording is which place of the original: the most alike way through
         * that rarely jumps, so a chorus is taken for the one that follows, not for its twin.
         */
        private fun pieces(here: SongPrint, original: SongPrint, speed: Double, pitch: Double): SongFit? {
            val a = here.played(1.0, 0.0)
            val o = original.played(speed, pitch)
            val fps = SongPrint.FPS
            val block = fps / 2
            val blocks = a.frames / block
            // State s: original frame = own frame + s - offset. The last state is "not in the original".
            val offset = a.frames
            val states = a.frames + o.frames
            val like = Array(blocks) { FloatArray(states + 1) { -0.2f } }
            for (n in 0 until blocks) {
                val row = like[n]
                val at = n * block
                for (s in (offset - at).coerceAtLeast(0) until (offset - at + o.frames - block + 1).coerceAtMost(states)) {
                    val x = at * B
                    val y = (at + s - offset) * B
                    var sum = 0f
                    for (i in 0 until block * B) sum += a.data[x + i] * o.data[y + i]
                    row[s] = sum / block
                }
                row[states] = STRANGER
            }
            val jump = JUMP * fps / block
            val from = Array(blocks) { IntArray(states + 1) }
            var score = like[0].copyOf()
            for (n in 1 until blocks) {
                var top = 0
                for (s in 1..states) if (score[s] > score[top]) top = s
                val next = FloatArray(states + 1)
                for (s in 0..states) {
                    var prev = s
                    var v = score[s]
                    // A hair of drift is not a jump.
                    if (s < states) {
                        if (s > 0 && score[s - 1] - 0.15f > v) { v = score[s - 1] - 0.15f; prev = s - 1 }
                        if (s + 1 < states && score[s + 1] - 0.15f > v) { v = score[s + 1] - 0.15f; prev = s + 1 }
                    }
                    if (score[top] - jump > v) { v = score[top] - jump; prev = top }
                    from[n][s] = prev
                    next[s] = v + like[n][s]
                }
                score = next
            }
            val path = IntArray(blocks)
            path[blocks - 1] = score.indices.maxBy { score[it] }
            for (n in blocks - 1 downTo 1) path[n - 1] = from[n][path[n]]

            val pieces = ArrayList<Piece>()
            var alike = 0.0
            var covered = 0
            var start = 0
            for (n in 1..blocks) {
                if (n < blocks && ((path[n] == states) == (path[n - 1] == states)) && abs(path[n] - path[n - 1]) <= 1) continue
                if (path[start] != states) {
                    for (k in start until n) alike += like[k][path[k]]
                    covered += n - start
                    val middle = path[(start + n) / 2]
                    val first = start * block
                    pieces += Piece(
                        startMs = first * 1000L / fps,
                        endMs = n * block * 1000L / fps,
                        originalMs = ((first + middle - offset) * speed * 1000 / fps).toLong().coerceAtLeast(0),
                    )
                }
                start = n
            }
            if (covered == 0) return null
            return SongFit(speed, alike / covered, covered / blocks.toDouble(), pieces)
        }
    }
}
