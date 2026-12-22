package dev.echo.desktop

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import dev.echo.player.data.Library
import dev.echo.player.data.PlayStat
import dev.echo.player.data.Track
import dev.echo.player.data.YouTube
import dev.echo.player.data.toJson
import dev.echo.player.data.toTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes

// ---------------------------------------------------------------------------------------------
// What a mix is and how it's made
// ---------------------------------------------------------------------------------------------

/** One of the listener's mixes: who it's built around and its tracks. [cover] is the track its tile is drawn from. */
data class Mix(val artists: List<String>, val tracks: List<Track>, val cover: Track?)

/** Artists the listener keeps coming back to, and their tracks, best liked first: one mix's worth of their own music. */
data class MixCluster(val artists: List<String>, val tracks: List<Track>) {
    /** What the mix's discoveries grow from: a few of the best liked tracks, picked anew each time by [random]. */
    fun seeds(random: Random): List<Track> = tracks.take(MixMaker.SEED_POOL).shuffled(random).take(MixMaker.SEEDS)
}

/** The pure part of the mixes: grouping what is listened to, putting a mix together, the saved file. */
internal object MixMaker {
    const val MAX_MIXES = 5
    const val SEEDS = 3
    /** The seeds are drawn from this many of the best liked tracks, so each build discovers something else. */
    const val SEED_POOL = 8
    /** Fewer liked tracks than this and there is nothing to make mixes from yet. */
    const val MIN_TRACKS = 3
    /** An artist leads a mix from this much liking: two plays, or one favorite. */
    const val MIN_ARTIST_SCORE = 2.0
    /** Besides the lead, a mix takes in up to this many less-heard artists. */
    const val MAX_EXTRA_ARTISTS = 3
    const val FAVORITE_WEIGHT = 4.0
    const val SKIP_WEIGHT = 1.5
    const val RECENT_MS = 30L * 24 * 60 * 60 * 1000
    const val OLD_FACTOR = 0.6
    /** The listener's own tracks in a mix: the best liked, then a few others of the cluster. */
    const val OWN_TOP = 6
    const val OWN_MAX = 12
    const val TARGET_SIZE = 30
    const val MAX_SIZE = 40
    const val MIX_DEPTH = 25
    const val MIN_DURATION = 60L
    const val MAX_DURATION = 600L

    private val topic = Regex("\\s*-\\s*topic\\s*$", RegexOption.IGNORE_CASE)
    private val vevo = Regex("vevo\\s*$", RegexOption.IGNORE_CASE)
    private val separators = Regex("\\s*(?:,|;|\\bfeat\\.?(?=\\s)|\\bft\\.|\\bfeaturing\\b)\\s*", RegexOption.IGNORE_CASE)
    private val nonWord = Regex("[^\\p{L}\\p{N}]+")

    /** "Кино, Земфира" → "Кино"; "Кино - Topic" → "Кино"; "KinoVEVO" → "Kino". */
    fun primaryArtist(artist: String): String {
        val first = artist.split(separators).firstOrNull { it.isNotBlank() } ?: artist
        return first.replace(topic, "").replace(vevo, "").trim().ifEmpty { artist.trim() }
    }

    fun artistKey(artist: String): String = primaryArtist(artist).lowercase().replace(nonWord, "")

    /** Tracks the listener mostly skips. They never come back in a mix (unless they're favorites). */
    fun disliked(stats: Collection<PlayStat>): Set<String> =
        stats.filter { it.skips >= 2 && it.skips > it.plays * 2 }.mapTo(HashSet()) { it.track.id }

    private fun trackScore(stat: PlayStat, now: Long): Double {
        val raw = stat.plays - SKIP_WEIGHT * stat.skips
        return raw * if (now - stat.lastPlayed < RECENT_MS) 1.0 else OLD_FACTOR
    }

    /**
     * Groups what the listener likes by artist into up to [MAX_MIXES] clusters. The artists
     * heard most (plays, favorites counting extra, skips counting against) each lead one;
     * those heard less join them in turn, so each mix still has a few names.
     * Empty while there is too little history to make a mix of.
     */
    fun clusters(stats: Collection<PlayStat>, favorites: List<Track>, now: Long): List<MixCluster> {
        val tracks = LinkedHashMap<String, Track>()
        val scores = HashMap<String, Double>()
        for (s in stats) {
            tracks[s.track.id] = s.track
            scores[s.track.id] = trackScore(s, now)
        }
        for (f in favorites) {
            tracks.putIfAbsent(f.id, f)
            scores[f.id] = (scores[f.id] ?: 0.0) + FAVORITE_WEIGHT
        }
        val favoriteIds = favorites.mapTo(HashSet()) { it.id }
        val bad = disliked(stats) - favoriteIds

        class Artist(val key: String) {
            var score = 0.0
            val liked = ArrayList<Pair<Track, Double>>()
        }
        val artists = LinkedHashMap<String, Artist>()
        for ((id, track) in tracks) {
            val key = artistKey(track.artist)
            if (key.isEmpty()) continue
            val score = scores[id] ?: 0.0
            val artist = artists.getOrPut(key) { Artist(key) }
            artist.score += score
            if (score > 0 && id !in bad) artist.liked += track to score
        }
        if (artists.values.sumOf { it.liked.size } < MIN_TRACKS) return emptyList()

        val ranked = artists.values
            .filter { it.liked.isNotEmpty() && it.score > 0 }
            .sortedWith(compareByDescending<Artist> { it.score }.thenBy { it.key })
        val leads = ranked.filter { it.score >= MIN_ARTIST_SCORE }.take(MAX_MIXES)
        if (leads.isEmpty()) return emptyList()

        val groups = leads.map { mutableListOf(it) }
        var turn = 0
        for (artist in ranked) {
            if (artist in leads) continue
            // Round the clusters, skipping full ones; stop when all are full.
            val open = groups.indices.map { (turn + it) % groups.size }.firstOrNull { groups[it].size <= MAX_EXTRA_ARTISTS } ?: break
            groups[open] += artist
            turn = open + 1
        }

        return groups.map { group ->
            val liked = group.flatMap { it.liked }.sortedWith(compareByDescending<Pair<Track, Double>> { it.second }.thenBy { it.first.id })
            MixCluster(
                artists = group.map { a -> primaryArtist(a.liked.maxBy { it.second }.first.artist) },
                tracks = liked.map { it.first }.distinctBy { it.id },
            )
        }
    }

    private val brackets = Regex("[(\\[{][^)\\]}]*[)\\]}]")
    private val noise = Regex(
        "\\b(official|video|audio|lyrics?|music video|hd|4k|клип|текст песни|премьера)\\b",
        RegexOption.IGNORE_CASE,
    )

    /** "Перемен (Official Video)" and "Перемен [HD]" are the same song. */
    fun titleKey(track: Track): String =
        track.title.lowercase().replace(brackets, " ").replace(noise, " ").replace(nonWord, " ").trim()

    /**
     * Spreads the listener's [own] tracks evenly through what was [found], starting with the
     * first own one (the familiar track the cover is drawn from). No track comes twice.
     */
    fun interleave(own: List<Track>, found: List<Track>): List<Track> {
        if (own.isEmpty()) return found.distinctBy { it.id }
        val total = own.size + found.size
        val step = total.toDouble() / own.size
        val out = ArrayList<Track>(total)
        var o = 0
        var f = 0
        for (pos in 0 until total) {
            val ownTurn = o < own.size && (pos >= (o * step).toInt() || f >= found.size)
            if (ownTurn) out += own[o++] else out += found[f++]
        }
        return out.distinctBy { it.id }
    }

    /**
     * One mix: the cluster's own tracks and discoveries from the [found] YouTube mixes of its
     * seeds, taken in turns so each seed is heard, without repeats, the disliked ([avoid]) or
     * tracks too short or too long to be songs. Without discoveries it is the listener's own tracks.
     */
    fun assemble(cluster: MixCluster, found: List<List<Track>>, avoid: Set<String>, random: Random): List<Track> {
        // The cluster's own tracks are already free of the disliked ([clusters] drops them).
        val ownAll = cluster.tracks
        val discoveries = found.map { list -> list.take(MIX_DEPTH).shuffled(random) }.filter { it.isNotEmpty() }
        if (discoveries.isEmpty()) return ownAll.take(MAX_SIZE)

        val rest = ownAll.drop(OWN_TOP).shuffled(random).take(OWN_MAX - OWN_TOP)
        val own = ownAll.take(OWN_TOP).let { top -> top.take(1) + (top.drop(1) + rest).shuffled(random) }
        val seenIds = HashSet<String>().apply { cluster.tracks.forEach { add(it.id) } }
        val seenTitles = HashSet<String>().apply { own.forEach { add(titleKey(it)) } }
        val wanted = (TARGET_SIZE - own.size).coerceAtLeast(TARGET_SIZE / 2)
        val picked = ArrayList<Track>()
        val iterators = discoveries.map { it.iterator() }
        while (picked.size < wanted && iterators.any { it.hasNext() }) {
            for (it in iterators) {
                if (picked.size >= wanted) break
                if (!it.hasNext()) continue
                val track = it.next()
                val key = titleKey(track)
                if (track.id in seenIds || track.id in avoid || key in seenTitles) continue
                if (track.durationSec !in MIN_DURATION..MAX_DURATION) continue
                seenIds += track.id
                seenTitles += key
                picked += track
            }
        }
        return interleave(own, picked).take(MAX_SIZE)
    }

    fun toJson(madeAt: Long, seed: Long, mixes: List<Mix>): JSONObject = JSONObject()
        .put("version", 2)
        .put("madeAt", madeAt)
        .put("seed", seed)
        .put("mixes", JSONArray(mixes.map { mix ->
            JSONObject()
                .put("artists", JSONArray(mix.artists))
                .put("cover", mix.cover?.toJson() ?: JSONObject.NULL)
                .put("tracks", JSONArray(mix.tracks.map { it.toJson() }))
        }))

    /** The saved mixes, however old (older daily files, with a "date", too), or null if they can't be read. */
    fun fromJson(json: JSONObject): List<Mix>? = runCatching {
        val mixes = json.getJSONArray("mixes")
        List(mixes.length()) { i ->
            val o = mixes.getJSONObject(i)
            val artists = o.getJSONArray("artists")
            val tracks = o.getJSONArray("tracks")
            Mix(
                artists = List(artists.length()) { artists.getString(it) },
                tracks = List(tracks.length()) { tracks.getJSONObject(it).toTrack() },
                cover = if (o.isNull("cover")) null else o.getJSONObject("cover").toTrack(),
            )
        }
    }.getOrNull()
}

/**
 * The listener's mixes for one library, kept in [file]. Each build is a new generation: other
 * seeds, another order, other discoveries. Mixes are made anew at every start (the saved ones
 * show meanwhile) and again once they are an hour old. Until the discoveries arrive a mix is the
 * listener's own tracks, but only if nothing was there before; if they can't be fetched the mixes
 * already shown stay, and making them is tried again a little later.
 */
class MixStore(
    private val file: File,
    internal val library: Library,
    private val clock: () -> Long = System::currentTimeMillis,
    private val fetch: suspend (seedId: String) -> List<Track> = { YouTube.mix(it) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val _mixes = MutableStateFlow<List<Mix>?>(null)
    /** Null until first looked at; empty when there is too little history for a mix. */
    val mixes: StateFlow<List<Mix>?> = _mixes.asStateFlow()

    private val busy = AtomicBoolean(false)
    /** When the mixes shown were made in this run; null until then (the saved ones don't count). */
    @Volatile private var madeAt: Long? = null
    @Volatile private var lastFailure = 0L

    private fun fresh(now: Long): Boolean {
        val made = madeAt ?: return false
        return now - made < FRESH_MS && !_mixes.value.isNullOrEmpty()
    }

    /** Makes sure fresh mixes are there or on the way. Cheap to call often. */
    fun ensure() {
        if (fresh(clock())) return
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            try { refresh() } finally { busy.set(false) }
        }
    }

    internal suspend fun refresh() {
        val now = clock()
        if (fresh(now)) return
        val stats = library.stats.value.values
        val favorites = library.favorites.value
        val clusters = MixMaker.clusters(stats, favorites, now)
        if (clusters.isEmpty()) {
            _mixes.value = emptyList()
            return
        }
        val avoid = MixMaker.disliked(stats) - favorites.mapTo(HashSet()) { it.id }
        if (_mixes.value.isNullOrEmpty()) {
            val cached = runCatching { MixMaker.fromJson(JSONObject(file.readText())) }.getOrNull()
            // Only if made from this library: each cover is one of the listener's own tracks.
            val known = stats.mapTo(HashSet()) { it.track.id } + favorites.map { it.id }
            _mixes.value = if (!cached.isNullOrEmpty() && cached.all { it.cover?.id in known }) cached
            // Nothing to show yet: the own tracks, at once.
            else clusters.map { c -> Mix(c.artists, MixMaker.assemble(c, emptyList(), avoid, Random(0)), c.tracks.firstOrNull()) }
        }
        // A failed try is not repeated for a few minutes.
        if (lastFailure != 0L && now - lastFailure < RETRY_MS) return

        val generation = Random.nextLong()
        val pick = Random(generation)
        val seeds = clusters.map { it.seeds(pick) }
        val found: List<List<List<Track>?>> = coroutineScope {
            seeds.map { clusterSeeds ->
                async {
                    clusterSeeds.map { seed ->
                        async(Dispatchers.IO) {
                            runCatching { fetch(seed.id) }.getOrNull()?.filter { it.id != seed.id }
                        }
                    }.awaitAll()
                }
            }.awaitAll()
        }
        if (found.none { lists -> lists.any { it != null } }) {
            // What is shown stays.
            lastFailure = clock()
            return
        }
        val mixes = clusters.mapIndexed { i, c ->
            Mix(c.artists, MixMaker.assemble(c, found[i].filterNotNull(), avoid, Random(generation * 31 + i)), c.tracks.firstOrNull())
        }
        _mixes.value = mixes
        lastFailure = 0L
        madeAt = now
        // Not saved: made again at the next start, nothing lost.
        try { save(MixMaker.toJson(now, generation, mixes)) } catch (_: java.io.IOException) {}
    }

    private fun save(json: JSONObject) {
        val dir = file.absoluteFile.parentFile
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(json.toString())
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    internal companion object {
        const val RETRY_MS = 5L * 60 * 1000
        /** Mixes older than this are made anew. */
        const val FRESH_MS = 60L * 60 * 1000
    }
}

private var sharedStore: MixStore? = null

/** The one store of the app's library, shared by the row and the opened mix. */
private fun mixStore(library: Library): MixStore =
    sharedStore?.takeIf { it.library === library }
        ?: MixStore(File(dataDir(), "mixes.json"), library).also { sharedStore = it }

// ---------------------------------------------------------------------------------------------
// The row and the opened mix
// ---------------------------------------------------------------------------------------------

/** "Your mixes" under the wave card: a row of covers, each a mix built from what you listen to. */
@Composable
fun MixesRow(library: Library, onOpen: (index: Int) -> Unit) {
    val store = remember(library) { mixStore(library) }
    // Made anew at start, then checked now and then while the app stays open.
    LaunchedEffect(store) {
        while (true) {
            store.ensure()
            delay(10.minutes)
        }
    }
    val mixes by store.mixes.collectAsState()
    val list = mixes.orEmpty()
    if (list.isEmpty()) return
    Column {
        SectionTitle(S.yourMixes)
        val row = rememberLazyListState()
        LazyRow(
            Modifier.dragToScroll(row).testTag("mixes-row"),
            state = row,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            contentPadding = PaddingValues(end = 8.dp),
        ) {
            itemsIndexed(list, key = { i, _ -> i }) { i, mix -> MixTile(i, mix) { onOpen(i) } }
        }
        GlassScrollbar(rememberScrollbarAdapter(row), Modifier.padding(top = 6.dp), vertical = false, tag = "mixes-scrollbar")
    }
}

/** A mix's cover with its name and artists under it. */
@Composable
private fun MixTile(index: Int, mix: Mix, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Column(Modifier.width(TILE).tappable(pressed = 0.97f, source = source, onClick = onClick)) {
        MixCover(index, mix.cover?.thumbnail, TILE, corner = 12.dp, lit = source.hovered())
        Spacer(Modifier.height(10.dp))
        Text(
            S.mixTitle(index + 1),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = Ink.Text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            mix.artists.joinToString(", "),
            style = MaterialTheme.typography.bodySmall,
            color = Ink.Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** One mix opened: its cover, play, and its tracks. */
@Composable
fun MixScreen(
    index: Int,
    library: Library,
    playingId: String?,
    soundOn: Boolean,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    menu: @Composable ColumnScope.(Track, () -> Unit) -> Unit,
    bottomInset: Dp,
) {
    // No rebuild from here; and the mix stays as it was opened, even if the row's mixes are made anew meanwhile.
    val store = remember(library) { mixStore(library) }
    val mixes by store.mixes.collectAsState()
    val live = mixes?.getOrNull(index)
    var opened by remember(store, index) { mutableStateOf(live) }
    LaunchedEffect(live) { if (opened == null) opened = live }
    val mix = opened ?: live
    val tracks = mix?.tracks.orEmpty()
    CollectionScreen(
        title = S.mixTitle(index + 1),
        tracks = tracks,
        playingId = playingId,
        soundOn = soundOn,
        onBack = onBack,
        onPlay = onPlay,
        menu = { track, close -> menu(track, close) },
        bottomInset = bottomInset,
        subtitle = listOfNotNull(mix?.artists?.joinToString(", ")?.takeIf { it.isNotEmpty() }, tracksLabel(tracks.size))
            .joinToString(" · "),
        cover = { size -> MixCover(index, mix?.cover?.thumbnail, size, corner = 16.dp) },
    )
}

// ---------------------------------------------------------------------------------------------
// The cover: the lead track's picture as a halftone of white dots on black, and "MIX n"
// ---------------------------------------------------------------------------------------------

/** Dots across the cover. */
private const val GRID = 18
/** Dots in a row: one more than [GRID], since every other row is shifted by half a dot. */
private const val COLUMNS = GRID + 1
private val TILE = 168.dp
private val CoverInk = Color(0xFF0A0A0B)

/** Where dot ([row], [col]) sits on the cover, 0 until 1 each way. Every other row is shifted by half. */
private fun dotX(row: Int, col: Int): Float = (col + if (row % 2 == 0) 0.5f else 0f) / GRID
private fun dotY(row: Int): Float = (row + 0.5f) / GRID

/** Grayscale brightness under each dot, computed once per picture. */
private val halftones = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 48
}

/** While the picture loads (or if there is none): soft light from a corner that differs per mix. */
private fun placeholderTone(index: Int): FloatArray {
    val (lx, ly) = listOf(0.78f to 0.22f, 0.25f to 0.3f, 0.7f to 0.7f, 0.3f to 0.75f, 0.5f to 0.35f)[index % 5]
    return FloatArray(GRID * COLUMNS) { i ->
        val r = i / COLUMNS
        val c = i % COLUMNS
        val dx = dotX(r, c) - lx
        val dy = dotY(r) - ly
        val d = sqrt(dx * dx + dy * dy)
        val v = (1f - d / 0.95f).coerceIn(0f, 1f)
        v * v * 0.9f
    }
}

/** Reads a picture through Coil (and its cache) and samples its centre square under the dots. */
private suspend fun loadHalftone(url: String): FloatArray? = runCatching {
    val context = PlatformContext.INSTANCE
    val request = ImageRequest.Builder(context).data(url).size(128).build()
    val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult ?: return null
    withContext(Dispatchers.Default) {
        val bitmap = result.image.toBitmap()
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return@withContext null
        val side = minOf(w, h)
        val left = (w - side) / 2
        val top = (h - side) / 2
        fun luma(x: Float, y: Float): Float {
            val px = (left + x * side).toInt().coerceIn(0, w - 1)
            val py = (top + y * side).toInt().coerceIn(0, h - 1)
            val c = bitmap.getColor(px, py)
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        }
        val cell = 1f / GRID / 3f
        val raw = FloatArray(GRID * COLUMNS) { i ->
            val r = i / COLUMNS
            val c = i % COLUMNS
            val x = dotX(r, c)
            val y = dotY(r)
            var sum = 0f
            for (dy in -1..1) for (dx in -1..1) sum += luma((x + dx * cell).coerceIn(0f, 0.999f), (y + dy * cell).coerceIn(0f, 0.999f))
            sum / 9f
        }
        // Stretch the picture's own range, so a dim cover still has a full set of dot sizes.
        val sorted = raw.sorted()
        val low = sorted[sorted.size / 50]
        val high = sorted[sorted.size - 1 - sorted.size / 50]
        val range = high - low
        if (range < 0.12f) raw
        else FloatArray(raw.size) { ((raw[it] - low) / range).coerceIn(0f, 1f) }
    }
}.getOrNull()

/**
 * A mix's cover, like a daily mix in black and white: the lead track's picture as a halftone
 * of white dots (the brighter, the bigger), Echo's mark in the corner, "MIX n" across the bottom.
 * The picture is read once and remembered; nothing moves except a short settle when it arrives.
 */
@Composable
fun MixCover(index: Int, thumbnail: String?, size: Dp, corner: Dp = 12.dp, lit: Boolean = false) {
    val shape = RoundedCornerShape(corner)
    // In a colour theme the print is in its colours; the dots are always the light part.
    val palette = Ink.palette
    val paper = if (!palette.colored) CoverInk else if (palette.light) lerp(palette.accent, Color.Black, 0.35f) else palette.raised
    val dots = if (!palette.colored) Color.White else if (palette.light) palette.background else palette.accent
    val placeholder = remember(index) { placeholderTone(index) }
    var tone by remember(thumbnail) { mutableStateOf(thumbnail?.let { synchronized(halftones) { halftones[it] } }) }
    val arrive = remember(thumbnail) { Animatable(if (tone != null) 1f else 0f) }
    LaunchedEffect(thumbnail) {
        if (thumbnail == null || tone != null) return@LaunchedEffect
        val loaded = loadHalftone(thumbnail) ?: return@LaunchedEffect
        synchronized(halftones) { halftones[thumbnail] = loaded }
        tone = loaded
        if (Graphics.lite) arrive.snapTo(1f) else arrive.animateTo(1f, tween(450))
    }
    val glow by animateFloatAsState(if (lit) 1f else 0f, Motion.quick(), label = "mix-glow")

    Box(Modifier.size(size).clip(shape).background(paper).border(0.75.dp, Color.White.copy(alpha = 0.08f), shape)) {
        Canvas(Modifier.fillMaxSize()) {
            val pitch = this.size.width / GRID
            val maxRadius = pitch * 0.56f * (1f + 0.05f * glow)
            val alpha = 0.82f + 0.18f * glow
            val target = tone
            val t = arrive.value
            for (r in 0 until GRID) {
                for (c in 0 until COLUMNS) {
                    val i = r * COLUMNS + c
                    val v = if (target == null) placeholder[i] else placeholder[i] + (target[i] - placeholder[i]) * t
                    // The dot's area follows the brightness, as in print.
                    val radius = maxRadius * sqrt(v.coerceIn(0f, 1f))
                    if (radius < 0.35f) continue
                    drawCircle(
                        dots.copy(alpha = alpha),
                        radius = radius,
                        center = Offset(dotX(r, c) * this.size.width, dotY(r) * this.size.height),
                    )
                }
            }
            // Darker towards the bottom, so the name reads over any picture.
            drawRect(
                Brush.verticalGradient(
                    0.45f to Color.Transparent,
                    1f to paper.copy(alpha = 0.92f),
                ),
            )
            drawEchoMark(Offset(this.size.width * 0.075f, this.size.width * 0.075f), this.size.width * 0.12f)
        }
        val scale = size.value / TILE.value
        Text(
            "MIX ${index + 1}",
            color = Color.White,
            fontSize = (30 * scale).sp,
            lineHeight = (30 * scale).sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-0.05).em,
            maxLines = 1,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = size * 0.075f, bottom = size * 0.06f),
        )
    }
}

/** Echo's mark, small: a dot sending an arc of sound to each side. [at] is its top-left corner. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawEchoMark(at: Offset, width: Float) {
    val center = Offset(at.x + width / 2, at.y + width / 2)
    drawCircle(Color.White, radius = width * 0.12f, center = center)
    val stroke = width * 0.09f
    for ((radius, alpha) in listOf(width * 0.3f to 0.9f, width * 0.48f to 0.5f)) {
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arc = Size(radius * 2, radius * 2)
        val style = Stroke(width = stroke, cap = StrokeCap.Round)
        drawArc(Color.White.copy(alpha = alpha), -42f, 84f, useCenter = false, topLeft = topLeft, size = arc, style = style)
        drawArc(Color.White.copy(alpha = alpha), 138f, 84f, useCenter = false, topLeft = topLeft, size = arc, style = style)
    }
}
