package dev.echo.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/** The languages of the interface, each named in itself. */
enum class Language(val code: String, val nativeName: String, val strings: Strings) {
    Ru("ru", "Русский", RuStrings),
    En("en", "English", EnStrings);

    companion object {
        fun of(code: String?): Language? = entries.find { it.code == code }

        /** Russian for Russian-speaking systems (and the neighbours who read it), English for the rest. */
        fun ofSystem(locale: Locale = Locale.getDefault()): Language =
            if (locale.language in setOf("ru", "uk", "be", "kk", "ky", "uz", "tg", "hy", "az")) Ru else En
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
    abstract val theme: String
    abstract val themeHint: String
    abstract val themeDark: String
    abstract val themeLight: String
    abstract val themeSystem: String
    abstract val language: String
    abstract val about: String
    abstract fun version(v: String): String
    abstract val allVersions: String

    abstract val navWave: String
    abstract val navSearch: String
    abstract val navMine: String
    abstract val myWave: String
    abstract val waveHint: String
    abstract val waveNeedsHistory: String
    abstract val waveFailed: String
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
    /** "1 трек", "3 трека", "5 треков"; "1 track", "3 tracks". */
    abstract fun tracks(n: Int): String
}

object RuStrings : Strings() {
    override val settings = "Настройки"
    override val appearance = "Оформление"
    override val theme = "Тема"
    override val themeHint = "«Как в Windows» следует за системой"
    override val themeDark = "Тёмная"
    override val themeLight = "Светлая"
    override val themeSystem = "Как в Windows"
    override val language = "Язык"
    override val about = "О приложении"
    override fun version(v: String) = "Версия $v"
    override val allVersions = "Все версии"

    override val navWave = "Волна"
    override val navSearch = "Поиск"
    override val navMine = "Моё"
    override val myWave = "Моя волна"
    override val waveHint = "Похожее на то, что ты дослушиваешь. Пропущенное сразу больше не попадётся"
    override val waveNeedsHistory = "Добавь пару треков в избранное или послушай что-нибудь — волна подстроится"
    override val waveFailed = "Не получилось собрать волну. Проверь интернет"
    override val listen = "Слушать"
    override val picking = "Подбираю"
    override val pause = "Пауза"
    override val again = "Заново"
    override val resume = "Продолжить"
    override val recently = "Недавно"
    override val playNext = "Играть следующим"
    override val willPlayNext = "Будет следующим"
    override val addToQueue = "В очередь"
    override val addedToQueue = "Добавлено в очередь"
    override val addFavorite = "В избранное"
    override val removeFavorite = "Убрать из избранного"
    override val addToPlaylistMenu = "В плейлист…"
    override val addToPlaylist = "В плейлист"
    override val removeFromPlaylist = "Убрать из плейлиста"
    override val rename = "Переименовать"
    override val deletePlaylist = "Удалить плейлист"
    override val favorites = "Избранное"
    override val newPlaylist = "Новый плейлист"
    override val create = "Создать"
    override val save = "Сохранить"
    override val cancel = "Отмена"
    override val delete = "Удалить"
    override val playlistCreated = "Плейлист создан"
    override val playlistName = "Название"
    override val tracksStay = "Треки останутся в поиске и избранном."
    override val more = "Ещё"
    override val back = "Назад"
    override val shuffle = "Перемешать"
    override val empty = "Пока пусто"
    override val collapse = "Свернуть"
    override val queue = "Очередь"
    override val clear = "Очистить"
    override val closeQueue = "Закрыть очередь"
    override val removeFromQueue = "Убрать из очереди"
    override val myWaveLoading = "Моя волна · загрузка"
    override val myWaveOnTheGo = "Моя волна · подбирается на ходу"
    override val loading = "Загрузка"
    override val openPlayer = "Открыть плеер"
    override val previous = "Предыдущий"
    override val next = "Следующий"
    override val repeat = "Повтор"
    override val play = "Играть"
    override val volume = "Громкость"
    override val mute = "Выключить звук"
    override val unmute = "Включить звук"
    override val cantPlay = "Не удалось воспроизвести трек"
    override val cantFindMore = "Не получилось подобрать ещё. Проверь интернет"
    override val nothingFound = "Ничего не нашлось"
    override val youtubeLimited = "YouTube временно ограничил запросы. Попробуй позже"
    override val noYoutube = "Нет соединения с YouTube"
    override val searching = "Ищу"
    override val recentSearches = "Недавние запросы"
    override val searchPlaceholder = "Артисты и треки"
    override val clearSearch = "Очистить поиск"
    override val forgetSearch = "Убрать запрос"
    override val openEcho = "Открыть Echo"
    override val quit = "Выйти"
    override val inTrayTitle = "Echo свёрнута в трей"
    override val inTrayText = "Музыка играет дальше. Открыть или выйти — через значок в трее"
    override val needVlc = "Для воспроизведения нужен VLC 3 (64-bit): videolan.org"
    override fun alreadyIn(name: String) = "Уже есть в «$name»"
    override fun addedTo(name: String) = "Добавлено в «$name»"
    override fun deleteQuestion(name: String) = "Удалить «$name»?"
    override fun myWaveWith(artist: String) = "Моя волна · $artist"
    override fun error(message: String?) = "Ошибка: $message"
    override fun searchError(message: String) = "Ошибка поиска: $message"
    override fun ofLength(time: String) = "из $time"
    override fun crashed(error: String, log: String) = "Echo закрылась из-за ошибки:\n$error\n\nПодробности в $log"
    override fun tracks(n: Int): String {
        val word = when {
            n % 100 in 11..14 -> "треков"
            n % 10 == 1 -> "трек"
            n % 10 in 2..4 -> "трека"
            else -> "треков"
        }
        return "$n $word"
    }
}

object EnStrings : Strings() {
    override val settings = "Settings"
    override val appearance = "Appearance"
    override val theme = "Theme"
    override val themeHint = "“Like Windows” follows the system"
    override val themeDark = "Dark"
    override val themeLight = "Light"
    override val themeSystem = "Like Windows"
    override val language = "Language"
    override val about = "About"
    override fun version(v: String) = "Version $v"
    override val allVersions = "All versions"

    override val navWave = "Wave"
    override val navSearch = "Search"
    override val navMine = "Library"
    override val myWave = "My wave"
    override val waveHint = "More like what you listen to the end. What you skip right away won’t come back"
    override val waveNeedsHistory = "Add a couple of favorites or listen to something — the wave will tune in"
    override val waveFailed = "Couldn’t put the wave together. Check your connection"
    override val listen = "Listen"
    override val picking = "Picking"
    override val pause = "Pause"
    override val again = "Start over"
    override val resume = "Resume"
    override val recently = "Recently played"
    override val playNext = "Play next"
    override val willPlayNext = "Plays next"
    override val addToQueue = "Add to queue"
    override val addedToQueue = "Added to queue"
    override val addFavorite = "Add to favorites"
    override val removeFavorite = "Remove from favorites"
    override val addToPlaylistMenu = "Add to playlist…"
    override val addToPlaylist = "Add to playlist"
    override val removeFromPlaylist = "Remove from playlist"
    override val rename = "Rename"
    override val deletePlaylist = "Delete playlist"
    override val favorites = "Favorites"
    override val newPlaylist = "New playlist"
    override val create = "Create"
    override val save = "Save"
    override val cancel = "Cancel"
    override val delete = "Delete"
    override val playlistCreated = "Playlist created"
    override val playlistName = "Name"
    override val tracksStay = "The tracks stay in search and favorites."
    override val more = "More"
    override val back = "Back"
    override val shuffle = "Shuffle"
    override val empty = "Nothing here yet"
    override val collapse = "Collapse"
    override val queue = "Queue"
    override val clear = "Clear"
    override val closeQueue = "Close queue"
    override val removeFromQueue = "Remove from queue"
    override val myWaveLoading = "My wave · loading"
    override val myWaveOnTheGo = "My wave · picked as it plays"
    override val loading = "Loading"
    override val openPlayer = "Open player"
    override val previous = "Previous"
    override val next = "Next"
    override val repeat = "Repeat"
    override val play = "Play"
    override val volume = "Volume"
    override val mute = "Mute"
    override val unmute = "Unmute"
    override val cantPlay = "Couldn’t play the track"
    override val cantFindMore = "Couldn’t find more. Check your connection"
    override val nothingFound = "Nothing found"
    override val youtubeLimited = "YouTube is limiting requests for now. Try again later"
    override val noYoutube = "Can’t reach YouTube"
    override val searching = "Searching"
    override val recentSearches = "Recent searches"
    override val searchPlaceholder = "Artists and tracks"
    override val clearSearch = "Clear search"
    override val forgetSearch = "Remove search"
    override val openEcho = "Open Echo"
    override val quit = "Quit"
    override val inTrayTitle = "Echo is in the tray"
    override val inTrayText = "The music keeps playing. Open or quit from the tray icon"
    override val needVlc = "Echo needs VLC 3 (64-bit) to play music: videolan.org"
    override fun alreadyIn(name: String) = "Already in “$name”"
    override fun addedTo(name: String) = "Added to “$name”"
    override fun deleteQuestion(name: String) = "Delete “$name”?"
    override fun myWaveWith(artist: String) = "My wave · $artist"
    override fun error(message: String?) = "Error: $message"
    override fun searchError(message: String) = "Search error: $message"
    override fun ofLength(time: String) = "of $time"
    override fun crashed(error: String, log: String) = "Echo closed after an error:\n$error\n\nDetails in $log"
    override fun tracks(n: Int) = if (n == 1) "1 track" else "$n tracks"
}
