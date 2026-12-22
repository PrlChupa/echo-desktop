package dev.echo.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import androidx.compose.ui.graphics.luminance
import java.io.File

class SettingsTest {

    /** The line under "My wave" shows on the first six launches, then never again. */
    @Test
    fun waveHintShowsOnTheFirstLaunchesOnly() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            // A fresh Settings per launch, reading what the last one wrote.
            val shown = (1..9).map { Settings(file).takeWaveHint() }
            assertEquals(List(6) { true } + List(3) { false }, shown)
        } finally {
            file.delete()
        }
    }

    /** Audio quality: Auto until picked, and what was picked after a restart. */
    @Test
    fun audioQualityIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(dev.echo.player.data.QualityMode.Auto, Settings(file).audioQuality)
            Settings(file).audioQuality = dev.echo.player.data.QualityMode.Economy
            assertEquals(dev.echo.player.data.QualityMode.Economy, Settings(file).audioQuality)
        } finally {
            file.delete()
        }
    }

    /** Every colour theme has its name, and text on it reads: 7:1 on the ground, 4.5:1 on the accent and in small print. */
    @Test
    fun colourThemesRead() {
        fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Float {
            val (x, y) = listOf(a.luminance(), b.luminance()).sortedDescending()
            return (x + 0.05f) / (y + 0.05f)
        }
        for (mode in ThemeMode.entries.filter { it >= ThemeMode.Forest }) {
            val p = Ink.paletteOf(mode)
            assertTrue("$mode: текст", contrast(p.text, p.background) >= 7f)
            assertTrue("$mode: кнопка", contrast(p.accent, p.background) >= 4.5f)
            assertTrue("$mode: подписи", contrast(p.muted, p.background) >= 4.5f)
            Language.entries.forEach { assertTrue(themeName(mode, it.code).isNotBlank()) }
        }
    }

    /** The theme and the language picked in settings are there after a restart. */
    @Test
    fun themeAndLanguageAreRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(ThemeMode.Dark, Settings(file).theme)
            Settings(file).theme = ThemeMode.Light
            Settings(file).language = Language.En
            assertEquals(ThemeMode.Light, Settings(file).theme)
            assertEquals(Language.En, Settings(file).language)
        } finally {
            file.delete()
        }
    }

    /** The repeat mode survives a restart; until picked (or unreadable), the whole queue repeats. */
    @Test
    fun repeatIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(Repeat.All, Settings(file).repeat)
            Settings(file).repeat = Repeat.Off
            assertEquals(Repeat.Off, Settings(file).repeat)
            Settings(file).repeat = Repeat.One
            assertEquals(Repeat.One, Settings(file).repeat)
            file.writeText("repeat=Sometimes\n")
            assertEquals(Repeat.All, Settings(file).repeat)
        } finally {
            file.delete()
        }
    }

    /** The island until another small player is picked; where it was dragged to is kept, and can be forgotten. */
    @Test
    fun islandIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(MiniPlayer.Island, Settings(file).miniPlayer)
            assertEquals(null, Settings(file).islandAt)
            Settings(file).miniPlayer = MiniPlayer.Off
            Settings(file).islandAt = 640 to 12
            assertEquals(MiniPlayer.Off, Settings(file).miniPlayer)
            assertEquals(640 to 12, Settings(file).islandAt)
            Settings(file).islandAt = null
            assertEquals(null, Settings(file).islandAt)
            assertEquals(MiniPlayer.Off, Settings(file).miniPlayer)
        } finally {
            file.delete()
        }
    }

    /** The old island on/off becomes the island or none; once picked, the new choice wins. */
    @Test
    fun oldIslandSwitchCarriesOver() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            file.writeText("island=false\n")
            assertEquals(MiniPlayer.Off, Settings(file).miniPlayer)
            file.writeText("island=true\n")
            assertEquals(MiniPlayer.Island, Settings(file).miniPlayer)
            Settings(file).miniPlayer = MiniPlayer.Taskbar
            assertEquals(MiniPlayer.Taskbar, Settings(file).miniPlayer)
            assertEquals(false, file.readText().contains("island="))
            file.writeText("miniPlayer=Sometimes\nisland=false\n")
            assertEquals(MiniPlayer.Off, Settings(file).miniPlayer)
        } finally {
            file.delete()
        }
    }

    /** The taskbar player sits on the left until moved. */
    @Test
    fun taskbarSideIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(TaskbarSide.Left, Settings(file).taskbarSide)
            Settings(file).taskbarSide = TaskbarSide.Right
            assertEquals(TaskbarSide.Right, Settings(file).taskbarSide)
            file.writeText("taskbarSide=Middle\n")
            assertEquals(TaskbarSide.Left, Settings(file).taskbarSide)
        } finally {
            file.delete()
        }
    }

    /** Other apps' media on the taskbar is on until turned off. */
    @Test
    fun otherMediaIsOnUntilTurnedOff() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(true, Settings(file).otherMedia)
            Settings(file).otherMedia = false
            assertEquals(false, Settings(file).otherMedia)
        } finally {
            file.delete()
        }
    }

    /** The Discord status is on until turned off. */
    @Test
    fun discordIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(true, Settings(file).discord)
            Settings(file).discord = false
            assertEquals(false, Settings(file).discord)
        } finally {
            file.delete()
        }
    }

    /** The smooth transition is off until picked; only the offered lengths are taken back from the file. */
    @Test
    fun crossfadeIsRemembered() {
        val file = File.createTempFile("settings", ".properties").apply { delete() }
        try {
            assertEquals(0, Settings(file).crossfade)
            Settings(file).crossfade = 6
            assertEquals(6, Settings(file).crossfade)
            file.writeText("crossfade=7\n")
            assertEquals(0, Settings(file).crossfade)
            file.writeText("crossfade=soon\n")
            assertEquals(0, Settings(file).crossfade)
            assertEquals(listOf(0, 3, 6, 10), TrackFade.choices)
        } finally {
            file.delete()
        }
    }

    @Test
    fun languageFollowsTheSystemUntilPicked() {
        assertEquals(Language.Ru, Language.ofSystem(java.util.Locale.forLanguageTag("ru-RU")))
        assertEquals(Language.Ru, Language.ofSystem(java.util.Locale.forLanguageTag("kk-KZ")))
        assertEquals(Language.Uk, Language.ofSystem(java.util.Locale.forLanguageTag("uk-UA")))
        assertEquals(Language.De, Language.ofSystem(java.util.Locale.forLanguageTag("de-AT")))
        assertEquals(Language.Ja, Language.ofSystem(java.util.Locale.forLanguageTag("ja-JP")))
        assertEquals(Language.Zh, Language.ofSystem(java.util.Locale.forLanguageTag("zh-CN")))
        assertEquals(Language.En, Language.ofSystem(java.util.Locale.forLanguageTag("sv-SE")))
    }
}
