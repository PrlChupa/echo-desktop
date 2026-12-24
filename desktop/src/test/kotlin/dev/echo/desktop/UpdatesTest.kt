package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Collections
import kotlin.random.Random

/** The update check against a fake GitHub on localhost: versions, the answer, "Later", the download and its checks. */
@OptIn(ExperimentalTestApi::class)
class UpdatesTest {

    private val installer = Random(11).nextBytes(700 * 1024 + 5)
    private val sha = sha256(installer)

    /** What the fake API answers: tag, digest (null: none), and the asset's link. */
    private var tag = "v1.0.40"
    private var digest: String? = "sha256:$sha"
    private var assetUrl: String? = null
    private var apiCode = 200
    private var slowDownload = false
    private val headers = Collections.synchronizedList(mutableListOf<Map<String, String>>())

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/api/latest") { ex ->
            ex.use {
                headers += ex.requestHeaders.mapValues { it.value.first() }.mapKeys { it.key.lowercase() }
                when {
                    apiCode == 403 -> {
                        ex.responseHeaders.add("X-RateLimit-Remaining", "0")
                        ex.responseHeaders.add("X-RateLimit-Reset", ((System.currentTimeMillis() / 1000) + 3600).toString())
                        ex.sendResponseHeaders(403, -1)
                    }
                    apiCode != 200 -> ex.sendResponseHeaders(apiCode, -1)
                    ex.requestHeaders.getFirst("If-None-Match") == "\"$tag\"" -> ex.sendResponseHeaders(304, -1)
                    else -> {
                        val body = releaseJson().toByteArray()
                        ex.responseHeaders.add("ETag", "\"$tag\"")
                        ex.sendResponseHeaders(200, body.size.toLong())
                        ex.responseBody.write(body)
                    }
                }
            }
        }
        createContext("/dl/") { ex ->
            ex.use {
                ex.sendResponseHeaders(200, installer.size.toLong())
                if (!slowDownload) {
                    ex.responseBody.write(installer)
                } else {
                    runCatching {
                        var at = 0
                        while (at < installer.size) {
                            val n = minOf(8 * 1024, installer.size - at)
                            ex.responseBody.write(installer, at, n)
                            ex.responseBody.flush()
                            at += n
                            Thread.sleep(50)
                        }
                    }
                }
            }
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val dir = Files.createTempDirectory("updates").toFile()
    private val launched = mutableListOf<File>()

    @After
    fun tearDown() {
        Updates.updater = null
        Updates.snooze = UpdateSnooze.None
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun releaseJson(): String {
        val version = tag.removePrefix("v")
        val sample = JSONObject(resource("updates/latest-release.json"))
        val asset = sample.getJSONArray("assets").getJSONObject(0)
            .put("name", "Echo-$version.exe")
            .put("size", installer.size)
            .put("browser_download_url", assetUrl ?: "$base/dl/$tag/Echo-$version.exe")
        if (digest == null) asset.remove("digest") else asset.put("digest", digest)
        return sample.put("tag_name", tag).put("assets", JSONArray().put(asset)).toString()
    }

    private fun updater(current: String? = "1.0.39", canInstall: Boolean = true, now: () -> Long = System::currentTimeMillis) = Updater(
        http = OkHttpClient(),
        current = AppVersionNumber.parse(current),
        dir = dir,
        canInstall = canInstall,
        launch = { launched += it },
        apiUrl = "$base/api/latest",
        trustedPrefix = "$base/dl/",
        now = now,
    )

    // Versions

    @Test
    fun versionsCompareAsNumbers() {
        val v = { s: String -> AppVersionNumber.parse(s)!! }
        assertTrue(v("1.0.9") < v("1.0.10"))
        assertTrue(v("v1.0.10") > v("1.0.9"))
        assertEquals(0, v("v1.0.39").compareTo(v("1.0.39")))
        assertEquals(0, v("1.0").compareTo(v("1.0.0")))
        assertTrue(v("2.0.0") > v("1.99.99"))
        assertEquals("1.0.10", v("v1.0.10").toString())
    }

    @Test
    fun oddTagsAreNoVersion() {
        listOf(null, "", "latest", "v", "1.0-beta", "v1.0.39-rc1", "1..2", "x1.0.0", "?").forEach {
            assertNull(it, AppVersionNumber.parse(it))
        }
    }

    // GitHub's answer

    @Test
    fun readsTheReallyShapedAnswer() {
        val r = ReleaseJson.parse(resource("updates/latest-release.json"))!!
        assertEquals("1.0.39", r.version.toString())
        assertEquals("https://github.com/TomiRoba/echo-desktop/releases/tag/v1.0.39", r.page)
        val a = r.installer!!
        assertEquals("Echo-1.0.39.exe", a.name)
        assertEquals("https://github.com/TomiRoba/echo-desktop/releases/download/v1.0.39/Echo-1.0.39.exe", a.url)
        assertEquals(85291008L, a.size)
        assertEquals("b3a23ed0006c157a24f62d5290da71cabde9b6c6e379374dc687e9e61c9fd0eb", a.sha256)
    }

    @Test
    fun draftsPrereleasesAndJunkAreSkipped() {
        val sample = resource("updates/latest-release.json")
        assertNull(ReleaseJson.parse(JSONObject(sample).put("draft", true).toString()))
        assertNull(ReleaseJson.parse(JSONObject(sample).put("prerelease", true).toString()))
        assertNull(ReleaseJson.parse(JSONObject(sample).put("tag_name", "nightly").toString()))
        assertNull(ReleaseJson.parse("<html>rate limited</html>"))
        assertNull(ReleaseJson.parse(""))
    }

    @Test
    fun missingOrOddDigestIsNoDigest() {
        val sample = JSONObject(resource("updates/latest-release.json"))
        val asset = sample.getJSONArray("assets").getJSONObject(0)
        asset.remove("digest")
        assertNull(ReleaseJson.parse(sample.toString())!!.installer!!.sha256)
        asset.put("digest", "md5:0123")
        assertNull(ReleaseJson.parse(sample.toString())!!.installer!!.sha256)
        asset.put("digest", "sha256:XYZ")
        assertNull(ReleaseJson.parse(sample.toString())!!.installer!!.sha256)
    }

    @Test
    fun aReleaseWithoutItsInstallerHasNone() {
        val sample = JSONObject(resource("updates/latest-release.json"))
        sample.getJSONArray("assets").getJSONObject(0).put("name", "Echo-1.0.38.exe")
        assertNull(ReleaseJson.parse(sample.toString())!!.installer)
    }

    // The check

    @Test
    fun aNewerReleaseIsOffered() = runBlocking {
        val u = updater()
        val s = u.check()
        assertTrue(s.toString(), s is UpdateStatus.Available)
        assertEquals("1.0.40", (s as UpdateStatus.Available).release.version.toString())
        // Only the public request, with Echo's name and version and nothing else about the listener.
        val h = headers.single()
        assertEquals("Echo/1.0.39", h["user-agent"])
        assertNull(h["authorization"])
        assertNull(h["cookie"])
    }

    @Test
    fun theSameOrOlderIsUpToDate() = runBlocking {
        tag = "v1.0.39"
        assertEquals(UpdateStatus.UpToDate, updater().check())
        tag = "v1.0.9"
        assertEquals(UpdateStatus.UpToDate, updater(current = "1.0.10").check())
    }

    @Test
    fun anUnknownOwnVersionOffersNothing() = runBlocking {
        assertEquals(UpdateStatus.UpToDate, updater(current = "?").check())
    }

    @Test
    fun failuresAreQuiet() = runBlocking {
        apiCode = 500
        val u = updater()
        assertEquals(UpdateStatus.CheckFailed, u.check())
        // Down for good: an offer already made stays.
        apiCode = 200
        u.check()
        apiCode = 500
        assertTrue(u.check() is UpdateStatus.Available)
        // Nobody listening at all.
        val dead = Updater(OkHttpClient(), AppVersionNumber.parse("1.0.39"), dir, true, {}, apiUrl = "http://127.0.0.1:1/x")
        assertEquals(UpdateStatus.CheckFailed, dead.check(manual = true))
    }

    @Test
    fun anUnchangedAnswerIsAskedWithItsTag() = runBlocking {
        val u = updater()
        u.check()
        val again = u.check()
        assertEquals("\"$tag\"", headers.last()["if-none-match"])
        assertTrue(again is UpdateStatus.Available)
    }

    @Test
    fun theRateLimitPausesAutomaticChecksOnly() = runBlocking {
        apiCode = 403
        val u = updater()
        assertEquals(UpdateStatus.CheckFailed, u.check())
        apiCode = 200
        u.check()
        assertTrue(u.skippedForLimit)
        assertEquals(1, headers.size)
        // The button still asks.
        assertTrue(u.check(manual = true) is UpdateStatus.Available)
        assertEquals(2, headers.size)
    }

    // "Later"

    @Test
    fun laterHidesThatVersionForADay() {
        val r = ReleaseJson.parse(resource("updates/latest-release.json"))!!
        val now = 1_000_000L
        val snooze = UpdateSnooze.of(r, now)
        assertTrue(snooze.hides(r, now))
        assertTrue(snooze.hides(r, now + Updater.LATER_MS - 1))
        assertFalse(snooze.hides(r, now + Updater.LATER_MS))
        // A newer version shows at once.
        assertFalse(snooze.hides(r.copy(version = AppVersionNumber.parse("1.0.40")!!), now + 1))
        assertFalse(UpdateSnooze.None.hides(r, now))
    }

    @Test
    fun settingsRememberTheSwitchAndLater() {
        val file = File(dir, "settings.properties")
        val settings = Settings(file)
        assertTrue(settings.autoUpdates)
        assertEquals(UpdateSnooze.None, settings.updateSnooze)
        settings.autoUpdates = false
        settings.updateSnooze = UpdateSnooze("1.0.40", 1234L)
        val again = Settings(file)
        assertFalse(again.autoUpdates)
        assertEquals(UpdateSnooze("1.0.40", 1234L), again.updateSnooze)
        again.updateSnooze = UpdateSnooze.None
        assertEquals(UpdateSnooze.None, Settings(file).updateSnooze)
    }

    // The download

    @Test
    fun aGoodDownloadIsCheckedAndStarted() = runBlocking {
        val u = updater()
        val release = (u.check() as UpdateStatus.Available).release
        u.install(release)
        val s = u.status.value
        assertTrue(s.toString(), s is UpdateStatus.Installing)
        val file = launched.single()
        assertEquals("Echo-1.0.40.exe", file.name)
        assertArrayEquals(installer, file.readBytes())
        assertFalse(File(dir, "Echo-1.0.40.exe.part").exists())
    }

    /** Offered a while ago, and several newer ones are out by now: the last of them is installed at once. */
    @Test
    fun theNewestIsInstalledWhateverWasOffered() = runBlocking {
        val u = updater(current = "1.0.27")
        val offered = (u.check() as UpdateStatus.Available).release
        tag = "v1.0.43"
        u.installLatest(offered)
        assertEquals("Echo-1.0.43.exe", launched.single().name)
        assertEquals("1.0.43", (u.status.value as UpdateStatus.Installing).release.version.toString())
    }

    /** GitHub silent, asking to wait, or the newer release still without its file: what was offered installs. */
    @Test
    fun whatWasOfferedInstallsWhenNothingNewerCan() = runBlocking {
        for (trouble in listOf({ apiCode = 500 }, { apiCode = 403 }, { digest = null; tag = "v1.0.41" })) {
            tag = "v1.0.40"
            digest = "sha256:$sha"
            apiCode = 200
            launched.clear()
            val u = updater()
            val offered = (u.check() as UpdateStatus.Available).release
            trouble()
            u.installLatest(offered)
            assertEquals("Echo-1.0.40.exe", launched.single().name)
        }
    }

    @Test
    fun aChangedFileIsRefused() = runBlocking {
        digest = "sha256:" + "0".repeat(64)
        val u = updater()
        u.install((u.check() as UpdateStatus.Available).release)
        assertEquals(UpdateProblem.Mismatch, (u.status.value as UpdateStatus.Failed).problem)
        assertTrue(launched.isEmpty())
        assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith("Echo-") })
    }

    @Test
    fun noChecksumNoInstall() = runBlocking {
        digest = null
        val u = updater()
        u.install((u.check() as UpdateStatus.Available).release)
        assertEquals(UpdateProblem.NoDigest, (u.status.value as UpdateStatus.Failed).problem)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun onlyEchosOwnReleasesAreDownloaded() = runBlocking {
        assetUrl = "$base/elsewhere/Echo-1.0.40.exe"
        val u = updater()
        u.install((u.check() as UpdateStatus.Available).release)
        assertEquals(UpdateProblem.WrongSource, (u.status.value as UpdateStatus.Failed).problem)
        // Echo's own address for another version is no better.
        assetUrl = "$base/dl/v1.0.38/Echo-1.0.40.exe"
        val v = updater()
        v.install((v.check() as UpdateStatus.Available).release)
        assertEquals(UpdateProblem.WrongSource, (v.status.value as UpdateStatus.Failed).problem)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun aDevBuildNeverInstalls() = runBlocking {
        val u = updater(canInstall = false)
        val release = (u.check() as UpdateStatus.Available).release
        u.install(release)
        assertTrue(u.status.value is UpdateStatus.Available)
        assertTrue(launched.isEmpty())
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun cancellingStopsTheDownloadAndCleansUp() = runBlocking {
        slowDownload = true
        val u = updater()
        val release = (u.check() as UpdateStatus.Available).release
        val job = async(Dispatchers.Default) { u.install(release) }
        withTimeout(10_000) {
            while ((u.status.value as? UpdateStatus.Downloading)?.done?.let { it > 0 } != true) delay(20)
        }
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertTrue(u.status.value.toString(), u.status.value is UpdateStatus.Available)
        assertTrue(launched.isEmpty())
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun aLauncherFailureIsSaid() = runBlocking {
        val u = Updater(
            OkHttpClient(), AppVersionNumber.parse("1.0.39"), dir, true, { throw java.io.IOException("blocked") },
            apiUrl = "$base/api/latest", trustedPrefix = "$base/dl/",
        )
        u.install((u.check() as UpdateStatus.Available).release)
        assertEquals(UpdateProblem.Launch, (u.status.value as UpdateStatus.Failed).problem)
    }

    @Test
    fun oldInstallersAreRemoved() {
        dir.mkdirs()
        File(dir, "Echo-1.0.30.exe").writeText("old")
        File(dir, "Echo-1.0.31.exe.part").writeText("half")
        File(dir, "notes.txt").writeText("keep")
        updater().cleanUp()
        assertEquals(listOf("notes.txt"), dir.list()!!.toList())
    }

    // Installed or not

    @Test
    fun onlyTheInstalledCopyCountsAsInstalled() {
        val local = "C:\\Users\\a\\AppData\\Local"
        assertTrue(InstalledEcho.installed("C:\\Users\\a\\AppData\\Local\\Echo\\Echo.exe", local, null))
        assertTrue(InstalledEcho.installed("c:\\users\\a\\appdata\\local\\echo\\Echo.exe", local, null))
        assertFalse(InstalledEcho.installed("C:\\src\\Echo-Desktop\\desktop\\build\\compose\\binaries\\main\\app\\Echo\\Echo.exe", local, null))
        assertFalse(InstalledEcho.installed("C:\\Users\\a\\AppData\\Local\\EchoOther\\Echo.exe", local, null))
        assertFalse(InstalledEcho.installed(null, local, null))
        assertFalse(InstalledEcho.installed("C:\\Users\\a\\AppData\\Local\\Echo\\Echo.exe", null, null))
    }

    @Test
    fun theFolderChosenInTheInstallerCountsToo() {
        val local = "C:\\Users\\a\\AppData\\Local"
        val chosen = "D:\\Programs\\Echo\\"
        assertTrue(InstalledEcho.installed("D:\\Programs\\Echo\\Echo.exe", local, chosen))
        assertTrue(InstalledEcho.installed("d:\\programs\\echo\\Echo.exe", local, "D:\\Programs\\Echo"))
        // The usual folder still counts (an older install), another one doesn't.
        assertTrue(InstalledEcho.installed("C:\\Users\\a\\AppData\\Local\\Echo\\Echo.exe", local, chosen))
        assertFalse(InstalledEcho.installed("D:\\Programs\\EchoOld\\Echo.exe", local, chosen))
        assertFalse(InstalledEcho.installed("D:\\Programs\\Echo\\Echo.exe", local, null))
        assertFalse(InstalledEcho.installed("D:\\Programs\\Echo\\Echo.exe", local, ""))
    }

    @Test
    fun anUpdateRunsWithoutQuestionsAndStartsEchoAgain() {
        val file = File("C:\\Users\\a\\AppData\\Roaming\\Echo\\cache\\updates\\Echo-1.0.41.exe")
        assertEquals(listOf(file.absolutePath, "/passive", "ECHO_RELAUNCH=1"), InstalledEcho.installerCommand(file))
    }

    @Test
    fun testsAreNotAnInstalledEcho() {
        assertNotNull(InstalledEcho.version())
        assertFalse(InstalledEcho.canInstall())
    }

    // On screen

    @Test
    fun theNoticeOffersTheUpdateAndLaterPutsItAway() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        val u = updater()
        runBlocking { u.check() }
        Updates.updater = u
        setContent { EchoTheme { Box { UpdateNotice() } } }
        onNodeWithTag("update-notice").assertIsDisplayed()
        onNodeWithText("Доступна версия 1.0.40").assertIsDisplayed()
        onNodeWithTag("update-notice-install").assertIsDisplayed()
        onNodeWithTag("update-notice-page").assertIsDisplayed()
        onNodeWithTag("update-notice-later").performClick()
        waitForIdle()
        onNodeWithTag("update-notice").assertDoesNotExist()
        assertEquals("1.0.40", Updates.snooze.version)
    }

    @Test
    fun aDevBuildOnlySaysAVersionIsOut() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        val u = updater(canInstall = false)
        runBlocking { u.check() }
        Updates.updater = u
        setContent { EchoTheme { Column { UpdateRows() } } }
        onNodeWithTag("update-status").assertIsDisplayed()
        onNodeWithText("Доступна версия 1.0.40").assertIsDisplayed()
        onNodeWithTag("update-install").assertDoesNotExist()
        onNodeWithTag("update-page").assertIsDisplayed()
        onNodeWithTag("update-hint").assertIsDisplayed()
    }

    @Test
    fun theAboutRowChecksByHand() = runDesktopComposeUiTest {
        Lang.current = Language.Ru
        tag = "v1.0.39"
        Updates.updater = updater()
        setContent { EchoTheme { Column { UpdateRows() } } }
        onNodeWithText("Обновления").assertIsDisplayed()
        onNodeWithTag("update-check").performClick()
        waitUntil(timeoutMillis = 5_000) { Updates.status.value == UpdateStatus.UpToDate }
        onNodeWithText("У вас последняя версия").assertIsDisplayed()
        apiCode = 500
        onNodeWithTag("update-check").performClick()
        waitUntil(timeoutMillis = 5_000) { Updates.status.value == UpdateStatus.CheckFailed }
        onNodeWithText("Не удалось проверить").assertIsDisplayed()
    }

    private fun resource(path: String) =
        javaClass.classLoader.getResourceAsStream(path)!!.use { it.readBytes().decodeToString() }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun aFailedDownloadStaysOnOfferWhenTheNextCheckFailsToo() = runBlocking {
        digest = null
        val u = updater()
        u.install((u.check() as UpdateStatus.Available).release)
        assertTrue(u.status.value is UpdateStatus.Failed)
        apiCode = 500
        assertTrue(u.check() is UpdateStatus.Failed)
        assertEquals(UpdateStatus.CheckFailed, u.check(manual = true))
    }
}
