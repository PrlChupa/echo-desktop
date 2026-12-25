package dev.echo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** The languages of the interface, each named in itself. */
enum class Language(val code: String, val nativeName: String, val strings: Strings) {
    Ru("ru", "Русский", RuStrings),
    En("en", "English", EnStrings),
    Uk("uk", "Українська", UkStrings),
    De("de", "Deutsch", DeStrings),
    Fr("fr", "Français", FrStrings),
    Es("es", "Español", EsStrings),
    Pt("pt", "Português", PtStrings),
    It("it", "Italiano", ItStrings),
    Pl("pl", "Polski", PlStrings),
    Tr("tr", "Türkçe", TrStrings),
    Ja("ja", "日本語", JaStrings),
    Ko("ko", "한국어", KoStrings),
    Zh("zh", "简体中文", ZhStrings);

    companion object {
        fun of(code: String?): Language? = entries.find { it.code == code }

        /**
         * The system's language if Echo speaks it; Russian for the neighbours who read it
         * (Belarusian, Kazakh, Uzbek…); English for everyone else.
         */
        fun ofSystem(locale: Locale = Locale.getDefault()): Language =
            of(locale.language)
                ?: if (locale.language in setOf("be", "kk", "ky", "uz", "tg", "hy", "az")) Ru else En
    }
}

/** The language of the moment; switching it redraws every text that reads [S]. */
object Lang {
    var current by mutableStateOf(Language.Ru)
}

/** The texts of the current language: `Text(S.settings)`. */
val S: Strings get() = Lang.current.strings

/** Every text Echo shows, in one language. */
abstract class Strings {
    abstract val settings: String
    abstract val appearance: String
    /** Over the picture beside the settings that shows what they change. */
    abstract val preview: String
    abstract val theme: String
    abstract val themeHint: String
    abstract val themeDark: String
    abstract val themeLight: String
    abstract val themeSystem: String
    abstract val language: String
    abstract val graphics: String
    abstract val graphicsHint: String
    abstract val graphicsFull: String
    abstract val graphicsLite: String
    abstract val appIcon: String
    abstract val appIconHint: String
    abstract val liveBackground: String
    abstract val liveBackgroundHint: String
    abstract val island: String
    abstract val islandOff: String
    abstract val islandOn: String
    abstract val miniPlayer: String
    abstract val miniPlayerHint: String
    abstract val miniPlayerTaskbar: String
    abstract val taskbarSide: String
    abstract val taskbarSideHint: String
    abstract val taskbarLeft: String
    abstract val taskbarRight: String
    abstract val otherMedia: String
    abstract val otherMediaHint: String
    abstract val discord: String
    abstract val discordHint: String
    /** The button under the status, seen by the listener's friends in Discord: 32 characters at most. */
    abstract val discordButton: String
    abstract val playback: String
    abstract val crossfade: String
    abstract val crossfadeHint: String
    abstract val crossfadeOff: String
    abstract fun crossfadeSeconds(n: Int): String
    abstract val audioQuality: String
    abstract val audioQualityHint: String
    abstract val qualityAuto: String
    abstract val qualityHigh: String
    abstract val qualityEconomy: String
    abstract val hotkeys: String
    abstract val hotkeysOutside: String
    abstract val hotkeysOutsideHint: String
    abstract val hotkeyPlayPause: String
    abstract val hotkeyNext: String
    abstract val hotkeyPrevious: String
    abstract val hotkeyLouder: String
    abstract val hotkeyQuieter: String
    abstract val hotkeyLike: String
    abstract val hotkeyShowHide: String
    abstract val hotkeyBusy: String
    abstract val hotkeyPress: String
    abstract val hotkeyPressHint: String
    abstract val hotkeyNone: String
    abstract val hotkeyNeedsModifier: String
    abstract fun hotkeyTaken(action: String): String
    abstract val hotkeysReset: String
    abstract val windowKeys: String
    abstract val windowKeysHint: String
    abstract val windowKeyTracks: String
    abstract val windowKeyVolume: String
    abstract val windowKeyBack: String
    abstract val about: String
    abstract fun version(v: String): String
    abstract val allVersions: String
    abstract val updatesTitle: String
    abstract fun updateAvailable(v: String): String
    abstract val updateNow: String
    abstract val whatsNew: String
    abstract val updateLater: String
    abstract val checkUpdates: String
    abstract val updateChecking: String
    abstract val updateLatest: String
    abstract val updateCheckFailed: String
    abstract fun updateDownloading(percent: Int): String
    abstract val updateStarting: String
    abstract val updateDownloadFailed: String
    abstract val updateNoChecksum: String
    abstract val updateBadFile: String
    abstract val updateLaunchFailed: String
    abstract val updateManual: String
    abstract val autoUpdates: String
    abstract val autoUpdatesHint: String

    abstract val navWave: String
    abstract val navSearch: String
    abstract val navMine: String
    abstract val myWave: String
    abstract val waveHint: String
    abstract val waveNeedsHistory: String
    abstract val waveFailed: String
    /** Track menu: an endless mix of music like that track. */
    abstract val waveFromTrack: String
    /** A track's wave, where "Моя волна" would be shown. */
    abstract fun trackWave(title: String): String
    abstract val listen: String
    abstract val picking: String
    abstract val pause: String
    abstract val again: String
    abstract val resume: String
    abstract val recently: String
    abstract val playNext: String
    abstract val willPlayNext: String
    abstract val addToQueue: String
    abstract val addedToQueue: String
    abstract val addFavorite: String
    abstract val removeFavorite: String
    abstract val addToPlaylistMenu: String
    abstract val addToPlaylist: String
    abstract val removeFromPlaylist: String
    abstract val rename: String
    abstract val deletePlaylist: String
    abstract val favorites: String
    abstract val newPlaylist: String
    abstract val create: String
    abstract val save: String
    abstract val cancel: String
    abstract val delete: String
    abstract val playlistCreated: String
    abstract val playlistName: String
    abstract val tracksStay: String
    abstract val more: String
    abstract val back: String
    abstract val shuffle: String
    abstract val empty: String
    abstract val collapse: String
    abstract val queue: String
    abstract val clear: String
    abstract val closeQueue: String
    abstract val removeFromQueue: String
    abstract val myWaveLoading: String
    abstract val myWaveOnTheGo: String
    abstract val loading: String
    abstract val openPlayer: String
    abstract val previous: String
    abstract val next: String
    abstract val repeat: String
    abstract val play: String
    abstract val volume: String
    abstract val mute: String
    abstract val unmute: String
    abstract val cantPlay: String
    abstract val cantFindMore: String
    abstract val nothingFound: String
    abstract val youtubeLimited: String
    abstract val noYoutube: String
    abstract val searching: String
    abstract val recentSearches: String
    abstract val searchPlaceholder: String
    abstract val clearSearch: String
    abstract val forgetSearch: String
    abstract val openEcho: String
    abstract val quit: String
    abstract val inTrayTitle: String
    abstract val inTrayText: String
    abstract val needVlc: String
    abstract fun alreadyIn(name: String): String
    abstract fun addedTo(name: String): String
    abstract fun deleteQuestion(name: String): String
    abstract fun myWaveWith(artist: String): String
    abstract fun error(message: String?): String
    abstract fun searchError(message: String): String
    abstract fun ofLength(time: String): String
    abstract fun crashed(error: String, log: String): String
    abstract val help: String
    abstract val reportProblem: String
    abstract val reportHint: String
    abstract val reportPlaceholder: String
    abstract val pasteScreenshot: String
    abstract val chooseFile: String
    abstract val noImageInClipboard: String
    abstract val screenshotAttached: String
    abstract val removeScreenshot: String
    abstract val showDetails: String
    abstract val hideDetails: String
    abstract val sendOnGitHub: String
    abstract val sendOnTelegram: String
    abstract val sentTelegram: String
    abstract val sentTelegramWithScreenshot: String
    abstract val copyReport: String
    abstract val sentWithScreenshot: String
    abstract val sent: String
    abstract val copied: String
    abstract val reportCode: String
    abstract val lastError: String
    abstract val whatHappened: String
    abstract val screenshot: String
    abstract val pasteScreenshotHere: String
    abstract val details: String
    abstract val problemIn: String
    abstract val copy: String
    abstract val cut: String
    abstract val paste: String
    abstract val selectAll: String
    abstract val account: String
    abstract val accountTitle: String
    abstract val accountHint: String
    abstract val accountExpired: String
    abstract val signInGitHub: String
    abstract val signInEmail: String
    abstract val emailPlaceholder: String
    abstract val sendLink: String
    abstract val finishInBrowser: String
    abstract val signingIn: String
    abstract val loginPortBusy: String
    abstract val noConnection: String
    abstract val loginDoneTitle: String
    abstract val loginDoneText: String
    abstract val loginFailedTitle: String
    abstract val syncNow: String
    abstract val signOut: String
    abstract val syncing: String
    abstract val syncWaiting: String
    abstract val syncFailed: String
    abstract val signedIn: String
    abstract fun linkSent(email: String): String
    abstract fun loginFailed(reason: String): String
    abstract fun syncedAt(time: String): String
    abstract val profile: String
    // region mixes
    /** "Твои миксы": the row of daily mixes under the wave card. */
    abstract val yourMixes: String
    /** "Микс 1", by the mix's place in the row (1 to 5). */
    abstract fun mixTitle(n: Int): String
    // endregion mixes
    // region lyrics
    /** "Текст": the button that shows a song's words in the full player. */
    abstract val lyrics: String
    abstract val lyricsLoading: String
    abstract val lyricsNotFound: String
    /** Shown instead of words for a track without singing. */
    abstract val lyricsInstrumental: String
    /** Credit under the words: where they come from. */
    abstract val lyricsSource: String
    // endregion lyrics
    // region backdrop
    abstract val backdropTitle: String
    abstract val backdropHint: String
    abstract val backdropChoose: String
    abstract val backdropRemove: String
    abstract val backdropPickTitle: String
    // endregion backdrop
    // region profile
    abstract val profilePhotoChoose: String
    abstract val profilePhotoChange: String
    abstract val profilePhotoRemove: String
    /** The title of the file picker for the avatar. */
    abstract val profilePhotoTitle: String
    abstract val profilePhotoFailed: String
    abstract val profileNameHint: String
    abstract val profileYourMusic: String
    abstract val profileTopArtists: String
    abstract val profileNoListens: String
    /** The word under a count: "прослушиваний" under 5, "listens" under 5. */
    abstract fun profileListensWord(n: Int): String
    // endregion profile
    // region import
    /** Copying a playlist from Spotify or Yandex Music by its link (see PlaylistImport.kt). */
    abstract val importFromLink: String
    abstract val importTitle: String
    abstract val importHint: String
    abstract val importStart: String
    abstract val importBadLink: String
    abstract val importOpening: String
    abstract val importNotFound: String
    abstract val importUnavailable: String
    abstract val importEmpty: String
    abstract val importNothingFound: String
    abstract fun importFound(found: Int, total: Int): String
    abstract val importDone: String
    abstract fun importMissing(n: Int): String
    abstract fun importAndMore(n: Int): String
    abstract fun importPartial(shown: Int, total: Int): String
    abstract val importOpen: String
    abstract val importClose: String
    // endregion import
    // region player looks, sleep timer, artists, month
    abstract val playerStyle: String
    abstract val playerStyleHint: String
    abstract val playerClassic: String
    abstract val playerVinyl: String
    abstract val sleepTimer: String
    abstract val sleepEndOfTrack: String
    abstract val sleepOff: String
    abstract val goToArtist: String
    abstract val artistPopular: String
    abstract val artistAlbums: String
    abstract val artistSingles: String
    abstract val artistNotFound: String
    abstract val artistSearching: String
    abstract val recap: String
    abstract val recapHint: String
    abstract val recapEmpty: String
    abstract val recapTopArtists: String
    abstract val recapTopSongs: String
    abstract val recapNow: String
    /** "15 мин": a choice of the sleep timer. */
    abstract fun sleepMinutes(n: Int): String
    /** "12 ч 34 мин": time listened. */
    abstract fun hoursMinutes(h: Long, m: Long): String
    /** Under a month that began before Echo counted: "Считаю с 22.12". */
    abstract fun recapSince(date: String): String
    // endregion player looks
    /** "1 трек", "3 трека", "5 треков"; "1 track", "3 tracks". */
    abstract fun tracks(n: Int): String
}
