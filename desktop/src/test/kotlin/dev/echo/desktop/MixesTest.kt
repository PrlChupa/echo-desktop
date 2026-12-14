package dev.echo.desktop

import dev.echo.player.data.Library
import dev.echo.player.data.PlayStat
import dev.echo.player.data.Track
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class MixesTest {

    private val now = 1_800_000_000_000L

    private fun track(id: String, artist: String, title: String = "Song $id", duration: Long = 200) =
        Track(id, title, artist, duration, "https://i.example/$id.jpg")

    private fun stat(track: Track, plays: Int, skips: Int = 0, ago: Long = 0) =
        PlayStat(track, plays, skips, now - ago)

    @Test
    fun primaryArtistDropsFeaturingAndChannelSuffixes() {
        assertEquals("Кино", MixMaker.primaryArtist("Кино, Земфира"))
        assertEquals("Кино", MixMaker.primaryArtist("Кино - Topic"))
        assertEquals("Adele", MixMaker.primaryArtist("AdeleVEVO"))
        assertEquals("Drake", MixMaker.primaryArtist("Drake feat. Rihanna"))
        assertEquals("AC/DC", MixMaker.primaryArtist("AC/DC"))
        assertEquals(MixMaker.artistKey("Кино"), MixMaker.artistKey("КИНО - Topic"))
    }

    @Test
    fun tooLittleHistoryMakesNoMixes() {
        assertTrue(MixMaker.clusters(emptyList(), emptyList(), now).isEmpty())
        // Two liked tracks are not enough.
        val stats = listOf(stat(track("a", "A"), 5), stat(track("b", "A"), 5))
        assertTrue(MixMaker.clusters(stats, emptyList(), now).isEmpty())
        // Three tracks heard once each by three artists: nobody stands out enough to lead a mix.
        val thin = listOf(stat(track("a", "A"), 1), stat(track("b", "B"), 1), stat(track("c", "C"), 1))
        assertTrue(MixMaker.clusters(thin, emptyList(), now).isEmpty())
    }

    @Test
    fun clustersFollowTheMostListenedArtists() {
        val stats = listOf(
            stat(track("k1", "Кино"), 10), stat(track("k2", "Кино - Topic"), 4),
            stat(track("z1", "Земфира"), 6),
            stat(track("s1", "Сплин"), 3),
        )
        val clusters = MixMaker.clusters(stats, emptyList(), now)
        assertEquals(listOf("Кино", "Земфира", "Сплин"), clusters.map { it.artists.first() })
        // The best liked track comes first: it seeds the mix and draws the cover.
        assertEquals(listOf("k1", "k2"), clusters[0].tracks.map { it.id })
    }

    @Test
    fun favoritesCountExtraAndSkipsAgainst() {
        val stats = listOf(
            stat(track("a1", "A"), 3), stat(track("a2", "A"), 0, skips = 4),
            stat(track("b1", "B"), 2),
        )
        val favorite = track("c1", "C")
        val clusters = MixMaker.clusters(stats, listOf(favorite), now)
        // C: one favorite (4) beats B (2); A's skips (3 - 6) drop it below the line.
        assertEquals(listOf("C", "B"), clusters.map { it.artists.first() })
        // The mostly skipped track is never in a mix.
        assertFalse(clusters.flatMap { it.tracks }.any { it.id == "a2" })
    }

    @Test
    fun atMostFiveMixesAndQuieterArtistsJoinThem() {
        val stats = (1..9).map { stat(track("t$it", "Artist$it"), 20 - it) } +
            (10..13).map { stat(track("t$it", "Quiet$it"), 1, ago = 60L * 24 * 60 * 60 * 1000) }
        val clusters = MixMaker.clusters(stats, emptyList(), now)
        assertEquals(MixMaker.MAX_MIXES, clusters.size)
        assertEquals((1..5).map { "Artist$it" }, clusters.map { it.artists.first() })
        // Everyone heard enough lands in some mix, a mix has a few names, no artist is in two.
        val all = clusters.flatMap { it.artists }
        assertEquals(all.size, all.toSet().size)
        assertTrue("Artist6" in all && "Quiet13" in all)
        assertTrue(clusters.all { it.artists.size <= 1 + MixMaker.MAX_EXTRA_ARTISTS })
    }

    @Test
    fun interleaveStartsFamiliarAndSpreadsOwnTracks() {
        val own = (1..3).map { track("o$it", "A") }
        val found = (1..9).map { track("f$it", "B") }
        val mix = MixMaker.interleave(own, found)
        assertEquals(12, mix.size)
        assertEquals("o1", mix.first().id)
        val positions = own.map { o -> mix.indexOfFirst { it.id == o.id } }
        assertEquals(listOf(0, 4, 8), positions)
        assertEquals(found, MixMaker.interleave(emptyList(), found))
        assertEquals(own, MixMaker.interleave(own, emptyList()))
    }

    @Test
    fun assembleMixesOwnAndDiscoveriesWithoutRepeats() {
        val own = (1..20).map { track("o$it", "A") }
        val cluster = MixCluster(listOf("A"), own)
        val found = listOf(
            // Within the first [MixMaker.MIX_DEPTH] of each, where they'd be picked if allowed.
            listOf(track("o2", "A"), track("short", "X", duration = 20)) + (1..20).map { track("x$it", "X") },
            listOf(track("dup", "Y", title = "Song x1 (Official Video)"), track("bad", "Y")) + (1..20).map { track("y$it", "Y") },
        )
        val mix = MixMaker.assemble(cluster, found, avoid = setOf("bad"), random = Random(1))
        assertEquals("o1", mix.first().id)
        assertEquals(mix.size, mix.map { it.id }.toSet().size)
        assertTrue(mix.size in 25..MixMaker.MAX_SIZE)
        assertEquals(MixMaker.OWN_MAX, mix.count { it.id.startsWith("o") })
        // "o2" is the listener's own and comes once at most (ids are unique above).
        assertFalse(mix.any { it.id == "short" || it.id == "bad" })
        // "Song x1 (Official Video)" is the same song as "Song x1": only one of them.
        assertFalse(mix.any { it.id == "dup" } && mix.any { it.id == "x1" })
        assertTrue(mix.any { it.id.startsWith("x") } && mix.any { it.id.startsWith("y") })
        // The same day's random gives the same mix.
        assertEquals(mix, MixMaker.assemble(cluster, found, setOf("bad"), Random(1)))
    }

    @Test
    fun withoutDiscoveriesAMixIsTheListenersOwnTracks() {
        val own = (1..5).map { track("o$it", "A") }
        assertEquals(own, MixMaker.assemble(MixCluster(listOf("A"), own), emptyList(), emptySet(), Random(1)))
    }

    @Test
    fun dayFileRoundTripsAndExpires() {
        val day = LocalDate.of(2026, 12, 14)
        val mixes = listOf(Mix(listOf("Кино", "Сплин"), listOf(track("a", "Кино"), track("b", "Сплин")), track("a", "Кино")))
        val json = JSONObject(MixMaker.toJson(day, mixes).toString())
        assertEquals(mixes, MixMaker.fromJson(json, day))
        assertNull(MixMaker.fromJson(json, day.plusDays(1)))
        assertNull(MixMaker.fromJson(JSONObject("{}"), day))
    }

    private fun library(): Library {
        val lib = Library(File.createTempFile("library", ".json").apply { delete() })
        listOf("k1" to "Кино", "k2" to "Кино", "z1" to "Земфира", "z2" to "Земфира").forEach { (id, artist) ->
            repeat(if (artist == "Кино") 4 else 3) { lib.recordListen(track(id, artist), completed = true, skipped = false) }
        }
        return lib
    }

    @Test
    fun storeMakesMixesOnceADayAndKeepsThem() = runBlocking {
        val file = File.createTempFile("mixes", ".json").apply { delete() }
        val lib = library()
        var day = LocalDate.of(2026, 12, 14)
        val calls = AtomicInteger()
        val fetch: suspend (String) -> List<Track> = { seed ->
            calls.incrementAndGet()
            (1..20).map { track("$seed-$it-${day.dayOfMonth}", "Other") }
        }
        val store = MixStore(file, lib, today = { day }, fetch = fetch)
        store.refresh()
        val first = store.mixes.value
        assertNotNull(first)
        assertEquals(listOf("Кино", "Земфира"), first!!.map { it.artists.first() })
        assertTrue(first.all { it.tracks.size >= 20 })
        assertTrue(file.exists())
        val fetched = calls.get()
        assertTrue(fetched > 0)

        // Same day, a fresh start: read from the file, nothing fetched.
        val again = MixStore(file, lib, today = { day }, fetch = fetch)
        again.refresh()
        assertEquals(first, again.mixes.value)
        assertEquals(fetched, calls.get())

        // The next day they are made anew.
        day = day.plusDays(1)
        again.refresh()
        assertTrue(calls.get() > fetched)
        assertTrue(again.mixes.value!!.first().tracks.any { it.id.endsWith("-15") })
    }

    @Test
    fun aDayFileOfAnotherLibraryIsNotUsed() = runBlocking {
        val file = File.createTempFile("mixes", ".json").apply { delete() }
        val day = LocalDate.of(2026, 12, 14)
        val stranger = listOf(Mix(listOf("X"), listOf(track("x", "X")), track("x", "X")))
        file.writeText(MixMaker.toJson(day, stranger).toString())
        val store = MixStore(file, library(), today = { day }, fetch = { emptyList() })
        store.refresh()
        assertEquals(listOf("Кино", "Земфира"), store.mixes.value!!.map { it.artists.first() })
    }

    @Test
    fun offlineStoreFallsBackToOwnTracksAndDoesNotSave() = runBlocking {
        val file = File.createTempFile("mixes", ".json").apply { delete() }
        val store = MixStore(file, library(), today = { LocalDate.of(2026, 12, 14) }, fetch = { error("offline") })
        store.refresh()
        val mixes = store.mixes.value!!
        assertEquals(2, mixes.size)
        assertEquals(listOf("k1", "k2"), mixes[0].tracks.map { it.id }.sorted())
        assertFalse(file.exists())
    }

    @Test
    fun emptyLibraryHasNoMixes() = runBlocking {
        val file = File.createTempFile("mixes", ".json").apply { delete() }
        val lib = Library(File.createTempFile("library", ".json").apply { delete() })
        val store = MixStore(file, lib, fetch = { error("must not fetch") })
        store.refresh()
        assertEquals(emptyList<Mix>(), store.mixes.value)
    }
}
