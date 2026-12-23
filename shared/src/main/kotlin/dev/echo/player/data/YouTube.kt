package dev.echo.player.data

import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.search.SearchExtractor
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.YoutubeStreamHelper
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class Track(
    val id: String,
    val title: String,
    val artist: String,
    val durationSec: Long,
    val thumbnail: String?,
)

class SearchPage internal constructor(
    val tracks: List<Track>,
    internal val extractor: SearchExtractor,
    internal val next: Page?,
) {
    val hasMore: Boolean get() = Page.isValid(next)
}

/**
 * Everything that talks to YouTube Music: song search and audio stream lookup.
 * All calls block on the network, so run them off the main thread.
 */
object YouTube {

    /** Between the artist and the title, as people type it: "-", "--", "–", "—". */
    val TITLE_DASH = Regex("""\s(?:-{1,3}|–|—)\s""")
    private const val FALLBACK_TTL_MS = 3 * 60 * 60 * 1000L
    private const val EXPIRY_MARGIN_MS = 10 * 60 * 1000L

    private data class CachedUrl(val url: String, val expiresAt: Long)

    private val audioUrls = ConcurrentHashMap<String, CachedUrl>()
    private val service get() = ServiceList.YouTube

    fun init(downloader: Downloader, locale: Locale = Locale.getDefault()) {
        val country = locale.country.ifBlank { "US" }
        NewPipe.init(downloader, Localization.fromLocale(locale), ContentCountry(country))
    }

    /**
     * Set once YouTube Music answered "no results" twice in a row to searches plain YouTube had
     * results for: that is how it says it isn't available in this country (Russia, for one).
     * From then on searches go straight to YouTube, without first waiting for that empty answer.
     */
    @Volatile
    internal var musicUnavailable = false
    private val musicMisses = java.util.concurrent.atomic.AtomicInteger()

    /**
     * Searches YouTube Music songs first. Where YouTube Music is unavailable it answers
     * "no results", so plain YouTube video search is the fallback.
     */
    fun search(query: String): SearchPage {
        if (!musicUnavailable) {
            val songs = runCatching { searchWith(query, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS) }
            val found = songs.getOrNull()
            if (found != null && found.tracks.isNotEmpty()) {
                musicMisses.set(0)
                return found
            }
            val videos = searchVideos(query)
            if (found != null && videos.tracks.isNotEmpty() && musicMisses.incrementAndGet() >= 2) {
                musicUnavailable = true
            }
            return videos
        }
        return searchVideos(query)
    }

    private fun searchVideos(query: String): SearchPage = try {
        searchWith(query, YoutubeSearchQueryHandlerFactory.VIDEOS)
    } catch (e: SearchExtractor.NothingFoundException) {
        // For some queries YouTube shows signed-out users only "Confirm your age: these
        // results may be inappropriate" instead of results, and NewPipe reports that as
        // nothing found. The same query with "music" added is not gated.
        if (query.contains(" music", ignoreCase = true)) throw e
        searchWith("$query music", YoutubeSearchQueryHandlerFactory.VIDEOS)
    }

    /**
     * Asks YouTube once, in the background, for what every later call needs first (its current
     * client versions), so the first search or track after launch doesn't wait for it.
     */
    fun warmUp() {
        runCatching { YoutubeParsingHelper.getClientVersion() }
        if (!musicUnavailable) runCatching { YoutubeParsingHelper.getYoutubeMusicClientVersion() }
    }

    private fun searchWith(query: String, filter: String): SearchPage {
        val extractor = service.getSearchExtractor(query, listOf(filter), "")
        extractor.fetchPage()
        val page = extractor.initialPage
        return filled(extractor, page.items.mapNotNull(::toTrack), page.nextPage)
    }

    /**
     * A page with long videos left out can come back nearly empty ("lofi" is mostly hour-long
     * streams): a few more pages are fetched at once so there is something to show.
     */
    private fun filled(extractor: SearchExtractor, first: List<Track>, firstNext: Page?): SearchPage {
        var tracks = first
        var next = firstNext
        var extra = 0
        while (tracks.size < FILL_TRACKS && Page.isValid(next) && extra < FILL_PAGES) {
            val more = try {
                extractor.getPage(next)
            } catch (_: SearchExtractor.NothingFoundException) {
                return SearchPage(tracks, extractor, null)
            }
            tracks = tracks + more.items.mapNotNull(::toTrack)
            next = more.nextPage
            extra++
        }
        return SearchPage(tracks, extractor, next)
    }

    /** At least this many results per page, fetching up to [FILL_PAGES] pages more for them. */
    private const val FILL_TRACKS = 8
    private const val FILL_PAGES = 3

    /**
     * What people search for that starts like [query], letter by letter ("blinding" → "the weeknd
     * blinding lights", "blinding lights slowed"…). YouTube Music's list comes first: it knows
     * songs and artists. Where it has nothing (rare words), YouTube's general list fills in.
     * Light and quick, fine to ask on every keystroke.
     */
    fun suggestions(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val music = runCatching { musicSuggestions(query) }.getOrDefault(emptyList())
        val all = music.ifEmpty { service.suggestionExtractor.suggestionList(query) }
        return all.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
    }

    private const val MUSIC_SUGGEST_URL =
        "https://music.youtube.com/youtubei/v1/music/get_search_suggestions?prettyPrint=false"
    private const val MUSIC_CLIENT_VERSION = "1.20251208.03.00"

    private fun musicSuggestions(query: String): List<String> {
        val localization = NewPipe.getPreferredLocalization()
        val country = NewPipe.getPreferredContentCountry()
        val body = org.json.JSONObject()
            .put("context", org.json.JSONObject().put("client", org.json.JSONObject()
                .put("clientName", "WEB_REMIX")
                .put("clientVersion", MUSIC_CLIENT_VERSION)
                .put("hl", localization.languageCode)
                .put("gl", country.countryCode)))
            .put("input", query)
        val headers = mapOf(
            "Content-Type" to listOf("application/json"),
            "Origin" to listOf("https://music.youtube.com"),
            "Referer" to listOf("https://music.youtube.com/"),
        )
        val response = NewPipe.getDownloader().post(MUSIC_SUGGEST_URL, headers, body.toString().toByteArray(), localization)
        if (response.responseCode() != 200) return emptyList()
        return parseMusicSuggestions(response.responseBody())
    }

    /** The text of every plain suggestion in YouTube Music's answer, in its order. */
    internal fun parseMusicSuggestions(json: String): List<String> {
        val sections = org.json.JSONObject(json).optJSONArray("contents") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)?.optJSONObject("searchSuggestionsSectionRenderer")
                ?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val runs = items.optJSONObject(j)?.optJSONObject("searchSuggestionRenderer")
                    ?.optJSONObject("suggestion")?.optJSONArray("runs") ?: continue
                out += (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text").orEmpty() }
            }
        }
        return out
    }

    fun more(previous: SearchPage): SearchPage {
        val page = try {
            previous.extractor.getPage(previous.next)
        } catch (_: SearchExtractor.NothingFoundException) {
            // The same banner on a later page: treat it as the end of the results.
            return SearchPage(emptyList(), previous.extractor, null)
        }
        return filled(previous.extractor, page.items.mapNotNull(::toTrack), page.nextPage)
    }

    /** Tracks YouTube considers similar to [id] (its "radio" mix), the seed first. */
    fun mix(id: String): List<Track> {
        val info = PlaylistInfo.getInfo(service, "https://www.youtube.com/watch?v=$id&list=RDAMVM$id")
        return info.relatedItems.mapNotNull(::toTrack)
    }

    /**
     * Direct URL of an audio-only stream of [id]: the best one, or a light one for a slow
     * connection (see [pickAudio]). Each quality is cached apart until shortly before it expires.
     *
     * About one link in four serves only the first minute of the audio ([stopsEarly]). With [whole]
     * it looks again, a few times, for one that serves it all: for links looked up ahead of time, and
     * for players that fetch the link themselves. Without it the first link is returned at once:
     * the audio cache starts from it and swaps it for a fresh one when it stops.
     */
    fun audioUrl(id: String, quality: AudioQuality = AudioQuality.High, whole: Boolean = false): String {
        val now = System.currentTimeMillis()
        val key = cacheKey(id, quality)
        audioUrls[key]?.takeIf { it.expiresAt > now && !(whole && stopsEarly(it.url)) }?.let { return it.url }

        var url = lookUpAudioUrl(id, quality)
        if (whole) {
            var tries = 1
            while (stopsEarly(url) && tries < WHOLE_TRIES) {
                url = lookUpAudioUrl(id, quality)
                tries++
            }
        }
        val expire = Regex("[?&]expire=(\\d+)").find(url)?.groupValues?.get(1)?.toLongOrNull()
        val expiresAt = (expire?.times(1000) ?: (now + FALLBACK_TTL_MS)) - EXPIRY_MARGIN_MS
        audioUrls[key] = CachedUrl(url, expiresAt)
        return url
    }

    private fun lookUpAudioUrl(id: String, quality: AudioQuality): String =
        runCatching { quickAudioUrl(id, quality) }.getOrNull() ?: fullAudioUrl(id, quality)

    /** Lookups [audioUrl] makes with `whole` at most, looking for a link that serves the whole audio. */
    internal const val WHOLE_TRIES = 4

    /**
     * True for a googlevideo link that answers 403 to any range ending past about the first minute
     * of the audio. YouTube marks them with experiment 52227522 in `fexp` (seen on every such link
     * in December 2026, on none of the others); the 403 itself is the real test.
     */
    fun stopsEarly(url: String): Boolean {
        val fexp = Regex("[?&]fexp=([^&]*)").find(url)?.groupValues?.get(1) ?: return false
        return java.net.URLDecoder.decode(fexp, Charsets.UTF_8).split(',').any { it == STOPS_EARLY_EXPERIMENT }
    }

    private const val STOPS_EARLY_EXPERIMENT = "52227522"

    private fun cacheKey(id: String, quality: AudioQuality) = "$id/${quality.name}"

    /** One audio stream on offer: its itag, its type ("audio/webm; codecs=opus"), its average bitrate. */
    internal data class AudioFormat(val itag: Int, val mimeType: String, val bitrate: Int) {
        val opus: Boolean get() = "opus" in mimeType
    }

    /**
     * The stream to fetch. High: the one with the highest bitrate. Light: the lowest that still
     * sounds like music (opus at ~50–70 kbit/s, itag 249/250), opus before AAC; the "ultra low"
     * ones under [MIN_LIGHT_BITRATE] are for phones on 2G. Without any decent one, the best there is.
     */
    internal fun pickAudio(formats: List<AudioFormat>, quality: AudioQuality): AudioFormat? {
        val best = formats.maxByOrNull { it.bitrate }
        if (quality == AudioQuality.High) return best
        val decent = formats.filter { it.bitrate >= MIN_LIGHT_BITRATE }
        return decent.filter { it.opus }.minByOrNull { it.bitrate }
            ?: decent.minByOrNull { it.bitrate }
            ?: best
    }

    /** Below this an audio stream sounds thin (YouTube's "ultra low" ones, ~30 kbit/s). */
    internal const val MIN_LIGHT_BITRATE = 40_000

    /**
     * The audio link from the one answer that carries it. NewPipe's full lookup ([fullAudioUrl])
     * asks YouTube five times in a row, for the page's details and comments too; this asks twice,
     * which on a slow mobile connection is seconds sooner. Null when the answer isn't what's
     * expected, and the full lookup takes over.
     */
    internal fun quickAudioUrl(id: String, quality: AudioQuality = AudioQuality.High): String? {
        val cpn = YoutubeParsingHelper.generateContentPlaybackNonce()
        val response = YoutubeStreamHelper.getVisionOsPlayerResponse(
            NewPipe.getPreferredContentCountry(), NewPipe.getPreferredLocalization(), id, cpn,
        )
        val status = response.getObject("playabilityStatus").getString("status")
        if (status != null && !status.equals("ok", ignoreCase = true)) return null
        if (response.getObject("videoDetails").getString("videoId") != id) return null
        val formats = response.getObject("streamingData").getArray("adaptiveFormats")
        val audio = (0 until formats.size).map { formats.getObject(it) }
            .filter { it.getString("mimeType", "").startsWith("audio/") && it.has("url") }
            // Dubbed tracks of the same video: only the original voice, like the full lookup.
            .filter { !it.has("audioTrack") || it.getObject("audioTrack").getBoolean("audioIsDefault", false) }
            // The same stream with its loud and quiet parts evened out: the plain one sounds as made.
            .filter { !it.getBoolean("isDrc", false) }
        val offered = audio.map {
            val bitrate = if (it.getInt("averageBitrate") > 0) it.getInt("averageBitrate") else it.getInt("bitrate")
            AudioFormat(it.getInt("itag"), it.getString("mimeType", ""), bitrate)
        }
        val chosen = pickAudio(offered, quality) ?: return null
        val format = audio[offered.indexOf(chosen)]
        val url = YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(id, format.getString("url"))
        return "$url&cpn=$cpn"
    }

    /** NewPipe's whole lookup of the video: slower, but it knows every way YouTube answers. */
    private fun fullAudioUrl(id: String, quality: AudioQuality): String {
        val info = StreamInfo.getInfo(service, "https://www.youtube.com/watch?v=$id")
        val streams = info.audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
        val offered = streams.map {
            AudioFormat(it.itag, "${it.format?.mimeType.orEmpty()}; codecs=${it.codec.orEmpty()}", if (it.averageBitrate > 0) it.averageBitrate else it.bitrate)
        }
        val chosen = pickAudio(offered, quality) ?: throw ExtractionException("У трека нет аудиопотока")
        return streams[offered.indexOf(chosen)].content
    }

    /** Forgets the links of [id], of every quality. */
    fun invalidate(id: String) {
        AudioQuality.entries.forEach { audioUrls.remove(cacheKey(id, it)) }
    }

    /** Longer than this isn't a song: it's left out of search, mixes and the wave. */
    const val MAX_TRACK_SEC = 9 * 60L

    private fun toTrack(item: InfoItem): Track? {
        if (item !is StreamInfoItem) return null
        if (item.duration <= 0) return null // live streams and premieres
        if (item.duration > MAX_TRACK_SEC) return null // films, streams recorded whole, hour-long mixes
        val id = runCatching { service.streamLHFactory.getId(item.url) }.getOrNull() ?: return null

        val uploader = item.uploaderName.orEmpty()
        var title = item.name
        var artist = uploader.removeSuffix(" - Topic")
        // Regular videos are usually titled "Artist - Title"; "Artist - Topic" channels are already clean.
        if (!uploader.endsWith(" - Topic")) {
            val parts = title.split(TITLE_DASH, limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                artist = parts[0].trim()
                title = parts[1].trim()
            }
        }

        return Track(
            id = id,
            title = cleanTitle(title),
            artist = artist,
            durationSec = item.duration,
            thumbnail = bestThumbnail(item.thumbnails),
        )
    }

    private val videoNoise = Regex(
        "\\s*[(\\[][^)\\]]*(official|video|audio|lyric|visuali[sz]er|клип|текст|видео|\\bhd\\b|\\b4k\\b)[^)\\]]*[)\\]]",
        RegexOption.IGNORE_CASE,
    )

    /** "Happy (Official Video)" → "Happy". Keeps things like "(slowed)" or "(feat. …)". */
    internal fun cleanTitle(title: String): String =
        title.replace(videoNoise, "").trim().ifEmpty { title }

    private fun bestThumbnail(images: List<Image>): String? {
        val url = images.maxByOrNull { it.width * it.height }?.url ?: return null
        // YouTube Music hands out 60px covers; its image server can serve any size.
        return if ("googleusercontent.com" in url || "ggpht.com" in url) {
            url.replace(Regex("=w\\d+-h\\d+.*$"), "=w544-h544-l90-rj")
        } else {
            url
        }
    }
}
