package dev.echo.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** "1.0.10" as numbers, so 1.0.9 < 1.0.10. */
data class AppVersionNumber(val parts: List<Int>) : Comparable<AppVersionNumber> {
    override fun compareTo(other: AppVersionNumber): Int {
        for (i in 0 until maxOf(parts.size, other.parts.size)) {
            val c = parts.getOrElse(i) { 0 }.compareTo(other.parts.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return 0
    }

    override fun toString() = parts.joinToString(".")

    companion object {
        private val pattern = Regex("""[vV]?(\d{1,6}(?:\.\d{1,6}){0,3})""")

        /** "v1.0.10" or "1.0.10"; null for anything else ("latest", "1.0-beta", ""). */
        fun parse(text: String?): AppVersionNumber? {
            val match = pattern.matchEntire(text?.trim() ?: return null) ?: return null
            return AppVersionNumber(match.groupValues[1].split('.').map { it.toInt() })
        }
    }
}

/** The installer of a release, as GitHub lists it. [sha256] is lower-case hex, null if GitHub gave none. */
data class ReleaseAsset(val name: String, val url: String, val size: Long, val sha256: String?)

/** A published release: its version, its page and the installer for it (null if it has none). */
data class Release(val version: AppVersionNumber, val page: String, val installer: ReleaseAsset?)

/** GitHub's "latest release" answer. */
object ReleaseJson {
    /** The release, or null for a draft, a pre-release, an odd tag or anything unreadable. */
    fun parse(json: String): Release? = runCatching {
        val o = JSONObject(json)
        if (o.optBoolean("draft") || o.optBoolean("prerelease")) return null
        val version = AppVersionNumber.parse(o.optString("tag_name")) ?: return null
        val page = o.optString("html_url").takeIf { it.startsWith("https://") } ?: RELEASES_URL
        val assets = o.optJSONArray("assets")
        val wanted = "Echo-$version.exe"
        val installer = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
            .find { it.optString("name") == wanted }
            ?.let { a ->
                val digest = a.optString("digest").takeIf { it.startsWith("sha256:", ignoreCase = true) }
                    ?.substringAfter(':')?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
                ReleaseAsset(a.optString("name"), a.optString("browser_download_url"), a.optLong("size", -1), digest)
            }
        Release(version, page, installer)
    }.getOrNull()
}

/** What the update check is doing, for the notice and the About card. */
sealed interface UpdateStatus {
    /** Not asked yet this run. */
    data object Unknown : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data object CheckFailed : UpdateStatus
    data class Available(val release: Release) : UpdateStatus
    /** [total] is -1 while unknown. */
    data class Downloading(val release: Release, val done: Long, val total: Long) : UpdateStatus
    /** Checked and handed to the installer, which closes Echo. */
    data class Installing(val release: Release, val file: File) : UpdateStatus
    data class Failed(val release: Release, val problem: UpdateProblem) : UpdateStatus
}

enum class UpdateProblem {
    /** The download broke off. */
    Network,
    /** GitHub gave no checksum for the file: nothing to check it against, so it isn't run. */
    NoDigest,
    /** The file isn't the one GitHub lists: changed or damaged on the way. */
    Mismatch,
    /** The link doesn't lead to Echo's own releases. */
    WrongSource,
    /** Windows wouldn't start the installer. */
    Launch,
}

/**
 * Echo looks for its own new versions on GitHub and, when asked, downloads the installer,
 * checks it against the SHA-256 GitHub lists for it and starts it.
 * The only request is GitHub's public "latest release" (and the file itself): nothing about
 * the listener goes with it.
 *
 * [current] is this build's version (null: unknown, so nothing is offered); [canInstall] is
 * false for a build that wasn't installed (dev runs, tests): those only say a version exists.
 * [launch] starts the installer; it returns once the installer is running.
 */
class Updater(
    private val http: OkHttpClient,
    private val current: AppVersionNumber?,
    private val dir: File,
    val canInstall: Boolean,
    private val launch: (File) -> Unit,
    private val apiUrl: String = LATEST_RELEASE_API,
    /** Downloads must start here; a test points it at its own server. */
    private val trustedPrefix: String = TRUSTED_DOWNLOADS,
    private val userAgent: String = "Echo/${current ?: "?"}",
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _status = MutableStateFlow<UpdateStatus>(UpdateStatus.Unknown)
    val status: StateFlow<UpdateStatus> = _status.asStateFlow()

    /** GitHub's tag for the last answer: an unchanged answer then costs nothing of the hourly limit. */
    private var etag: String? = null
    private var lastRelease: Release? = null
    /** GitHub said "too many requests": no automatic check before this time. */
    private var quietUntil = 0L

    /** True if the last automatic check was skipped for the rate limit (for tests). */
    internal var skippedForLimit = false
        private set

    /**
     * Asks GitHub for the latest release. [manual]: the listener pressed the button, so it runs
     * even while GitHub asked to wait. Never throws.
     */
    suspend fun check(manual: Boolean = false): UpdateStatus = withContext(Dispatchers.IO) {
        skippedForLimit = false
        val busy = _status.value
        if (busy is UpdateStatus.Downloading || busy is UpdateStatus.Installing) return@withContext busy
        if (!manual && now() < quietUntil) {
            skippedForLimit = true
            return@withContext busy
        }
        if (manual) _status.value = UpdateStatus.Checking
        val result = runCatching { fetchLatest() }.getOrNull()
        val next = when {
            // A known release stays on offer, also after its download failed.
            result == null -> if (manual || (busy !is UpdateStatus.Available && busy !is UpdateStatus.Failed)) UpdateStatus.CheckFailed else busy
            current != null && result.version > current -> UpdateStatus.Available(result)
            else -> UpdateStatus.UpToDate
        }
        _status.value = next
        next
    }

    private fun fetchLatest(client: OkHttpClient = http): Release? {
        val request = Request.Builder().url(apiUrl)
            .header("User-Agent", userAgent)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .apply { etag?.let { header("If-None-Match", it) } }
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 304) return lastRelease
            if (response.code == 403 || response.code == 429) {
                val reset = response.header("X-RateLimit-Reset")?.toLongOrNull()?.times(1000)
                val retry = response.header("Retry-After")?.toLongOrNull()?.times(1000)?.plus(now())
                quietUntil = maxOf(reset ?: 0L, retry ?: 0L, now() + 60 * 60 * 1000L)
                return null
            }
            if (!response.isSuccessful) return null
            val release = ReleaseJson.parse(response.body.string()) ?: return null
            lastRelease = release
            etag = response.header("ETag")
            return release
        }
    }

    /**
     * "Update" was pressed on [offered]. The notice may be hours old and a newer version out since:
     * GitHub is asked once more, and the newest is installed at once, never one version after
     * another. If GitHub doesn't answer soon, or the newest can't be installed yet (its file is
     * still being uploaded), it's [offered].
     */
    suspend fun installLatest(offered: Release) = withContext(Dispatchers.IO) {
        if (!canInstall) return@withContext
        // Shows that the press was taken, and keeps a check from changing the offer meanwhile.
        _status.value = UpdateStatus.Downloading(offered, 0, offered.installer?.size ?: -1)
        val newest = if (now() < quietUntil) null else runCatching {
            fetchLatest(http.newBuilder().callTimeout(ASK_AGAIN_MS, TimeUnit.MILLISECONDS).build())
        }.getOrNull()?.takeIf { it.version > offered.version && it.installer?.sha256 != null }
        if (!isActive) _status.value = UpdateStatus.Available(newest ?: offered)
        ensureActive()
        install(newest ?: offered)
    }

    /**
     * Downloads the installer of [release] with its progress in [status], checks it and starts
     * it. Cancelling the coroutine stops the download and removes the part.
     */
    suspend fun install(release: Release) = withContext(Dispatchers.IO) {
        if (!canInstall) return@withContext
        val asset = release.installer
        val problem = when {
            asset == null || !fromEcho(asset, release) -> UpdateProblem.WrongSource
            asset.sha256 == null -> UpdateProblem.NoDigest
            else -> null
        }
        if (problem != null || asset == null) {
            _status.value = UpdateStatus.Failed(release, problem ?: UpdateProblem.WrongSource)
            return@withContext
        }
        cleanUp(keep = null)
        dir.mkdirs()
        val part = File(dir, asset.name + ".part")
        val file = File(dir, asset.name)
        _status.value = UpdateStatus.Downloading(release, 0, asset.size)
        val outcome = try {
            download(asset, part) { done, total -> _status.value = UpdateStatus.Downloading(release, done, total) }
        } catch (e: Exception) {
            // Cancelled: the call was closed under the read, which surfaces as an IOException.
            if (e is CancellationException || !currentCoroutineContext().isActive) {
                part.delete()
                _status.value = UpdateStatus.Available(release)
                throw (e as? CancellationException ?: CancellationException("Update cancelled"))
            }
            null
        }
        if (outcome == null) {
            part.delete()
            _status.value = UpdateStatus.Failed(release, UpdateProblem.Network)
            return@withContext
        }
        if (!outcome.equals(asset.sha256, ignoreCase = true)) {
            part.delete()
            ErrorLog.add("Update ${release.version}: SHA-256 $outcome, GitHub lists ${asset.sha256}")
            _status.value = UpdateStatus.Failed(release, UpdateProblem.Mismatch)
            return@withContext
        }
        file.delete()
        if (!part.renameTo(file)) {
            part.delete()
            _status.value = UpdateStatus.Failed(release, UpdateProblem.Network)
            return@withContext
        }
        _status.value = UpdateStatus.Installing(release, file)
        try {
            launch(file)
        } catch (e: Exception) {
            ErrorLog.add("Update ${release.version}: installer didn't start: $e")
            _status.value = UpdateStatus.Failed(release, UpdateProblem.Launch)
        }
    }

    /** The listener closed the error: back to offering the update. */
    fun dismissProblem() {
        val s = _status.value
        if (s is UpdateStatus.Failed) _status.value = UpdateStatus.Available(s.release)
    }

    /** Only Echo's own release of that very version, over https (or the test server). */
    private fun fromEcho(asset: ReleaseAsset, release: Release): Boolean =
        asset.name == "Echo-${release.version}.exe" &&
            asset.url == "${trustedPrefix}v${release.version}/${asset.name}"

    /** Writes the file to [to] and returns its SHA-256 in hex; null if it came short or long. */
    private suspend fun download(asset: ReleaseAsset, to: File, progress: (Long, Long) -> Unit): String? {
        // Never from https down to http on a redirect.
        val client = http.newBuilder().followSslRedirects(trustedPrefix.startsWith("http://")).build()
        val request = Request.Builder().url(asset.url).header("User-Agent", userAgent).build()
        val call = client.newCall(request)
        val context = currentCoroutineContext()
        // Cancel closes the connection at once, even in the middle of a read.
        @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
        val stop = context[Job]?.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { call.cancel() }
        try {
            return read(call, asset, to, progress)
        } finally {
            stop?.dispose()
        }
    }

    private fun read(call: okhttp3.Call, asset: ReleaseAsset, to: File, progress: (Long, Long) -> Unit): String? {
        call.execute().use { response ->
            if (!response.isSuccessful) return null
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: asset.size
            if (asset.size > 0 && total != asset.size) return null
            val digest = MessageDigest.getInstance("SHA-256")
            var done = 0L
            var shown = -1L
            body.byteStream().use { input ->
                to.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        done += n
                        // A step of the bar every half per cent is plenty.
                        if (total <= 0 || done - shown >= total / 200 || done == total) {
                            shown = done
                            progress(done, total)
                        }
                    }
                }
            }
            if (asset.size > 0 && done != asset.size) return null
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }

    /** Removes installers left from earlier updates (and broken-off downloads), except [keep]. */
    fun cleanUp(keep: File? = null) {
        dir.listFiles()?.forEach { f ->
            if (f != keep && (f.name.endsWith(".exe") || f.name.endsWith(".part"))) runCatching { f.delete() }
        }
    }

    companion object {
        /** How long a press on "Update" may wait for GitHub's word on a newer version. */
        private const val ASK_AGAIN_MS = 4_000L
        /** echo-desktop by its number, not its name: a freed account name can be taken by anyone, the number can't. */
        const val LATEST_RELEASE_API = "https://api.github.com/repositories/1492895748/releases/latest"
        const val TRUSTED_DOWNLOADS = "https://github.com/TomiRoba/echo-desktop/releases/download/"
        /** How often a running Echo asks again. */
        const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
        /** "Later" hides the notice this long (or until a newer version). */
        const val LATER_MS = 24 * 60 * 60 * 1000L
    }
}

/** "Later" on the notice: that version stays quiet for a day; a newer one shows at once. */
data class UpdateSnooze(val version: String?, val until: Long) {
    fun hides(release: Release, now: Long): Boolean = version == release.version.toString() && now < until

    companion object {
        val None = UpdateSnooze(null, 0)
        fun of(release: Release, now: Long) = UpdateSnooze(release.version.toString(), now + Updater.LATER_MS)
    }
}

/** Is this the installed Echo (not a dev run or a test), and which version is it? */
object InstalledEcho {
    /**
     * For checking the update flow on a dev build: makes Echo believe it is this version and
     * offer the install, while the installer is only downloaded and checked, never run.
     */
    val pretendVersion: String? = System.getenv("ECHO_TEST_PRETEND_VERSION")?.takeIf { it.isNotBlank() }

    /** The pretend run: the installer is never started and Echo doesn't quit. */
    val dryRun: Boolean get() = pretendVersion != null

    /**
     * jpackage's launcher sets [appPath]. The per-user installer puts Echo in
     * %LOCALAPPDATA%\Echo, or in the folder the listener chose, which it remembers in the
     * registry ([chosenDir], see packaging/main.wxs).
     */
    fun installed(
        appPath: String? = System.getProperty("jpackage.app-path"),
        localAppData: String? = System.getenv("LOCALAPPDATA"),
        chosenDir: String? = chosenInstallDir(),
    ): Boolean {
        if (appPath.isNullOrBlank()) return false
        val app = File(appPath).absoluteFile.path
        return listOfNotNull(localAppData?.takeIf { it.isNotBlank() }?.let { File(it, "Echo").path }, chosenDir?.takeIf { it.isNotBlank() })
            .map { File(it).absoluteFile.path.trimEnd('\\', '/') + File.separator }
            .any { app.startsWith(it, ignoreCase = true) }
    }

    /** The folder the installer was told to use (HKCU\Software\Echo\Echo, InstallDir); null if none. */
    private fun chosenInstallDir(): String? = runCatching {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return null
        val key = "Software\\Echo\\Echo"
        val hkcu = com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
        if (!com.sun.jna.platform.win32.Advapi32Util.registryValueExists(hkcu, key, "InstallDir")) return null
        com.sun.jna.platform.win32.Advapi32Util.registryGetStringValue(hkcu, key, "InstallDir")
    }.getOrNull()

    /** The running version; null if the version resource is missing. */
    fun version(): AppVersionNumber? = AppVersionNumber.parse(pretendVersion ?: AppVersion.name)

    fun canInstall(): Boolean = version() != null && (installed() || pretendVersion != null)

    /**
     * How the installer is started for an update: jpackage's setup passes its arguments on to
     * Windows Installer, so /passive shows only its progress (no questions: the folder, the
     * shortcuts and starting with Windows stay as the listener has them, see packaging/main.wxs),
     * and ECHO_RELAUNCH=1 starts the new Echo when it is done.
     */
    fun installerCommand(file: File): List<String> = listOf(file.absolutePath, "/passive", "ECHO_RELAUNCH=1")

    /** Starts the installer on its own (it outlives Echo), with nothing tied to Echo's console. */
    fun launchInstaller(file: File) {
        if (dryRun) {
            println("Update dry run: would start ${installerCommand(file).joinToString(" ")}")
            ErrorLog.add("Update dry run: would start ${file.name}")
            return
        }
        ProcessBuilder(installerCommand(file))
            .directory(file.parentFile)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    }
}
