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
}
