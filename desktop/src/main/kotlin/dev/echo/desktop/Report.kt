package dev.echo.desktop

import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Where problem reports go: a new issue in the public repository, filled in by Echo. */
const val ISSUES_URL = "https://github.com/TomiRoba/echo-desktop/issues/new"

/** The developer's Telegram: reports can go straight to a chat with him. */
const val TELEGRAM_USER = "TomiRoba"

/**
 * The last lines Echo wrote to its error stream, with the time each came: what went wrong
 * lately, for a problem report. Everything still reaches the real stream too.
 */
object ErrorLog {
    private const val KEEP = 80
    private val lines = ArrayDeque<String>()
    private val time = DateTimeFormatter.ofPattern("HH:mm:ss")

    /** Starts keeping what goes to System.err. Call once, early. */
    fun install() {
        val original = System.err
        System.setErr(PrintStream(Tee(original), true, Charsets.UTF_8))
    }

    @Synchronized
    fun add(line: String) {
        if (line.isBlank()) return
        lines.addLast("${LocalDateTime.now().format(time)}  $line")
        while (lines.size > KEEP) lines.removeFirst()
    }

    @Synchronized
    fun recent(): List<String> = lines.toList()

    @Synchronized
    fun clear() = lines.clear()

    /** Writes through to [out] and hands every finished line to [add]. */
    private class Tee(private val out: OutputStream) : OutputStream() {
        private val pending = java.io.ByteArrayOutputStream()

        override fun write(b: Int) {
            out.write(b)
            if (b == '\n'.code) flushLine() else pending.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            for (i in off until off + len) {
                if (b[i] == '\n'.code.toByte()) flushLine() else pending.write(b[i].toInt())
            }
        }

        override fun flush() = out.flush()

        private fun flushLine() {
            add(pending.toString(Charsets.UTF_8).trimEnd('\r'))
            pending.reset()
        }
    }
}

/** What a report tells about this Echo and this computer; nothing personal. */
data class Diagnostics(
    val version: String,
    val os: String,
    val java: String,
    val vlc: String?,
    val language: String,
    val theme: String,
    val playerError: String?,
    val log: List<String>,
    val crash: String?,
) {
    /** A short code for the report, the same for the same version and the same troubles. */
    val code: String
        get() {
            val seed = listOf(version, playerError.orEmpty(), crash?.lineSequence()?.drop(1)?.firstOrNull().orEmpty()).joinToString("|")
            return "E-" + "%06X".format(seed.hashCode() and 0xFFFFFF)
        }

    fun asText(): String = buildString {
        appendLine("- ${S.reportCode}: $code")
        appendLine("- Echo $version")
        appendLine("- $os")
        appendLine("- Java $java")
        appendLine("- VLC ${vlc ?: "—"}")
        appendLine("- ${S.language}: $language, ${S.theme}: $theme")
        if (playerError != null) appendLine("- ${S.lastError}: $playerError")
        if (log.isNotEmpty() || crash != null) {
            appendLine()
            appendLine("```")
            log.forEach { appendLine(it) }
            if (crash != null) {
                if (log.isNotEmpty()) appendLine()
                appendLine(crash)
            }
            appendLine("```")
        }
    }.trimEnd()

    companion object {
        fun collect(vlc: String?, playerError: String?): Diagnostics = Diagnostics(
            version = AppVersion.name,
            os = "${System.getProperty("os.name")} ${System.getProperty("os.version")}, ${System.getProperty("os.arch")}",
            java = System.getProperty("java.version").orEmpty(),
            vlc = vlc,
            language = Lang.current.code,
            theme = Ink.mode.name,
            playerError = playerError,
            log = ErrorLog.recent().takeLast(30).map(::private),
            crash = lastCrash()?.let(::private),
        )

        /** The latest entry of crash.log, if it's from the last week. */
        private fun lastCrash(): String? = runCatching {
            val file = File(dataDir(), "crash.log")
            if (!file.exists() || System.currentTimeMillis() - file.lastModified() > 7L * 24 * 3600 * 1000) return null
            val text = file.readText()
            // Entries start with a timestamp line; keep the last one, at most 25 lines of it.
            val start = Regex("""(?m)^\d{4}-\d{2}-\d{2}T""").findAll(text).lastOrNull()?.range?.first ?: 0
            text.substring(start).lines().take(25).joinToString("\n").trim()
        }.getOrNull()

        /** Paths name the person: "C:\Users\Anna\…" becomes "~\…". */
        fun private(line: String): String {
            val home = System.getProperty("user.home").orEmpty()
            val user = System.getProperty("user.name").orEmpty()
            var out = line
            if (home.isNotEmpty()) out = out.replace(home, "~").replace(home.replace('\\', '/'), "~")
            if (user.length > 2) out = out.replace(user, "<user>")
            return out
        }
    }
}

/** The whole report, as it goes to GitHub or the clipboard. */
fun reportBody(description: String, diagnostics: Diagnostics, withScreenshot: Boolean): String = buildString {
    appendLine("### ${S.whatHappened}")
    appendLine(description.trim().ifEmpty { "—" })
    appendLine()
    if (withScreenshot) {
        appendLine("### ${S.screenshot}")
        appendLine(S.pasteScreenshotHere)
        appendLine()
    }
    appendLine("### ${S.details}")
    append(diagnostics.asText())
}

/** The title: the start of the description, or a plain one with the version. */
fun reportTitle(description: String): String {
    val first = description.trim().lineSequence().firstOrNull().orEmpty().trim()
    return when {
        first.isEmpty() -> "${S.problemIn} Echo ${AppVersion.name}"
        first.length <= 70 -> first
        else -> first.take(67).trimEnd() + "…"
    }
}

/**
 * The report as a Telegram message: plain text, no Markdown, under Telegram's 4096 characters.
 * A long log loses its oldest lines first, so the words and the newest errors stay.
 */
fun telegramText(description: String, diagnostics: Diagnostics, maxLength: Int = 3_500): String {
    fun build(log: List<String>, crash: String?) = buildString {
        appendLine("${S.problemIn} Echo ${diagnostics.version}")
        appendLine()
        appendLine(description.trim().ifEmpty { "—" })
        appendLine()
        appendLine("${S.reportCode}: ${diagnostics.code}")
        appendLine("Echo ${diagnostics.version} · ${diagnostics.os}")
        appendLine("Java ${diagnostics.java} · VLC ${diagnostics.vlc ?: "—"}")
        appendLine("${S.language}: ${diagnostics.language}, ${S.theme}: ${diagnostics.theme}")
        diagnostics.playerError?.let { appendLine("${S.lastError}: $it") }
        if (log.isNotEmpty() || crash != null) {
            appendLine()
            log.forEach { appendLine(it) }
            crash?.let { if (log.isNotEmpty()) appendLine(); appendLine(it) }
        }
    }.trimEnd()
    var log = diagnostics.log
    var crash = diagnostics.crash
    var text = build(log, crash)
    while (text.length > maxLength) {
        when {
            log.isNotEmpty() -> log = log.drop(1)
            crash != null -> crash = null
            else -> return text.take(maxLength - 1) + "…"
        }
        text = build(log, crash)
    }
    return text
}

/** A link that opens the chat with the developer, the message already typed. */
fun telegramUrl(text: String): String =
    "https://t.me/$TELEGRAM_USER?text=" + URLEncoder.encode(text, Charsets.UTF_8).replace("+", "%20")

/**
 * A link to a new issue with the title and the body filled in. Browsers and GitHub cut long
 * links, so the body loses log lines from the top until the link fits.
 */
fun issueUrl(title: String, body: String, maxLength: Int = 7_000): String {
    fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    fun url(b: String) = "$ISSUES_URL?title=${enc(title)}&body=${enc(b)}"
    var text = body
    var link = url(text)
    while (link.length > maxLength && text.length > 200) {
        // Drop the oldest log line inside the code block, or, failing that, the end of the text.
        val block = text.indexOf("```\n")
        val nextLine = if (block >= 0) text.indexOf('\n', block + 4) else -1
        text = if (block >= 0 && nextLine > 0 && text.indexOf("```", block + 4) > nextLine) {
            text.removeRange(block + 4, nextLine + 1)
        } else {
            text.dropLast(text.length / 10) + "…"
        }
        link = url(text)
    }
    return link
}

/** The clipboard: an image on it, text or a picture onto it. */
object Clipboard {
    fun image(): BufferedImage? = runCatching {
        val clip = Toolkit.getDefaultToolkit().systemClipboard
        if (!clip.isDataFlavorAvailable(DataFlavor.imageFlavor)) return null
        (clip.getData(DataFlavor.imageFlavor) as? Image)?.toBuffered()
    }.getOrNull()

    fun putText(text: String) {
        runCatching { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }
    }

    fun putImage(image: BufferedImage) {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(object : Transferable {
                override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
                override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
                override fun getTransferData(flavor: DataFlavor): Any = image
            }, null)
        }
    }

    private fun Image.toBuffered(): BufferedImage {
        if (this is BufferedImage) return this
        val w = getWidth(null)
        val h = getHeight(null)
        return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { it.createGraphics().apply { drawImage(this@toBuffered, 0, 0, null); dispose() } }
    }
}
