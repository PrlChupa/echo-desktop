package dev.echo.desktop

import dev.echo.player.data.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtherMediaTest {
    private val track = Track("1", "Midnight City", "M83", 243, null)
    private val echoPlaying = PlayerState(queue = listOf(track), index = 0, playing = true)
    private val echoPaused = PlayerState(queue = listOf(track), index = 0, playing = false)
    private val chrome = MediaSession("Chrome#0", "Chrome", "Lo-fi beats", "", playing = true)
    private val spotify = MediaSession("Spotify.exe#0", "Spotify.exe", "Get Lucky", "Daft Punk", playing = true, canNext = true)

    // ---- What the taskbar shows

    @Test
    fun echoPlayingWinsOverEverything() {
        assertEquals(TaskbarContent.Echo, taskbarContent(echoPlaying, chrome))
        assertEquals(TaskbarContent.Echo, taskbarContent(echoPaused.copy(loading = true), chrome))
    }

    @Test
    fun echoPausedGivesWayToOtherMedia() {
        assertEquals(TaskbarContent.Other(chrome), taskbarContent(echoPaused, chrome))
        assertEquals(TaskbarContent.Other(chrome), taskbarContent(PlayerState(), chrome))
    }

    @Test
    fun withoutOtherMediaEchoOrNothing() {
        assertEquals(TaskbarContent.Echo, taskbarContent(echoPaused, null))
        assertEquals(TaskbarContent.Nothing, taskbarContent(PlayerState(), null))
    }

    // ---- Which other media

    private fun next(sessions: List<MediaSession>, shown: ShownMedia? = null, now: Long = 0, current: String? = null, own: (MediaSession) -> Boolean = { false }) =
        OtherMediaRule.next(MediaSnapshot(sessions, current), own, shown, now)

    @Test
    fun aPlayingSessionIsShown() {
        assertEquals(ShownMedia(spotify), next(listOf(chrome.copy(playing = false), spotify)))
        assertNull(next(listOf(chrome.copy(playing = false))))
        assertNull(next(emptyList()))
    }

    @Test
    fun windowsCurrentFirstThenTheOneAlreadyShown() {
        assertEquals(spotify, next(listOf(chrome, spotify), current = spotify.key)!!.media)
        // Already showing Chrome: it stays even though Spotify is current, so it doesn't flicker.
        assertEquals(chrome, next(listOf(chrome, spotify), shown = ShownMedia(chrome), current = spotify.key)!!.media)
    }

    @Test
    fun pausedOtherMediaStaysForAMinuteThenGoes() {
        val paused = chrome.copy(playing = false)
        val first = next(listOf(paused), shown = ShownMedia(chrome), now = 1_000)!!
        assertEquals(ShownMedia(paused, idleSince = 1_000), first)
        val later = next(listOf(paused), shown = first, now = 1_000 + OtherMediaRule.HOLD_MS - 1)!!
        assertEquals(1_000L, later.idleSince)
        assertNull(next(listOf(paused), shown = later, now = 1_000 + OtherMediaRule.HOLD_MS))
        // Playing again clears the clock.
        assertEquals(ShownMedia(chrome), next(listOf(chrome), shown = later, now = 5_000))
    }

    @Test
    fun aClosedSessionGoesAtOnce() {
        assertNull(next(listOf(spotify.copy(playing = false)), shown = ShownMedia(chrome.copy(playing = false), 0), now = 10))
    }

    @Test
    fun echosOwnSessionIsNeverShown() {
        val own = setOf("Echo.exe", "java.exe")
        val echoEntry = MediaSession("Echo.exe#0", "Echo.exe", "Midnight City", "M83", playing = true)
        val devEntry = echoEntry.copy(key = "java.exe#0", app = "java.exe")
        val sameTrack = MediaSession("Other.exe#0", "Other.exe", "Midnight City", "M83", playing = true)
        val echo = EchoNow(playing = false, title = "Midnight City", artist = "M83")
        val isOwn = { s: MediaSession -> OtherMediaRule.isOwn(s, own, echo) }
        assertNull(next(listOf(echoEntry, devEntry, sameTrack), own = isOwn))
        assertEquals(chrome, next(listOf(echoEntry, chrome), own = isOwn)!!.media)
        assertTrue(OtherMediaRule.isOwn(echoEntry.copy(app = "ECHO.EXE"), own, EchoNow(false)))
    }

    @Test
    fun appNamesPeopleKnow() {
        assertEquals("Chrome", appDisplayName("Chrome"))
        assertEquals("Edge", appDisplayName("MSEdge"))
        assertEquals("Firefox", appDisplayName("308046B0AF4A39CB"))
        assertEquals("Spotify", appDisplayName("Spotify.exe"))
        assertEquals("Media Player", appDisplayName("Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic"))
        assertEquals("Foobar2000", appDisplayName("foobar2000.exe"))
        assertEquals("Winamp", appDisplayName("Nullsoft.Winamp_abc!App"))
        assertEquals("chrome.exe", AppFocus.exeFor("Chrome"))
        assertEquals("firefox.exe", AppFocus.exeFor("308046B0AF4A39CB"))
        assertEquals("spotify.exe", AppFocus.exeFor("Spotify.exe"))
        assertNull(AppFocus.exeFor("Microsoft.ZuneMusic_8wekyb3d8bbwe!Microsoft.ZuneMusic"))
    }

    // ---- The watch, with a fake Windows

    private class FakeSessions(var snapshot: MediaSnapshot) : MediaSessions {
        var reads = 0
        val controlled = mutableListOf<Pair<String, MediaAction>>()
        var fail = false
        override fun read(): MediaSnapshot {
            reads++
            if (fail) error("Windows said no")
            return snapshot
        }
        override fun control(key: String, action: MediaAction) {
            controlled += key to action
        }
    }

    private fun watch(fake: FakeSessions, now: () -> Long = { 0L }) =
        OtherMediaWatch(open = { fake }, ownApps = setOf("Echo.exe"), focus = {}, clock = now).apply { attach() }

    @Test
    fun watchShowsOtherMediaOnlyWhileEchoIsQuiet() {
        val fake = FakeSessions(MediaSnapshot(listOf(chrome, MediaSession("Echo.exe#0", "Echo.exe", "x", "", true))))
        val w = watch(fake)
        w.echo = EchoNow(playing = true)
        w.look()
        assertNull(w.media.value)
        assertEquals("nothing is read while Echo plays", 0, fake.reads)
        w.echo = EchoNow(playing = false)
        w.look()
        assertEquals(chrome, w.media.value)
    }

    @Test
    fun echoPlayingForgetsHeldMedia() {
        var now = 0L
        val fake = FakeSessions(MediaSnapshot(listOf(chrome)))
        val w = watch(fake) { now }
        w.look()
        fake.snapshot = MediaSnapshot(listOf(chrome.copy(playing = false)))
        now = 1000
        w.look()
        assertFalse(w.media.value!!.playing)
        w.echo = EchoNow(playing = true)
        w.look()
        w.echo = EchoNow(playing = false)
        w.look()
        assertNull("paused media from before Echo played isn't brought back", w.media.value)
    }

    @Test
    fun buttonsGoToTheShownSession() {
        val fake = FakeSessions(MediaSnapshot(listOf(spotify)))
        val w = watch(fake)
        w.look()
        w.handle(MediaAction.Next)
        w.handle(MediaAction.Toggle)
        assertEquals(listOf(spotify.key to MediaAction.Next, spotify.key to MediaAction.Toggle), fake.controlled)
    }

    @Test
    fun toggleShowsAtOnce() {
        val fake = FakeSessions(MediaSnapshot(listOf(spotify)))
        val w = watch(fake)
        w.look()
        w.toggle() // queued for the thread, shown now
        assertFalse(w.media.value!!.playing)
    }

    @Test
    fun aFailingReadShowsNothingAndRecovers() {
        val fake = FakeSessions(MediaSnapshot(listOf(chrome)))
        val w = watch(fake)
        fake.fail = true
        w.look()
        assertNull(w.media.value)
        fake.fail = false
        w.look()
        assertEquals(chrome, w.media.value)
    }

    @Test
    fun noWindowsSessionsMeansNoThreadWork() {
        val w = OtherMediaWatch(open = { null }, ownApps = emptySet(), focus = {})
        w.start()
        Thread.sleep(100)
        assertNull(w.media.value)
        w.stop()
    }
}
