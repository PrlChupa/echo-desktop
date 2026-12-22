package dev.echo.desktop

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.echo.player.data.Library
import dev.echo.player.data.MonthStats
import dev.echo.player.data.Track
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** One artist of the month: time together, times heard out, and a cover to know them by. */
internal data class RecapArtist(val name: String, val heardMs: Long, val plays: Int, val cover: String?)

/** A month as the page tells it. */
internal data class Recap(
    val month: YearMonth,
    val heardMs: Long,
    val songs: Int,
    val artists: Int,
    val topArtists: List<RecapArtist>,
    val topSongs: List<Track>,
)

/** Time decides, not the number of plays: a long song heard once is more listening than a short one. */
internal fun recapOf(stats: MonthStats, top: Int = 5): Recap {
    // A few seconds on the way to the next track is not listening to a song.
    val heard = stats.tracks.values.filter { it.plays > 0 || it.heardMs >= RECAP_MIN_MS }
    val byArtist = heard.filter { it.track.artist.isNotBlank() }.groupBy { it.track.artist.trim().lowercase() }.map { (_, list) ->
        val most = list.maxBy { it.heardMs }
        RecapArtist(most.track.artist.trim(), list.sumOf { it.heardMs }, list.sumOf { it.plays }, most.track.thumbnail)
    }
    return Recap(
        month = stats.month,
        heardMs = stats.heardMs,
        songs = heard.size,
        artists = byArtist.size,
        topArtists = byArtist.sortedWith(compareByDescending<RecapArtist> { it.heardMs }.thenByDescending { it.plays }.thenBy { it.name }).take(top),
        topSongs = heard.sortedWith(compareByDescending<dev.echo.player.data.MonthTrack> { it.heardMs }.thenByDescending { it.plays }).take(top).map { it.track },
    )
}

private const val RECAP_MIN_MS = 30_000L

/**
 * Month names by language code. Kept here because the Java inside the installer has no language
 * data except English, and all of it would add megabytes for these few words.
 */
private val MonthNames = mapOf(
    "ru" to "Январь Февраль Март Апрель Май Июнь Июль Август Сентябрь Октябрь Ноябрь Декабрь",
    "en" to "January February March April May June July August September October November December",
    "uk" to "Січень Лютий Березень Квітень Травень Червень Липень Серпень Вересень Жовтень Листопад Грудень",
    "de" to "Januar Februar März April Mai Juni Juli August September Oktober November Dezember",
    "fr" to "Janvier Février Mars Avril Mai Juin Juillet Août Septembre Octobre Novembre Décembre",
    "es" to "Enero Febrero Marzo Abril Mayo Junio Julio Agosto Septiembre Octubre Noviembre Diciembre",
    "pt" to "Janeiro Fevereiro Março Abril Maio Junho Julho Agosto Setembro Outubro Novembro Dezembro",
    "it" to "Gennaio Febbraio Marzo Aprile Maggio Giugno Luglio Agosto Settembre Ottobre Novembre Dicembre",
    "pl" to "Styczeń Luty Marzec Kwiecień Maj Czerwiec Lipiec Sierpień Wrzesień Październik Listopad Grudzień",
    "tr" to "Ocak Şubat Mart Nisan Mayıs Haziran Temmuz Ağustos Eylül Ekim Kasım Aralık",
).mapValues { it.value.split(" ") }

/** "Декабрь 2026", in the language of the moment. */
internal fun monthTitle(month: YearMonth, language: String = Lang.current.code): String = when (language) {
    "ja", "zh" -> "${month.year}年${month.monthValue}月"
    "ko" -> "${month.year}년 ${month.monthValue}월"
    else -> "${(MonthNames[language] ?: MonthNames.getValue("en"))[month.monthValue - 1]} ${month.year}"
}

internal fun heardLabel(ms: Long): String = S.hoursMinutes(ms / 3_600_000, ms / 60_000 % 60)

/** The month in numbers: how long you listened, whom and what the most. Older months behind the arrows. */
@Composable
fun RecapScreen(
    library: Library,
    playingId: String?,
    soundOn: Boolean,
    onBack: () -> Unit,
    onPlay: (Track, List<Track>) -> Unit,
    onArtist: (String) -> Unit,
    menu: @Composable ColumnScope.(Track, close: () -> Unit) -> Unit,
    bottomInset: Dp = 0.dp,
) {
    val months by library.months.collectAsState()
    var at by remember { mutableIntStateOf(0) }
    val stats = months.getOrNull(at)
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .smoothWheel(scroll)
                .verticalScroll(scroll)
                .padding(start = PagePadding, end = PagePadding, bottom = bottomInset + 32.dp)
                .testTag("recap"),
        ) {
            IconAction(AppIcons.Back, S.back, modifier = Modifier.padding(top = 20.dp), tint = Ink.Text, onClick = onBack)
            if (stats == null) {
                LargeTitle(S.recap)
                Text(S.recapEmpty, style = MaterialTheme.typography.bodyLarge, color = Ink.Muted, modifier = Modifier.testTag("recap-empty"))
                return@Column
            }
            val recap = remember(stats) { recapOf(stats) }
            val now = stats.month == YearMonth.now()
            Column(Modifier.widthIn(max = PageMaxWidth)) {
                Row(Modifier.padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(monthTitle(stats.month), style = MaterialTheme.typography.titleLarge, color = Ink.Muted, modifier = Modifier.testTag("recap-month"))
                    if (months.size > 1) {
                        Spacer(Modifier.width(12.dp))
                        IconAction(AppIcons.Back, S.previous, tint = if (at < months.lastIndex) Ink.Text else Ink.Faint, modifier = Modifier.testTag("recap-older")) {
                            if (at < months.lastIndex) at++
                        }
                        IconAction(
                            AppIcons.Back, S.next, tint = if (at > 0) Ink.Text else Ink.Faint,
                            modifier = Modifier.graphicsLayer { rotationZ = 180f }.testTag("recap-newer"),
                        ) { if (at > 0) at-- }
                    }
                }
                Text(
                    heardLabel(recap.heardMs),
                    style = MaterialTheme.typography.displayLarge.merge(Figures).copy(
                        fontSize = 88.sp, lineHeight = 96.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-3).sp,
                    ),
                    color = Ink.Text,
                    modifier = Modifier.padding(top = 8.dp).testTag("recap-time"),
                )
                val since = stats.since.takeIf { it.dayOfMonth > 1 }?.format(DateTimeFormatter.ofPattern("dd.MM"))
                Text(
                    listOfNotNull(tracksLabel(recap.songs), since?.let(S::recapSince), S.recapNow.takeIf { now }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Ink.Muted,
                )

                if (recap.topArtists.isNotEmpty()) {
                    SectionTitle(S.recapTopArtists)
                    val most = recap.topArtists.first().heardMs.coerceAtLeast(1)
                    recap.topArtists.forEachIndexed { i, artist ->
                        ArtistLine(i, artist, artist.heardMs.toFloat() / most) { onArtist(artist.name) }
                    }
                }
                if (recap.topSongs.isNotEmpty()) {
                    SectionTitle(S.recapTopSongs)
                    recap.topSongs.forEach { track ->
                        TrackRow(track, track.id == playingId, soundOn = soundOn, onClick = { onPlay(track, recap.topSongs) }) { close -> menu(track, close) }
                    }
                }
            }
        }
        PageScrollbar(rememberScrollbarAdapter(scroll), bottomInset)
    }
}

/** An artist with a bar as long as the time they took; the first one in full ink. */
@Composable
private fun ArtistLine(place: Int, artist: RecapArtist, share: Float, onClick: () -> Unit) {
    var shown by remember(artist) { mutableStateOf(false) }
    LaunchedEffect(artist) { shown = true }
    val length by animateFloatAsState(if (shown) share else 0f, Motion.smooth(), label = "share")
    Row(
        Modifier.fillMaxWidth().height(72.dp).tappable(pressed = 0.99f, onClick = onClick).testTag("recap-artist"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${place + 1}", style = MaterialTheme.typography.titleMedium.merge(Figures), color = Ink.Faint, modifier = Modifier.width(28.dp))
        Artwork(artist.cover, 48.dp, corner = 24.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    artist.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = Ink.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 16.dp),
                )
                Text(heardLabel(artist.heardMs), style = MaterialTheme.typography.bodyMedium.merge(Figures), color = Ink.Muted)
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(Ink.Text.copy(alpha = 0.08f))) {
                Box(
                    Modifier.fillMaxWidth(length.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp))
                        .background(if (place == 0) Ink.Text else Ink.Text.copy(alpha = 0.45f)),
                )
            }
        }
    }
}
