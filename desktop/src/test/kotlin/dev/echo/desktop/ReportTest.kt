package dev.echo.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class ReportTest {

    @After
    fun reset() {
        Lang.current = Language.Ru
        ErrorLog.clear()
    }

    private fun diagnostics(log: List<String> = emptyList()) = Diagnostics(
        version = "1.0.21", os = "Windows 11 10.0, amd64", java = "21", vlc = "3.0.21",
        language = "ru", theme = "Dark", playerError = "Не удалось воспроизвести трек", log = log, crash = null,
    )

    @Test
    fun bodyHasTheWordsTheDetailsAndARoomForTheScreenshot() {
        val body = reportBody("Пропал звук после перемотки", diagnostics(listOf("12:00:01  oops")), withScreenshot = true)
        assertTrue(body.contains("Пропал звук после перемотки"))
        assertTrue(body.contains("Echo 1.0.21"))
        assertTrue(body.contains("VLC 3.0.21"))
        assertTrue(body.contains("Не удалось воспроизвести трек"))
        assertTrue(body.contains("12:00:01  oops"))
        assertTrue("место для скриншота", body.contains("Ctrl+V"))
        assertTrue(body.contains(diagnostics().code))
        assertFalse(reportBody("x", diagnostics(), withScreenshot = false).contains("Ctrl+V"))
    }

    @Test
    fun codeIsStableAndShort() {
        assertEquals(diagnostics().code, diagnostics(listOf("other log")).code)
        assertTrue(diagnostics().code.matches(Regex("E-[0-9A-F]{6}")))
    }

    @Test
    fun titleIsTheStartOfTheDescription() {
        assertEquals("Не играет", reportTitle("Не играет\nвообще"))
        assertTrue(reportTitle("а".repeat(200)).length <= 70)
        assertTrue(reportTitle("  ").contains("Echo"))
    }

    /** A huge log can't make the link too long for the browser: old lines go first. */
    @Test
    fun linkStaysShortAndKeepsTheWords() {
        val log = (1..400).map { "12:00:%02d  line number $it with some words".format(it % 60) }
        val body = reportBody("Мои слова", diagnostics(log), withScreenshot = false)
        val url = issueUrl("Заголовок", body)
        assertTrue(url.length <= 7_000)
        assertTrue(url.startsWith(ISSUES_URL))
        val decoded = URLDecoder.decode(url.substringAfter("body="), Charsets.UTF_8)
        assertTrue(decoded.contains("Мои слова"))
        assertTrue("свежие строки остаются", decoded.contains("line number 400"))
        assertFalse("старые уходят", decoded.contains("line number 1 with"))
    }

    /** The Telegram message is plain, fits Telegram, and opens the chat with the developer. */
    @Test
    fun telegramMessageFitsAndKeepsTheWords() {
        val log = (1..400).map { "12:00:%02d  line number $it with some words".format(it % 60) }
        val text = telegramText("Мои слова", diagnostics(log))
        assertTrue(text.length <= 3_500)
        assertTrue(text.contains("Мои слова"))
        assertTrue(text.contains(diagnostics().code))
        assertTrue("свежие строки остаются", text.contains("line number 400"))
        assertFalse("старые уходят", text.contains("line number 1 with"))
        assertFalse("без разметки GitHub", text.contains("###") || text.contains("```"))
        val url = telegramUrl(text)
        assertTrue(url.startsWith("https://t.me/TomiRoba?text="))
        assertEquals(text, URLDecoder.decode(url.substringAfter("text="), Charsets.UTF_8))
    }

    @Test
    fun pathsDontNameThePerson() {
        val home = System.getProperty("user.home")
        val line = Diagnostics.private("cannot read $home\\Music\\a.mp3")
        assertFalse(line.contains(home))
        assertTrue(line.contains("~"))
    }

    @Test
    fun errorStreamIsKept() {
        ErrorLog.clear()
        ErrorLog.install()
        System.err.println("что-то сломалось")
        assertTrue(ErrorLog.recent().any { it.endsWith("что-то сломалось") })
    }

    /** Every language has every text, and the report speaks the chosen one. */
    @Test
    fun everyLanguageWorks() {
        for (language in Language.entries) {
            Lang.current = language
            assertTrue(language.code, S.settings.isNotBlank() && S.reportProblem.isNotBlank())
            assertTrue(language.code, S.tracks(5).contains("5"))
            assertTrue(language.code, reportBody("x", diagnostics(), false).contains(S.details))
        }
    }
}
