package dev.echo.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/**
 * "My wave": an endless queue built from YouTube's similar-track mixes, seeded by
 * favorites, tracks heard to the end, and what goes down well during this session.
 * Tracks skipped early stop being suggested.
 *
 * Started [from] one track, it's that track's wave instead: seeded by its mix, then by what
 * from there was heard to the end, so it drifts but stays close. Your history stays out of it.
 */
class Wave(
    private val library: Library,
    private val random: Random = Random.Default,
    /** YouTube's mix of tracks like the given one; replaceable in tests. */
    private val mix: (String) -> List<Track> = YouTube::mix,
) {

    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _from = MutableStateFlow<Track?>(null)
    /** The track this wave was started from; null for "My wave". */
    val from: StateFlow<Track?> = _from.asStateFlow()

    private val lock = Any()
    /** Counts the starts: a fetch still running for an earlier wave is not for this one. */
    private val generation = AtomicInteger()
    private val served = HashSet<String>()
    private val servedTitles = HashSet<String>()
    private val sessionLiked = ArrayDeque<Track>()
    private val sessionSkipped = HashSet<String>()
    /** A track's wave only: what it served, and what of that was let play rather than skipped. */
    private val servedTracks = ArrayList<Track>()
    private val heard = ArrayDeque<Track>()

    fun hasSeeds(): Boolean =
        library.favorites.value.isNotEmpty() || library.stats.value.values.any { it.plays > it.skips }

    /**
     * Starts "My wave", or with [from] the wave of that one track (which plays first, so it counts as served).
     * Returns its number, for [isCurrent].
     */
    fun start(from: Track? = null): Int {
        val number = synchronized(lock) {
            served.clear()
            servedTitles.clear()
            sessionLiked.clear()
            sessionSkipped.clear()
            servedTracks.clear()
            heard.clear()
            if (from != null) {
                served += from.id
                servedTitles += titleKey(from)
            }
            _from.value = from
            generation.incrementAndGet()
        }
        _active.value = true
        return number
    }

    /** Whether the wave [start] gave this number to still plays: neither stopped nor replaced by another. */
    fun isCurrent(number: Int): Boolean = _active.value && generation.get() == number

    fun stop() {
        _active.value = false
        _from.value = null
    }

    fun onListened(track: Track, completed: Boolean, skipped: Boolean) {
        synchronized(lock) {
            if (completed) {
                sessionLiked.addLast(track)
                while (sessionLiked.size > 5) sessionLiked.removeFirst()
            }
            if (skipped) sessionSkipped += track.id
            else if (_from.value != null) {
                heard.remove(track)
                heard.addLast(track)
                while (heard.size > 10) heard.removeFirst()
            }
        }
    }

    /**
     * Builds the next stretch of the wave. Network-bound: several mixes are fetched in parallel.
     * One mix failing is fine, the others fill in; when every one fails, the first failure is
     * thrown, so the caller can tell "YouTube is limiting us" from "no internet".
     * Empty if another wave was started meanwhile: what came was not for it.
     */
    suspend fun nextBatch(size: Int = 20): List<Track> {
        val (from, started) = synchronized(lock) { _from.value to generation.get() }
        // What was prepared is "My wave"'s: a track's wave leaves it for later.
        val (seeds, fetched) = (if (from == null) takePrepared() else null) ?: fetchMixes(from) ?: return emptyList()
        if (fetched.all { it.isFailure }) {
            // Rate limiting says the most about what to do next, so it wins over other errors.
            throw fetched.mapNotNull { it.exceptionOrNull() }
                .let { errors -> errors.firstOrNull { it is ReCaptchaException } ?: errors.first() }
        }
        val mixes = fetched.zip(seeds) { result, seed ->
            result.getOrDefault(emptyList())
                .filter { it.id != seed.id }
                // A track's own mix is the heart of its wave: all of it, not just the top.
                .take(if (from != null && seed.id == from.id) Int.MAX_VALUE else MIX_DEPTH)
                .shuffled(random)
        }

        val disliked = dislikedIds()
        val batch = mutableListOf<Track>()
        synchronized(lock) {
            if (generation.get() != started) return emptyList()
            val iterators = mixes.map { it.iterator() }
            while (batch.size < size && iterators.any { it.hasNext() }) {
                for (it in iterators) {
                    if (batch.size >= size) break
                    if (!it.hasNext()) continue
                    val track = it.next()
                    val key = titleKey(track)
                    if (track.id in served || track.id in disliked || key in servedTitles) continue
                    if (track.durationSec !in MIN_DURATION..MAX_DURATION) continue
                    served += track.id
                    servedTitles += key
                    batch += track
                    if (from != null) servedTracks += track
                }
            }

            // Like a radio, now and then bring back something already loved. Not in a track's wave: it'd wander off.
            val favorites = if (from != null) emptyList()
            else library.favorites.value.filter { it.id !in served && it.id !in disliked }
            repeat(minOf(FAVORITES_PER_BATCH, favorites.size, batch.size / 6)) {
                val favorite = favorites.random(random)
                if (favorite.id !in served) {
                    served += favorite.id
                    servedTitles += titleKey(favorite)
                    batch.add(random.nextInt(1, batch.size + 1), favorite)
                }
            }
        }
        return batch
    }

    /** Seeds and their mixes, fetched before they were asked for, with when. */
    private class Prepared(val seeds: List<Track>, val mixes: List<Result<List<Track>>>, val at: Long)

    @Volatile
    private var prepared: Prepared? = null

    /**
     * Fetches the mixes the next batch is built from ahead of time (say, as the app opens), so
     * starting the wave doesn't wait for YouTube. Used once, within [PREPARED_FOR_MS].
     */
    suspend fun prepare() {
        val (seeds, mixes) = fetchMixes() ?: return
        if (mixes.any { it.isSuccess }) prepared = Prepared(seeds, mixes, System.currentTimeMillis())
    }

    private fun takePrepared(): Pair<List<Track>, List<Result<List<Track>>>>? {
        val p = prepared ?: return null
        prepared = null
        return if (System.currentTimeMillis() - p.at < PREPARED_FOR_MS) p.seeds to p.mixes else null
    }

    private suspend fun fetchMixes(from: Track? = null): Pair<List<Track>, List<Result<List<Track>>>>? {
        val seeds = if (from != null) pickSeedsNear(from, SEEDS_PER_BATCH) else pickSeeds(SEEDS_PER_BATCH)
        if (seeds.isEmpty()) return null
        val fetched = coroutineScope {
            seeds.map { seed ->
                async(Dispatchers.IO) { runCatching { mix(seed.id) } }
            }.awaitAll()
        }
        return seeds to fetched
    }

    private fun pickSeeds(count: Int): List<Track> {
        val weights = LinkedHashMap<String, Pair<Track, Double>>()
        fun add(track: Track, weight: Double) {
            val old = weights[track.id]
            weights[track.id] = track to (old?.second ?: 0.0) + weight
        }
        val now = System.currentTimeMillis()
        library.favorites.value.forEach { add(it, 3.0) }
        library.stats.value.values.filter { it.plays > it.skips }.forEach {
            val recent = now - it.lastPlayed < RECENT_MS
            add(it.track, (1.0 + it.plays - it.skips).coerceAtMost(6.0) * if (recent) 1.0 else 0.5)
        }
        synchronized(lock) { sessionLiked.forEach { add(it, 6.0) } }

        val disliked = dislikedIds()
        val pool = weights.values.filter { it.first.id !in disliked }.toMutableList()
        val seeds = mutableListOf<Track>()
        while (seeds.size < count && pool.isNotEmpty()) {
            var roll = random.nextDouble() * pool.sumOf { it.second }
            val index = pool.indexOfFirst { roll -= it.second; roll <= 0 }.takeIf { it >= 0 } ?: pool.lastIndex
            seeds += pool.removeAt(index).first
        }
        return seeds
    }

    /**
     * Seeds of a track's wave: always the track itself, so it stays close, then what from its
     * wave was heard to the end (most of all) or at least not skipped.
     */
    private fun pickSeedsNear(from: Track, count: Int): List<Track> {
        val disliked = dislikedIds()
        val pool = synchronized(lock) {
            val weights = LinkedHashMap<String, Pair<Track, Double>>()
            sessionLiked.forEach { weights[it.id] = it to 6.0 }
            heard.forEach { if (it.id !in weights) weights[it.id] = it to 3.0 }
            // Nothing let play yet (say, the queue was scrolled ahead): what it served will do.
            if (weights.isEmpty()) servedTracks.forEach { weights[it.id] = it to 1.0 }
            weights.values.filter { it.first.id != from.id && it.first.id !in disliked }.toMutableList()
        }
        val seeds = mutableListOf(from)
        while (seeds.size < count && pool.isNotEmpty()) {
            var roll = random.nextDouble() * pool.sumOf { it.second }
            val index = pool.indexOfFirst { roll -= it.second; roll <= 0 }.takeIf { it >= 0 } ?: pool.lastIndex
            seeds += pool.removeAt(index).first
        }
        return seeds
    }

    private fun dislikedIds(): Set<String> {
        val fromStats = library.stats.value.values
            .filter { it.skips >= 2 && it.skips > it.plays * 2 }
            .map { it.track.id }
        return synchronized(lock) { sessionSkipped + fromStats }
    }

    private companion object {
        const val SEEDS_PER_BATCH = 4
        const val MIX_DEPTH = 20
        const val FAVORITES_PER_BATCH = 2
        const val MIN_DURATION = 60L
        const val MAX_DURATION = 600L
        const val RECENT_MS = 14L * 24 * 60 * 60 * 1000
        const val PREPARED_FOR_MS = 30L * 60 * 1000

        private val brackets = Regex("[(\\[{][^)\\]}]*[)\\]}]")
        private val noise = Regex(
            "\\b(official|video|audio|lyrics?|music video|hd|4k|клип|текст песни|премьера)\\b",
            RegexOption.IGNORE_CASE,
        )

        /** "Перемен (Official Video)" and "Перемен [HD]" are the same song. */
        fun titleKey(track: Track): String =
            track.title.lowercase()
                .replace(brackets, " ")
                .replace(noise, " ")
                .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
                .trim()
    }
}
