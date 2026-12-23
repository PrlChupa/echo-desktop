package dev.echo.desktop

import dev.echo.player.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** Words of songs played faster, slower and cut: [SongFit] and [RetimedLyrics]. */
class RetimedLyricsTest {
    private val rate = Levels.RATE

    /** Made-up music: three voices of random notes, new ones every third of a second or so. */
    private fun song(seed: Long, seconds: Int): ShortArray {
        val random = Random(seed)
        val out = FloatArray(seconds * rate)
        repeat(3) {
            var at = 0
            while (at < out.size) {
                val length = (rate * (0.2 + random.nextDouble() * 0.5)).toInt()
                val hz = 220 * 2.0.pow(random.nextInt(36) / 12.0)
                for (i in 0 until minOf(length, out.size - at)) {
                    val t = i / rate.toDouble()
                    out[at + i] += ((sin(2 * PI * hz * t) + 0.5 * sin(4 * PI * hz * t)) * exp(-3 * t) * 0.2).toFloat()
                }
                at += length
            }
        }
        return ShortArray(out.size) { (out[it].coerceIn(-1f, 1f) * 32000).toInt().toShort() }
    }

    /** A record spun [speed] times faster: shorter and higher. */
    private fun ShortArray.spun(speed: Double) = ShortArray((size / speed).toInt() - 1) {
        val at = it * speed
        val i = at.toInt()
        (this[i] + (this[i + 1] - this[i]) * (at - i)).toInt().toShort()
    }

    private fun ShortArray.part(from: Int, to: Int) = copyOfRange(from * rate, to * rate)

    private val original = song(1, 100)
    private val words = (0 until 20).map { LyricLine(it * 5_000L, "line $it") }

    private fun track(id: String, title: String, artist: String = "Artist", sec: Long = 100) = Track(id, title, artist, sec, null)

    private fun near(expected: Long, line: LyricLine) = assertTrue("$line, а не $expected", abs(line.timeMs - expected) <= 250)

    @Test
    fun aCutIntroHasNoWords() {
        val fit = SongFit.of(SongPrint.of(original.part(23, 90).spun(1.25)), SongPrint.of(original))
        assertNotNull(fit)
        assertEquals(1.25, fit!!.speed, 0.01)
        val lines = fit.lines(words)
        assertEquals((5..17).map { "line $it" }, lines.map { it.text })
        near(((25 - 23) / 1.25 * 1000).toLong(), lines.first())
        near(((85 - 23) / 1.25 * 1000).toLong(), lines.last())
    }

    @Test
    fun aPieceTakenOutAndASlowerSong() {
        val here = (original.part(0, 30) + original.part(60, 100)).spun(0.85)
        val lines = SongFit.of(SongPrint.of(here), SongPrint.of(original))!!.lines(words)
        assertEquals((0..5) + (12..19), lines.map { it.text.removePrefix("line ").toInt() })
        near((30 / 0.85 * 1000).toLong(), lines[6])
    }

    @Test
    fun anotherSongIsNotTheOriginal() {
        assertNull(SongFit.of(SongPrint.of(song(2, 80).spun(1.2)), SongPrint.of(original)))
        assertNull(SongFit.of(SongPrint.of(ShortArray(rate * 60)), SongPrint.of(original)))
        assertNull(SongFit.of(SongPrint.of(ShortArray(0)), SongPrint.of(original)))
    }

    @Test
    fun namesOfSpedUpSongs() {
        assertEquals("порезы на руках", LyricsNames.withoutSpeed("порезы на руках (speed up)"))
        assertEquals("порезы на руках", LyricsNames.withoutSpeed("порезы на руках (prod. maniken05) speed up ver. ☆"))
        assertEquals("After Dark", LyricsNames.withoutSpeed("After Dark (Slowed + Reverb)"))
        assertEquals("I Really Want to Stay at Your House", LyricsNames.withoutSpeed("NIGHTCORE (I Really Want to Stay at Your House)"))
        assertEquals("", LyricsNames.withoutSpeed("Sped up"))
        for (t in listOf("x (speedup)", "x sped-up", "X [Slowed]", "песня (спид ап)", "ускоренная версия x")) assertTrue(t, LyricsNames.isRetimed(t))
        for (t in listOf("Speed", "Slow Down", "Fast Car")) assertFalse(t, LyricsNames.isRetimed(t))
    }

    private val sped = track("sped", "Song (speed up)", sec = 53)
    private val guess = Lyrics.Synced(words, stretched = true)
    private val prints by lazy {
        mapOf("sped" to SongPrint.of(original.part(23, 90).spun(1.25)), "orig" to SongPrint.of(original), "other" to SongPrint.of(song(2, 100)))
    }

    @Test
    fun takesTheWordsOfTheOriginalBySound() {
        val asked = mutableListOf<String>()
        val r = RetimedLyrics(
            { listOf(sped, track("live", "Song (Live)"), track("cover", "Another thing"), track("other", "Song"), track("orig", "Song")) },
            { asked += it.id; Lyrics.Synced(words) }, { prints[it.id] },
        )
        assertEquals("line 5", (r.of(sped, guess) as Lyrics.Synced).lines.first().text)
        assertEquals(listOf("other", "orig"), asked)
    }

    @Test
    fun aGuessTheSoundDoesNotBearOutLosesItsTimes() {
        val wrong = RetimedLyrics({ listOf(track("other", "Song")) }, { Lyrics.Synced(words) }, { prints[it.id] })
        assertEquals(guess.untimed(), wrong.of(sped, guess))
        // Words written for this very version keep their times; so does a guess nobody could check.
        assertEquals(Lyrics.Synced(words), wrong.of(sped, Lyrics.Synced(words)))
        assertEquals(guess, RetimedLyrics({ emptyList() }, { Lyrics.None }, { prints[it.id] }).of(sped, guess))
    }

    @Test
    fun theStoreComparesRememberedVersionsAgainAndKeepsOnlyWhatIsSettled() {
        val dir = File.createTempFile("words", "").apply { delete() }
        try {
            val cache = LyricsCache(dir)
            dir.mkdirs()
            File(dir, "sped.json").writeText("""{"v":2,"kind":"synced","text":"[00:01.00]old"}""")
            File(dir, "plain.json").writeText("""{"v":2,"kind":"synced","text":"[00:01.00]old"}""")
            var broken = true
            val fitted = Lyrics.Synced(words.drop(5))
            val store = LyricsStore(cache, { guess }, CoroutineScope(Dispatchers.Unconfined), retimed = { _, _ -> if (broken) throw IOException() else fitted })
            val early = mutableListOf<Lyrics>()
            assertEquals(LyricsState.Ready(guess.untimed()), store.load(sped, early::add))
            assertEquals(listOf<Lyrics>(guess.untimed()), early)
            assertNull(cache.read("sped", LyricsCache.FITTED_VERSION))
            broken = false
            assertEquals(LyricsState.Ready(fitted), store.load(sped))
            assertEquals(fitted, cache.read("sped", LyricsCache.FITTED_VERSION))
            // An ordinary song keeps what it has.
            assertEquals(LyricsState.Ready(Lyrics.Synced(listOf(LyricLine(1000, "old")))), store.load(track("plain", "Song")))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Half of the search didn't come: the original may have been there, so it isn't "no words" yet. */
    @Test
    fun aSearchThatFailedHalfwayIsNotAnAnswer() {
        val sped = track("s", "Song (sped up)")
        fun ask(first: () -> List<Track>, second: () -> List<Track>): Result<Lyrics> {
            var calls = 0
            return runCatching {
                RetimedLyrics({ if (calls++ == 0) first() else second() }, { Lyrics.None }, { null }).of(sped, Lyrics.None)
            }
        }
        assertTrue(ask({ emptyList() }, { throw IOException("reset") }).exceptionOrNull() is IOException)
        assertTrue(ask({ throw IOException("reset") }, { emptyList() }).exceptionOrNull() is IOException)
        assertEquals(Lyrics.None, ask({ emptyList() }, { emptyList() }).getOrThrow())
        val nothing = { throw org.schabi.newpipe.extractor.search.SearchExtractor.NothingFoundException("none") }
        assertEquals(Lyrics.None, ask(nothing, nothing).getOrThrow())
    }
}
