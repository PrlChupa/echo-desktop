package dev.echo.desktop

import dev.echo.player.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The artist page: whom the catalog means, its songs found on YouTube, and what is left without it. */
class ArtistsTest {
    private val scope = CoroutineScope(Dispatchers.Default)

    private fun answer(url: String): String = when {
        "/search/artist" in url -> """{"data":[
            {"id":1,"name":"Kino","picture_xl":"https://x/artist//1000.jpg","nb_fan":900},
            {"id":2,"name":"Кино","picture_xl":"https://x/artist/ab/1000.jpg","nb_fan":500},
            {"id":3,"name":"Кино","picture_xl":"https://x/artist/cd/1000.jpg","nb_fan":3}]}"""
        "/top" in url -> """{"data":[
            {"title":"Группа крови","duration":285,"artist":{"name":"Кино"}},
            {"title":"Такой песни нет","duration":100,"artist":{"name":"Кино"}}]}"""
        "/albums" in url -> """{"data":[
            {"id":10,"title":"Ночь","release_date":"1986-01-01","record_type":"album","cover_xl":"c"},
            {"id":11,"title":"Звезда","release_date":"1989-01-01","record_type":"album","cover_xl":"c"},
            {"id":12,"title":"звезда","release_date":"1989-01-01","record_type":"album","cover_xl":"c"},
            {"id":13,"title":"Атаман","release_date":"2012-01-01","record_type":"single","cover_xl":null}]}"""
        "/album/11/tracks" in url -> """{"data":[{"title":"Группа крови","duration":285,"artist":{"name":"Кино"}}]}"""
        else -> error(url)
    }

    private val blood = Track("yt1", "Группа крови", "Кино", 286, null)
    private fun search(q: String): List<Track> = if ("Группа" in q || q == "Кино") listOf(blood) else emptyList()

    private fun until(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) { assertTrue("не дождался", System.currentTimeMillis() < end); Thread.sleep(10) }
    }

    @Test
    fun picksTheSameNameWithMostFans() {
        val found = Catalog.parseArtists(answer("/search/artist"))
        assertEquals(2L, Catalog.pickArtist("кино", found)?.id)
        assertNull("чужой исполнитель", Catalog.pickArtist("Король и Шут", found))
        assertNull("серая заглушка вместо фото", found.first { it.id == 1L }.picture)
    }

    @Test
    fun albumsNewestFirstWithoutTwins() {
        val albums = Catalog.parseAlbums(answer("/albums"))
        assertEquals(listOf(13L, 11L, 10L), albums.map { it.id })
        assertEquals(listOf("2012", "1989", "1986"), albums.map { it.year })
        assertTrue(albums.first().single)
    }

    @Test
    fun pageShowsWhatYouTubeHas() {
        val artists = Artists(scope, Catalog(::answer), ::search)
        artists.open("Кино")
        until { artists.page("кино")?.let { !it.searching && it.albums.isNotEmpty() } == true }
        val page = artists.page("Кино")!!
        assertEquals(listOf("yt1"), page.popular.map { it.id })
        assertFalse(page.failed)
        val album = page.albums.first { it.id == 11L }
        artists.openAlbum(album)
        until { artists.album(11L)?.searching == false }
        assertEquals(listOf("yt1"), artists.album(11L)!!.tracks.map { it.id })
    }

    /** The album is listed before its songs are found; opened after a restart, nothing is searched again. */
    @Test
    fun albumIsListedAtOnceAndRemembered() {
        val file = java.io.File.createTempFile("matches", ".json").apply { delete() }
        try {
            val gate = java.util.concurrent.CountDownLatch(1)
            val album = CatalogAlbum(11, "Звезда", "1989", null, false)
            val first = Artists(scope, Catalog(::answer), { gate.await(); search(it) }, MatchCache(file))
            first.openAlbum(album)
            until { first.album(11L)?.songs?.size == 1 }
            assertEquals("Группа крови", first.album(11L)!!.songs.single().first.title)
            assertNull(first.album(11L)!!.songs.single().second)
            gate.countDown()
            until { first.album(11L)?.searching == false }
            assertEquals("yt1", first.album(11L)!!.songs.single().second?.id)

            val again = Artists(scope, Catalog(::answer), { error("искать незачем") }, MatchCache(file))
            again.openAlbum(album)
            until { again.album(11L)?.searching == false }
            assertEquals(listOf(blood), again.album(11L)!!.tracks)
        } finally {
            file.delete()
        }
    }

    @Test
    fun withoutCatalogTheSearchAnswers() {
        val artists = Artists(scope, Catalog { throw java.io.IOException("offline") }, ::search)
        artists.open("Кино")
        until { artists.page("Кино")?.searching == false }
        assertEquals(listOf("yt1"), artists.page("Кино")!!.popular.map { it.id })

        artists.open("Никто")
        until { artists.page("Никто")?.searching == false }
        assertTrue(artists.page("Никто")!!.failed)
    }

    @Test
    fun deezerErrorIsAnError() {
        val refused = runCatching { Catalog.parseTracks("""{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}""") }
        assertTrue(refused.isFailure)
    }
}
