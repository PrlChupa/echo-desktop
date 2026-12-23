package dev.echo.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import dev.echo.player.data.Library
import dev.echo.player.data.LibraryDoc
import dev.echo.player.data.Track
import dev.echo.player.sync.Account
import dev.echo.player.sync.CloudApi
import dev.echo.player.sync.CloudException
import dev.echo.player.sync.CloudSync
import dev.echo.player.sync.Session
import dev.echo.player.sync.SessionStore
import dev.echo.player.sync.Stored
import dev.echo.player.sync.Supabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalTestApi::class)
class LoginTest {

    /** A server that accepts the code "good", whatever the verifier. */
    private class FakeCloud : CloudApi {
        var stored: Stored? = null
        override fun exchange(code: String, verifier: String): Session {
            if (code != "good") throw CloudException(400, "invalid code")
            assertTrue(verifier.length >= 43)
            return Session("a", "r", Long.MAX_VALUE, "u", "me@example.com")
        }
        override fun refresh(refreshToken: String) = throw CloudException(400, "no")
        override fun fetchLibrary(accessToken: String) = stored
        override fun saveLibrary(accessToken: String, doc: LibraryDoc, expectedVersion: Long): Long {
            stored = Stored(doc, expectedVersion + 1)
            return expectedVersion + 1
        }
        override fun signOut(accessToken: String) {}
    }

    private class MemoryStore : SessionStore {
        var session: Session? = null
        override fun load() = session
        override fun save(session: Session?) { this.session = session }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val supabase = Supabase(OkHttpClient(), url = "https://example.supabase.co", key = "public")

    private fun library() = Library(File.createTempFile("library", ".json").apply { delete() }).apply {
        toggleFavorite(Track("a", "A", "X", 100, null))
    }

    /** What the browser does at the end: comes back to Echo's little server. Returns the page it got. */
    private fun comeBack(port: Int, query: String): Pair<Int, String> {
        val c = URI("http://127.0.0.1:$port/auth/callback?$query").toURL().openConnection() as HttpURLConnection
        return c.responseCode to c.inputStream.bufferedReader().readText()
    }

    @Test
    fun gitHubSignInComesBackThroughTheBrowserAndSyncs() {
        val cloud = FakeCloud()
        val sync = CloudSync(library(), cloud, MemoryStore(), scope)
        var opened: String? = null
        var page: Pair<Int, String>? = null
        var signedIn = false
        val login = Login(sync, supabase, scope, port = 47991, onSignedIn = { signedIn = true }, browse = { url ->
            opened = url
            Thread { page = comeBack(47991, "code=good") }.start()
        })
        login.withGitHub()
        val until = System.currentTimeMillis() + 30_000
        while (!signedIn && System.currentTimeMillis() < until) Thread.sleep(20)

        assertTrue(opened!!.startsWith("https://example.supabase.co/auth/v1/authorize?provider=github"))
        assertTrue("redirect_to=http%3A%2F%2F127.0.0.1%3A47991%2Fauth%2Fcallback" in opened!!)
        assertTrue("code_challenge_method=s256" in opened!!)
        assertEquals(Login.Step.Idle, login.step.value)
        assertEquals("me@example.com", (sync.account.value as Account.SignedIn).email)
        assertEquals(listOf("a"), cloud.stored!!.doc.favorites.map { it.id })
        assertEquals(200, page!!.first)
        assertTrue(S.loginDoneTitle in page!!.second)
    }

    @Test
    fun aRefusalInTheBrowserIsShown() {
        val sync = CloudSync(library(), FakeCloud(), MemoryStore(), scope)
        val login = Login(sync, supabase, scope, port = 47992, browse = {
            Thread { comeBack(47992, "error=access_denied&error_description=The+user+denied+access") }.start()
        })
        login.withGitHub()
        val until = System.currentTimeMillis() + 30_000
        while (login.step.value !is Login.Step.Failed && System.currentTimeMillis() < until) Thread.sleep(20)
        assertEquals(Login.Step.Failed("The user denied access"), login.step.value)
        assertEquals(Account.SignedOut(), sync.account.value)
    }

    @Test
    fun theCardOffersSignInThenShowsWhoIsSignedIn() = runDesktopComposeUiTest {
        val sync = CloudSync(library(), FakeCloud(), MemoryStore(), scope)
        var browsed = 0
        val login = Login(sync, supabase, scope, port = 47993, browse = { browsed++ })
        setContent {
            EchoTheme {
                Box(Modifier.size(900.dp, 900.dp)) { ProfileScreen(library(), cloud = sync, login = login) }
            }
        }
        onNodeWithTag("login-github").performClick()
        waitUntil(timeoutMillis = 20_000) { onAllNodesWithTag("login-waiting").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, browsed)
        onNodeWithTag("login-waiting").assertTextEquals(S.finishInBrowser)

        Thread { comeBack(47993, "code=good") }.start()
        waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("account-email").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithTag("account-email").assertTextEquals("me@example.com")
        waitUntil(timeoutMillis = 20_000) { (sync.account.value as? Account.SignedIn)?.syncedAt != null }

        onNodeWithTag("account-signout").performClick()
        waitUntil(timeoutMillis = 20_000) { onAllNodesWithTag("login-github").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Any page can open Echo's address, whatever it writes in it. */
    @Test
    fun aBrokenReturnAddressIsTakenAsItIs() {
        val sync = CloudSync(library(), FakeCloud(), MemoryStore(), scope)
        val login = Login(sync, supabase, scope, port = 47994, browse = {})
        login.withGitHub()
        waitFor { login.step.value == Login.Step.InBrowser }
        // Raw, as a page would open it: the usual client refuses to send such an address.
        val answer = java.net.Socket("127.0.0.1", 47994).use {
            it.getOutputStream().write("GET /auth/callback?error=%zz HTTP/1.1\r\n\r\n".toByteArray())
            it.getInputStream().bufferedReader().readText()
        }
        assertTrue(answer, "%zz" in answer)
        waitFor { login.step.value == Login.Step.Failed("%zz") }
    }

    /** The mail's answer comes after another way to sign in was picked: good or bad, it no longer matters. */
    @Test
    fun aLateMailAnswerLeavesTheNewerSignInAlone() {
        for (code in listOf(200, 500)) {
            val asked = CountDownLatch(1)
            val go = CountDownLatch(1)
            val answered = CountDownLatch(1)
            val slow = OkHttpClient.Builder().addInterceptor { chain ->
                asked.countDown()
                go.await()
                answered.countDown()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("-").body("{}".toResponseBody()).build()
            }.build()
            val server = Supabase(slow, url = "https://example.supabase.co", key = "public")
            val login = Login(CloudSync(library(), FakeCloud(), MemoryStore(), scope), server, scope, port = 47995, browse = {})
            login.withEmail("me@example.com")
            assertTrue(asked.await(10, TimeUnit.SECONDS))
            // The port is free for the new sign-in although the old request still hangs.
            login.withGitHub()
            waitFor { login.step.value != Login.Step.Idle }
            assertEquals(Login.Step.InBrowser, login.step.value)
            go.countDown()
            assertTrue(answered.await(10, TimeUnit.SECONDS))
            Thread.sleep(200)
            assertEquals(Login.Step.InBrowser, login.step.value)
            login.cancel()
        }
    }

    private fun waitFor(check: () -> Boolean) {
        val until = System.currentTimeMillis() + 20_000
        while (!check() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue(check())
    }
}
