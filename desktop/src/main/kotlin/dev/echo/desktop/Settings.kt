package dev.echo.desktop

import dev.echo.player.data.QualityMode
import java.io.File
import java.util.Properties

/** Small things Echo remembers between launches, in a plain properties file. */
class Settings(private val file: File) {
    private val props = Properties().apply {
        runCatching { file.inputStream().use(::load) }
    }

    var volume: Int
        get() = props.getProperty("volume")?.toIntOrNull()?.coerceIn(0, 100) ?: 100
        set(value) {
            props.setProperty("volume", value.coerceIn(0, 100).toString())
            save()
        }

    /** Repeat off, the whole queue or one track; until picked, the whole queue. */
    var repeat: Repeat
        get() = Repeat.entries.find { it.name == props.getProperty("repeat") } ?: Repeat.All
        set(value) {
            props.setProperty("repeat", value.name)
            save()
        }

    /** Dark, light or like Windows. */
    var theme: ThemeMode
        get() = ThemeMode.entries.find { it.name == props.getProperty("theme") } ?: ThemeMode.Dark
        set(value) {
            props.setProperty("theme", value.name)
            save()
        }

    /** The icon of the window and the shortcuts; null, also until picked, follows the theme (see [ThemeIcon]). */
    var appIcon: ThemeMode?
        get() = ThemeIcon.load(props.getProperty("appIcon"))
        set(value) {
            props.setProperty("appIcon", ThemeIcon.save(value))
            save()
        }

    /** The full player's look: the record, until the plain cover is picked. */
    var playerStyle: PlayerStyle
        get() = PlayerStyle.entries.find { it.name == props.getProperty("playerStyle") } ?: PlayerStyle.Vinyl
        set(value) {
            props.setProperty("playerStyle", value.name)
            save()
        }

    /** The interface language; until one is picked, the system's. */
    var language: Language
        get() = Language.of(props.getProperty("language")) ?: Language.ofSystem()
        set(value) {
            props.setProperty("language", value.code)
            save()
        }

    /** Light graphics (see [Graphics]); until picked, on for weak computers only. */
    var liteGraphics: Boolean
        get() = props.getProperty("liteGraphics")?.toBooleanStrictOrNull() ?: Graphics.weakMachine
        set(value) {
            props.setProperty("liteGraphics", value.toString())
            save()
        }

    /** The moving scenes of the colour themes (see [Scenery]); until picked, on except on weak computers. */
    var liveBackground: Boolean
        get() = props.getProperty("liveBackground")?.toBooleanStrictOrNull() ?: !Graphics.weakMachine
        set(value) {
            props.setProperty("liveBackground", value.toString())
            save()
        }

    /**
     * The small player outside the window (see Island.kt): the island until picked. Before there
     * was a choice it was the island on or off, which still counts.
     */
    var miniPlayer: MiniPlayer
        get() = MiniPlayer.entries.find { it.name == props.getProperty("miniPlayer") }
            ?: when (props.getProperty("island")?.toBooleanStrictOrNull()) {
                false -> MiniPlayer.Off
                else -> MiniPlayer.Island
            }
        set(value) {
            props.setProperty("miniPlayer", value.name)
            props.remove("island")
            save()
        }

    /** Where on the taskbar the taskbar player sits; the left until picked. */
    var taskbarSide: TaskbarSide
        get() = TaskbarSide.entries.find { it.name == props.getProperty("taskbarSide") } ?: TaskbarSide.Left
        set(value) {
            props.setProperty("taskbarSide", value.name)
            save()
        }

    /** The taskbar player also shows other apps' media while Echo is quiet; on until turned off. */
    var otherMedia: Boolean
        get() = props.getProperty("otherMedia")?.toBooleanStrictOrNull() ?: true
        set(value) {
            props.setProperty("otherMedia", value.toString())
            save()
        }

    /** "Listening to …" in Discord (see Discord.kt); on until turned off. */
    var discord: Boolean
        get() = props.getProperty("discord")?.toBooleanStrictOrNull() ?: true
        set(value) {
            props.setProperty("discord", value.toString())
            save()
        }

    /** The smooth transition between tracks, in seconds (see Crossfade.kt); off (0) until picked. */
    var crossfade: Int
        get() = props.getProperty("crossfade")?.toIntOrNull()?.takeIf { it in TrackFade.choices } ?: 0
        set(value) {
            props.setProperty("crossfade", value.toString())
            save()
        }

    /** Audio quality: follow the connection (until picked), always the best, or always light. */
    var audioQuality: QualityMode
        get() = QualityMode.entries.find { it.name == props.getProperty("audioQuality") } ?: QualityMode.Auto
        set(value) {
            props.setProperty("audioQuality", value.name)
            save()
        }

    /** Global hotkeys working outside Echo's window (see Hotkeys.kt); on until turned off. */
    var globalHotkeys: Boolean
        get() = props.getProperty("globalHotkeys")?.toBooleanStrictOrNull() ?: true
        set(value) {
            props.setProperty("globalHotkeys", value.toString())
            save()
        }

    /** Each hotkey's combination: the default until changed, null once cleared. */
    var hotkeys: Map<HotkeyAction, KeyCombo?>
        get() = HotkeyAction.entries.associateWith { action ->
            val saved = props.getProperty("hotkey.${action.name}")
            when {
                saved == null -> action.default
                saved.isBlank() -> null
                else -> KeyCombo.parse(saved) ?: action.default
            }
        }
        set(value) {
            HotkeyAction.entries.forEach { props.setProperty("hotkey.${it.name}", value[it]?.toString().orEmpty()) }
            save()
        }

    /** Where the island was dragged to: the middle of its top edge, on screen; null: top centre. */
    var islandAt: Pair<Int, Int>?
        get() {
            val x = props.getProperty("islandX")?.toIntOrNull() ?: return null
            val y = props.getProperty("islandY")?.toIntOrNull() ?: return null
            return x to y
        }
        set(value) {
            if (value == null) {
                props.remove("islandX")
                props.remove("islandY")
            } else {
                props.setProperty("islandX", value.first.toString())
                props.setProperty("islandY", value.second.toString())
            }
            save()
        }

    /** Launches that have shown the line explaining "My wave"; after a few it's left out. */
    var waveHintShows: Int
        get() = props.getProperty("waveHintShows")?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        set(value) {
            props.setProperty("waveHintShows", value.coerceAtLeast(0).toString())
            save()
        }

    /** True on the first [WAVE_HINT_LAUNCHES] launches, counting this one. Call once per launch. */
    fun takeWaveHint(): Boolean {
        if (waveHintShows >= WAVE_HINT_LAUNCHES) return false
        waveHintShows += 1
        return true
    }

    /** Your own picture behind the app (a copy in the data folder); null: none. See Backdrop.kt. */
    var backdrop: String?
        get() = props.getProperty("backdrop")?.takeIf { it.isNotBlank() }
        set(value) {
            if (value == null) props.remove("backdrop") else props.setProperty("backdrop", value)
            save()
        }

    /** The name shown in your profile; empty until you give one. See Profile.kt. */
    var profileName: String
        get() = props.getProperty("profileName").orEmpty()
        set(value) {
            props.setProperty("profileName", value.trim())
            save()
        }

    /** Your avatar (a copy in the data folder); null: the letter of your name. See Profile.kt. */
    var avatar: String?
        get() = props.getProperty("avatar")?.takeIf { it.isNotBlank() }
        set(value) {
            if (value == null) props.remove("avatar") else props.setProperty("avatar", value)
            save()
        }

    /** Which picture the avatar is (new with every one), so the account knows when to send it. See CloudSync. */
    var avatarId: String?
        get() = props.getProperty("avatarId")?.takeIf { it.isNotBlank() }
        set(value) {
            if (value == null) props.remove("avatarId") else props.setProperty("avatarId", value)
            save()
        }

    /** When the profile was last edited, on any device (ms); 0 before profiles synced. */
    var profileChangedAt: Long
        get() = props.getProperty("profileChangedAt")?.toLongOrNull() ?: 0L
        set(value) {
            props.setProperty("profileChangedAt", value.toString())
            save()
        }

    /** Echo looks for a new version on GitHub by itself (see Updates.kt); on until turned off. */
    var autoUpdates: Boolean
        get() = props.getProperty("autoUpdates")?.toBooleanStrictOrNull() ?: true
        set(value) {
            props.setProperty("autoUpdates", value.toString())
            save()
        }

    /** "Later" on the update notice: which version, and until when it stays quiet. */
    var updateSnooze: UpdateSnooze
        get() = UpdateSnooze(
            props.getProperty("updateLaterVersion")?.takeIf { it.isNotBlank() },
            props.getProperty("updateLaterUntil")?.toLongOrNull() ?: 0L,
        )
        set(value) {
            if (value.version == null) props.remove("updateLaterVersion") else props.setProperty("updateLaterVersion", value.version)
            props.setProperty("updateLaterUntil", value.until.toString())
            save()
        }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.outputStream().use { props.store(it, "Echo") }
        }
    }
}

/** How many launches show the line explaining "My wave". */
const val WAVE_HINT_LAUNCHES = 6
