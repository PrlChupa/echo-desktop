package dev.echo.desktop

import androidx.compose.runtime.mutableStateMapOf
import dev.echo.player.data.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** An artist as the catalog knows them. [songs] and [albums] are the catalog's; what plays is found on YouTube. */
data class CatalogArtist(val id: Long, val name: String, val picture: String?, val fans: Int)

data class CatalogAlbum(val id: Long, val title: String, val year: String?, val cover: String?, val single: Boolean, /** A small cover for the tiles. */ val thumb: String? = cover)

/**
 * Deezer's public catalog: who an artist is, their photo, popular songs and albums, without a key
 * or an account. Only the artist's name is sent. YouTube Music's own artist pages come without
 * songs and albums in the countries where it isn't available.
 */
class Catalog(private val get: (String) -> String) {
    constructor(client: OkHttpClient) : this({ url ->
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            r.body.string()
        }
    })

    fun artist(name: String): CatalogArtist? =
        pickArtist(name, parseArtists(get("$API/search/artist?limit=10&q=${java.net.URLEncoder.encode(name, Charsets.UTF_8)}")))

    fun popular(artist: CatalogArtist): List<SourceTrack> = parseTracks(get("$API/artist/${artist.id}/top?limit=10"))

    fun albums(artist: CatalogArtist): List<CatalogAlbum> = parseAlbums(get("$API/artist/${artist.id}/albums?limit=100"))

    fun tracks(album: CatalogAlbum): List<SourceTrack> = parseTracks(get("$API/album/${album.id}/tracks?limit=100"))

    companion object {
        private const val API = "https://api.deezer.com"

        /** The answer's list; Deezer says what went wrong with 200 OK and an "error" in it. */
        private fun data(json: String): List<JSONObject> {
            val root = JSONObject(json)
            root.optJSONObject("error")?.let { throw java.io.IOException("Deezer: ${it.optString("message")}") }
            val list = root.optJSONArray("data") ?: JSONArray()
            return (0 until list.length()).mapNotNull(list::optJSONObject)
        }

        private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).trim().ifEmpty { null }

        internal fun parseArtists(json: String): List<CatalogArtist> = data(json).mapNotNull { o ->
            CatalogArtist(
                id = o.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null,
                name = o.text("name") ?: return@mapNotNull null,
                // Without a photo Deezer links a grey stand-in, whose address has no picture id in it.
                picture = o.text("picture_xl")?.takeIf { "/artist//" !in it },
                fans = o.optInt("nb_fan"),
            )
        }

        internal fun parseTracks(json: String): List<SourceTrack> = data(json).mapNotNull { o ->
            SourceTrack(
                title = o.text("title") ?: return@mapNotNull null,
                artists = listOfNotNull(o.optJSONObject("artist")?.text("name")),
                durationSec = o.optLong("duration"),
            )
        }

        /** Newest first; the same album listed again (another edition of the same name) once. */
        internal fun parseAlbums(json: String): List<CatalogAlbum> = data(json).mapNotNull { o ->
            CatalogAlbum(
                id = o.optLong("id").takeIf { it > 0 } ?: return@mapNotNull null,
                title = o.text("title") ?: return@mapNotNull null,
                year = o.text("release_date")?.take(4)?.takeIf { it != "0000" },
                cover = o.text("cover_big") ?: o.text("cover_xl"),
                thumb = o.text("cover_medium") ?: o.text("cover_big") ?: o.text("cover_xl"),
                single = o.optString("record_type") == "single",
            )
        }.sortedByDescending { it.year.orEmpty() }.distinctBy { it.title.lowercase() to it.single }

        /**
         * Who among [found] is [name]: written the same, else the same in another alphabet
         * ("Кино" and "Kino"), the best known of them; null when nobody is close.
         */
        internal fun pickArtist(name: String, found: List<CatalogArtist>): CatalogArtist? {
            val same = found.filter { it.name.equals(name, ignoreCase = true) }
            if (same.isNotEmpty()) return same.maxBy { it.fans }
            val wanted = TrackMatch.normalize(name)
            return found.map { it to TrackMatch.similarity(wanted, TrackMatch.normalize(it.name)) }
                .filter { it.second >= 0.8 }
                .maxWithOrNull(compareBy({ it.second }, { it.first.fans }))?.first
        }
    }
}

/** An artist's page as it fills in. */
data class ArtistPage(
    val name: String,
    val picture: String? = null,
    val popular: List<Track> = emptyList(),
    val albums: List<CatalogAlbum> = emptyList(),
    /** Still looking for the songs. */
    val searching: Boolean = true,
    val failed: Boolean = false,
)

/** An album's songs found on YouTube so far, in the album's order; [total] once the catalog said how many there are. */
data class AlbumPage(val tracks: List<Track> = emptyList(), val total: Int = 0, val searching: Boolean = true, val failed: Boolean = false,
    /** The album as the catalog lists it, known long before the songs are found: what plays, null while looking. */
    val songs: List<Pair<SourceTrack, Track?>> = emptyList(),
)

/** What the catalog's songs turned out to be on YouTube, kept on disk: an album opened again is there at once. */
class MatchCache(private val file: java.io.File?) {
    private val map: MutableMap<String, Track> by lazy {
        val out = LinkedHashMap<String, Track>()
        runCatching {
            val root = JSONObject(file!!.readText())
            for (k in root.keys()) root.getJSONObject(k).let { o ->
                out[k] = Track(o.getString("id"), o.getString("title"), o.getString("artist"), o.getLong("sec"), o.optString("thumb").ifEmpty { null })
            }
        }
        out
    }

    private fun key(t: SourceTrack) = "${t.artists.joinToString(",")}|${t.title}|${t.durationSec}".lowercase()

    @Synchronized operator fun get(t: SourceTrack): Track? = map[key(t)]

    @Synchronized operator fun set(t: SourceTrack, found: Track) {
        map[key(t)] = found
        while (map.size > MAX) map.remove(map.keys.first())
    }

    @Synchronized fun save() {
        val to = file ?: return
        val root = JSONObject()
        map.forEach { (k, t) -> root.put(k, JSONObject().put("id", t.id).put("title", t.title).put("artist", t.artist).put("sec", t.durationSec).put("thumb", t.thumbnail.orEmpty())) }
        runCatching {
            to.parentFile?.mkdirs()
            val tmp = java.io.File(to.path + ".tmp")
            tmp.writeText(root.toString())
            java.nio.file.Files.move(tmp.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object { const val MAX = 3000 }
}

/**
 * Artists and albums opened in this session. Songs are looked up a few at a time and shown as they
 * are found; going back to a page shows it at once. A page that failed is tried again when reopened.
 */
class Artists(
    private val scope: CoroutineScope,
    private val catalog: Catalog,
    /** Blocks on the network. */
    private val search: (String) -> List<Track>,
    private val known: MatchCache = MatchCache(null),
) {
    private val pages = mutableStateMapOf<String, ArtistPage>()
    private val albumPages = mutableStateMapOf<Long, AlbumPage>()

    fun page(name: String): ArtistPage? = pages[key(name)]
    fun album(id: Long): AlbumPage? = albumPages[id]

    private fun key(name: String) = name.trim().lowercase()

    /** Starts filling the page of [name], unless it's there or on its way. Call on the UI thread. */
    fun open(name: String) {
        val key = key(name)
        if (pages[key]?.failed == false) return
        pages[key] = ArtistPage(name)
        scope.launch {
            val artist = runCatching { withContext(Dispatchers.IO) { catalog.artist(name) } }.getOrNull()
            if (artist == null) return@launch withoutCatalog(key, name)
            pages[key] = ArtistPage(artist.name, artist.picture)
            coroutineScope {
                val top = async(Dispatchers.IO) { runCatching { catalog.popular(artist) }.getOrDefault(emptyList()) }
                val albums = async(Dispatchers.IO) { runCatching { catalog.albums(artist) }.getOrDefault(emptyList()) }
                launch { albums.await().let { all -> pages[key] = pages.getValue(key).copy(albums = all) } }
                val songs = top.await()
                if (songs.isEmpty()) {
                    val found = byName(artist.name)
                    pages[key] = pages.getValue(key).copy(popular = found, searching = false)
                } else {
                    find(songs) { found -> pages[key] = pages.getValue(key).copy(popular = found.filterNotNull().distinctBy { it.id }) }
                    pages[key] = pages.getValue(key).copy(searching = false)
                }
            }
        }
    }

    /** The catalog doesn't know them, or doesn't answer: at least their songs, straight from the search. */
    private suspend fun withoutCatalog(key: String, name: String) {
        val found = byName(name)
        pages[key] = ArtistPage(name, popular = found, searching = false, failed = found.isEmpty())
    }

    private suspend fun byName(name: String): List<Track> = withContext(Dispatchers.IO) {
        runCatching { search(name) }.getOrDefault(emptyList())
            .filter { TrackMatch.artistSimilarity(listOf(name), it) >= 0.8 }
            .take(10)
    }

    fun openAlbum(album: CatalogAlbum) {
        if (albumPages[album.id]?.failed == false) return
        albumPages[album.id] = AlbumPage()
        scope.launch {
            val songs = runCatching { withContext(Dispatchers.IO) { catalog.tracks(album) } }.getOrNull()
            if (songs.isNullOrEmpty()) {
                albumPages[album.id] = AlbumPage(searching = false, failed = true)
                return@launch
            }
            albumPages[album.id] = AlbumPage(total = songs.size, songs = songs.map { it to null })
            find(songs) { found ->
                albumPages[album.id] = albumPages.getValue(album.id).copy(tracks = found.filterNotNull().distinctBy { it.id }, songs = songs.zip(found))
            }
            val page = albumPages.getValue(album.id)
            albumPages[album.id] = page.copy(searching = false, failed = page.tracks.isEmpty())
        }
    }

    /**
     * Looks [songs] up, several at once, telling after each what is found so far, in their order.
     * What was found before (another day too) is told at once.
     */
    private suspend fun find(songs: List<SourceTrack>, onFound: (List<Track?>) -> Unit) = coroutineScope {
        val found = songs.map { known[it] }.toMutableList()
        onFound(found.toList())
        val gate = Semaphore(PARALLEL)
        val tell = Mutex()
        songs.indices.filter { found[it] == null }.map { i ->
            launch(Dispatchers.IO) {
                val match = gate.withPermit {
                    runCatching { matchTracks(listOf(songs[i]), search) }
                        .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                        .getOrNull()?.firstOrNull()
                } ?: return@launch
                known[songs[i]] = match
                tell.withLock {
                    found[i] = match
                    val now = found.toList()
                    withContext(this@Artists.scope.coroutineContext.minusKey(kotlinx.coroutines.Job)) { onFound(now) }
                }
            }
        }.joinAll()
        withContext(Dispatchers.IO) { known.save() }
    }

    private companion object {
        /** Searches at once: quick, but not so many that YouTube takes us for a robot. */
        const val PARALLEL = 6
    }
}

/** The first of the artists a track names: "Macklemore, Ryan Lewis" opens Macklemore. */
fun artistToOpen(track: Track): String = LyricsQuery.of(track).primaryArtist
