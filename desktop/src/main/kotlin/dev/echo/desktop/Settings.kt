package dev.echo.desktop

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

    /** Dark, light or like Windows. */
    var theme: ThemeMode
        get() = ThemeMode.entries.find { it.name == props.getProperty("theme") } ?: ThemeMode.Dark
        set(value) {
            props.setProperty("theme", value.name)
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

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.outputStream().use { props.store(it, "Echo") }
        }
    }
}

/** How many launches show the line explaining "My wave". */
const val WAVE_HINT_LAUNCHES = 6
