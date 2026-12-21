package dev.echo.player.data

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.util.Locale

/** Hits real YouTube Music. Run with: gradlew :shared:test */
class YouTubeLiveTest {

    companion object {
        private val client = OkHttpClient()

        @BeforeClass
        @JvmStatic
        fun setUp() {
            YouTube.init(OkHttpDownloader(client), Locale.forLanguageTag("ru-RU"))
        }
    }

    @Test
    fun cleansVideoNoiseFromTitles() {
        assertEquals("Happy", YouTube.cleanTitle("Happy (Official Video)"))
        assertEquals("Я свободен", YouTube.cleanTitle("Я свободен (Official video)"))
        assertEquals("Чародейка", YouTube.cleanTitle("Чародейка ( официальный видеоклип)"))
        assertEquals("порезы на руках (slowed)", YouTube.cleanTitle("порезы на руках (slowed)"))
        assertEquals("Get Lucky (feat. Pharrell)", YouTube.cleanTitle("Get Lucky (feat. Pharrell) [Official Audio]"))
    }

    @Test
    fun suggestsAsYouType() {
        val one = YouTube.suggestions("b")
        val more = YouTube.suggestions("blinding l")
        println("b → $one")
        println("blinding l → $more")
        assertTrue(one.size >= 3)
        assertTrue(more.any { it.contains("blinding lights", ignoreCase = true) })
        // YouTube Music knows little of a rare word; YouTube's general list still answers.
        println("фенибут → ${YouTube.suggestions("фенибут")}")
        assertTrue(YouTube.suggestions("  ").isEmpty())
    }

    @Test
    fun readsYouTubeMusicSuggestions() {
        val json = """{"contents":[{"searchSuggestionsSectionRenderer":{"contents":[
            {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"the weeknd "},{"text":"blinding lights","bold":true}]}}},
            {"historySuggestionRenderer":{}},
            {"searchSuggestionRenderer":{"suggestion":{"runs":[{"text":"blinding lights slowed"}]}}}
        ]}}]}"""
        assertEquals(listOf("the weeknd blinding lights", "blinding lights slowed"), YouTube.parseMusicSuggestions(json))
        assertEquals(emptyList<String>(), YouTube.parseMusicSuggestions("""{"responseContext":{}}"""))
    }

    /** Hour-long videos (soundtracks played whole, streams) show up for a game's name: they are left out. */
    @Test
    fun searchLeavesOutWhatIsTooLongToBeASong() {
        val page = YouTube.search("expedition 33 ost full soundtrack")
        assertTrue(page.tracks.isNotEmpty())
        assertTrue(page.tracks.joinToString { "${it.title} ${it.durationSec}" }, page.tracks.all { it.durationSec in 1..YouTube.MAX_TRACK_SEC })
    }

    /** YouTube puts a "may be inappropriate" warning over some searches; the results are still there. */
    @Test
    fun searchesPastYouTubesContentWarning() {
        val page = YouTube.search("SUA CAVALONA")
        println("found ${page.tracks.size}")
        page.tracks.take(5).forEach { println("  $it") }
        assertTrue(page.tracks.isNotEmpty())
        // And what it finds plays.
        assertTrue(YouTube.audioUrl(page.tracks.first().id).startsWith("http"))
    }

    @Test
    fun quickAudioLinkPlays() {
        val id = YouTube.search("Кино Группа крови").tracks.first().id
        val started = System.nanoTime()
        val url = YouTube.quickAudioUrl(id)
        println("quick audio link in ${(System.nanoTime() - started) / 1_000_000} ms")
        assertTrue(url != null && url.startsWith("https://"))
        client.newCall(
            Request.Builder().url(url!!)
                .header("User-Agent", OkHttpDownloader.USER_AGENT)
                .header("Range", "bytes=0-65535")
                .build()
        ).execute().use { assertEquals(206, it.code) }
    }

    /** The light stream is a different, smaller file than the best one, and it plays. */
    @Test
    fun lightAudioLinkPlays() {
        val id = YouTube.search("Кино Группа крови").tracks.first().id
        val high = YouTube.audioUrl(id, AudioQuality.High)
        val light = YouTube.audioUrl(id, AudioQuality.Light)
        fun itag(url: String) = Regex("[?&]itag=(\\d+)").find(url)?.groupValues?.get(1)
        fun size(url: String) = Regex("[?&]clen=(\\d+)").find(url)?.groupValues?.get(1)?.toLong()
        println("high itag ${itag(high)} ${size(high)} B, light itag ${itag(light)} ${size(light)} B")
        assertTrue(itag(high) != itag(light))
        assertTrue(size(light)!! < size(high)!!)
        // Each quality is remembered apart.
        assertEquals(light, YouTube.audioUrl(id, AudioQuality.Light))
        assertEquals(high, YouTube.audioUrl(id, AudioQuality.High))
        client.newCall(
            Request.Builder().url(light)
                .header("User-Agent", OkHttpDownloader.USER_AGENT)
                .header("Range", "bytes=0-65535")
                .build()
        ).execute().use { assertEquals(206, it.code) }
    }

    @Test
    fun searchesResolvesAndDownloadsAudio() {
        val page = YouTube.search("Кино Группа крови")
        println("found ${page.tracks.size}, more=${page.hasMore}")
        page.tracks.take(5).forEach { println("  $it") }
        assertTrue(page.tracks.isNotEmpty())

        val next = YouTube.more(page)
        println("page 2: ${next.tracks.size}")

        val mix = YouTube.mix(page.tracks.first().id)
        println("mix: ${mix.size} tracks")
        assertTrue(mix.size > 10)

        val track = page.tracks.first()
        // A megabyte runs past the first minute: a link that serves only that (see stopsEarly)
        // would answer 403, so ask for one that serves it all, as the app does.
        val url = YouTube.audioUrl(track.id, whole = true)
        println("audio url host: ${url.substringAfter("://").substringBefore('/')}")

        val started = System.nanoTime()
        val bytes = client.newCall(
            Request.Builder().url(url)
                .header("User-Agent", OkHttpDownloader.USER_AGENT)
                .header("Range", "bytes=0-1048575") // the app reads in ranged chunks too
                .build()
        ).execute().use { response ->
            println("http ${response.code}, type ${response.header("Content-Type")}")
            assertTrue(response.isSuccessful)
            response.body.bytes().size
        }
        val seconds = (System.nanoTime() - started) / 1e9
        println("downloaded ${bytes / 1024} KiB in %.1f s (%.0f KiB/s)".format(seconds, bytes / 1024 / seconds))
        assertTrue(bytes == 1_048_576)
    }

    @Test
    fun tellsLinksThatStopEarly() {
        val base = "https://rr3---sn-x.googlevideo.com/videoplayback?expire=1&itag=251"
        assertTrue(YouTube.stopsEarly("$base&fexp=51565116%2C52227522&c=VISIONOS"))
        assertTrue(YouTube.stopsEarly("$base&fexp=52227522"))
        assertTrue(!YouTube.stopsEarly("$base&fexp=51565115%2C52227521&c=VISIONOS"))
        assertTrue(!YouTube.stopsEarly("$base&fexp=522275221"))
        assertTrue(!YouTube.stopsEarly(base))
    }

    /**
     * About one link in four answers 403 past the first minute of the audio, and its `fexp` says so.
     * Each link is asked for its last bytes: that works exactly when it isn't marked.
     */
    @Test
    fun theMarkTellsWhichLinksServeTheWholeAudio() {
        val ids = YouTube.search("Земфира").tracks.take(3).map { it.id }
        var marked = 0
        var all = 0
        for (id in ids) for (quality in AudioQuality.entries) repeat(3) {
            val url = YouTube.quickAudioUrl(id, quality) ?: return@repeat
            val size = Regex("[?&]clen=(\\d+)").find(url)!!.groupValues[1].toLong()
            val end = client.newCall(
                Request.Builder().url(url)
                    .header("User-Agent", OkHttpDownloader.USER_AGENT)
                    .header("Range", "bytes=${size - 1000}-${size - 1}")
                    .build()
            ).execute().use { it.code }
            all++
            if (YouTube.stopsEarly(url)) marked++
            assertEquals("$id $quality: метка ${YouTube.stopsEarly(url)}, конец файла $end", YouTube.stopsEarly(url), end == 403)
        }
        println("$marked of $all links serve only the start")
        // Looked up for the whole track, the link serves it all.
        val whole = YouTube.audioUrl(ids.first(), whole = true)
        assertTrue(!YouTube.stopsEarly(whole))
    }
}
