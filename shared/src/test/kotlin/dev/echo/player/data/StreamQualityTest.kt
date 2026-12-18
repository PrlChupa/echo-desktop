package dev.echo.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stream to fetch, from how fast the audio we downloaded came in. */
class StreamQualityTest {

    private val mb = 1024L * 1024

    /** [bps] bits per second, as a 2 MB piece would show it. */
    private fun StreamQuality.at(bps: Long) = measured(2 * mb, 2 * mb * 8_000 / bps)

    @Test
    fun theEstimateFollowsSamplesSmoothly() {
        val b = Bandwidth()
        assertNull(b.bitsPerSecond)
        b.record(mb, 1000) // 8.4 Mbit/s
        assertEquals(8_388_608L, b.bitsPerSecond)
        b.record(mb, 10_000) // one slow piece moves it only part of the way
        val after = b.bitsPerSecond!!
        assertTrue(after in 5_000_000..7_000_000)
        repeat(20) { b.record(mb, 10_000) } // but a slow connection is soon seen as slow
        assertTrue(b.bitsPerSecond!! < 1_000_000)
    }

    @Test
    fun shortQuickPiecesDontCount() {
        val b = Bandwidth()
        b.record(30_000, 400) // the tail of a file: mostly the wait for the first byte
        assertNull(b.bitsPerSecond)
        b.record(30_000, 3_000) // but a short piece that took this long says the connection is slow
        assertEquals(80_000L, b.bitsPerSecond)
    }

    @Test
    fun bestUntilMeasuredSlowThenLightUntilMeasuredFast() {
        val q = StreamQuality()
        assertEquals("до замеров — лучшее", AudioQuality.High, q.current())
        q.at(20_000_000)
        assertEquals(AudioQuality.High, q.current())
        repeat(10) { q.at(400_000) }
        assertEquals(AudioQuality.Light, q.current())
        // In between the two lines it stays as it is: no flipping track to track.
        repeat(10) { q.at(1_500_000) }
        assertEquals(AudioQuality.Light, q.current())
        repeat(10) { q.at(5_000_000) }
        assertEquals(AudioQuality.High, q.current())
        repeat(10) { q.at(1_500_000) }
        assertEquals(AudioQuality.High, q.current())
    }

    @Test
    fun fallingBehindGoesLightUntilAFastConnectionIsSeen() {
        val q = StreamQuality()
        q.at(20_000_000)
        q.fellBehind()
        assertEquals(AudioQuality.Light, q.current())
        q.at(1_500_000)
        assertEquals(AudioQuality.Light, q.current())
        repeat(3) { q.at(10_000_000) }
        assertEquals(AudioQuality.High, q.current())
    }

    @Test
    fun theSettingOverridesTheConnection() {
        val q = StreamQuality()
        q.mode = QualityMode.Economy
        assertEquals(AudioQuality.Light, q.current())
        q.mode = QualityMode.High
        q.fellBehind()
        assertEquals(AudioQuality.High, q.current())
        q.mode = QualityMode.Auto
        assertEquals(AudioQuality.Light, q.current())
    }

    @Test
    fun aDownloadFallsBehindOnlyWhenItCantKeepUp() {
        val pace = 20_000.0 // bytes a second, ~160 kbit/s
        // The first seconds are the connection's to show what it can do.
        assertFalse(FallingBehind.check(2_000, 0, 0, pace))
        // Nothing yet after 3 s: behind.
        assertTrue(FallingBehind.check(3_000, 0, 0, pace))
        // Trickling in at the pace it plays: behind, it would stop and start.
        assertTrue(FallingBehind.check(5_000, 100_000, 100_000, pace))
        // Coming in at twice the pace: fine.
        assertFalse(FallingBehind.check(5_000, 200_000, 200_000, pace))
        // Slow now, but plenty downloaded earlier (it was fetched ahead): fine.
        assertFalse(FallingBehind.check(5_000, 2_000_000, 10_000, pace))
        // After the first seconds it's left alone.
        assertFalse(FallingBehind.check(25_000, 0, 0, pace))
    }

    private fun f(itag: Int, codec: String, kbps: Int) =
        YouTube.AudioFormat(itag, if (codec == "opus") "audio/webm; codecs=\"opus\"" else "audio/mp4; codecs=\"mp4a.40.2\"", kbps * 1000)

    @Test
    fun picksTheBestOrALightStream() {
        val offered = listOf(
            f(139, "aac", 48), f(140, "aac", 129), f(249, "opus", 53), f(250, "opus", 71),
            f(251, "opus", 141), f(599, "aac", 31), f(600, "opus", 35),
        )
        assertEquals(251, YouTube.pickAudio(offered, AudioQuality.High)!!.itag)
        // The lightest opus that still sounds like music, not the "ultra low" ones.
        assertEquals(249, YouTube.pickAudio(offered, AudioQuality.Light)!!.itag)
        // No light opus: the lightest decent AAC.
        assertEquals(139, YouTube.pickAudio(listOf(f(140, "aac", 129), f(139, "aac", 48), f(599, "aac", 31)), AudioQuality.Light)!!.itag)
        // Only thin ones: the best of them rather than nothing.
        assertEquals(600, YouTube.pickAudio(listOf(f(599, "aac", 31), f(600, "opus", 35)), AudioQuality.Light)!!.itag)
        assertNull(YouTube.pickAudio(emptyList(), AudioQuality.Light))
    }
}
