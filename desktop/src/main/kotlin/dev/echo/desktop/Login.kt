package dev.echo.desktop

import dev.echo.player.sync.CloudException
import dev.echo.player.sync.CloudSync
import dev.echo.player.sync.Pkce
import dev.echo.player.sync.Supabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import kotlin.coroutines.coroutineContext

/**
 * Signing in from the desktop: the browser does the signing in (GitHub's page, or the link in
 * the mail), then comes back to a tiny server Echo runs on this computer for that one moment.
 * The address must be listed in Supabase → Authentication → URL Configuration.
 */
class Login(
    private val cloud: CloudSync,
    private val supabase: Supabase,
    private val scope: CoroutineScope,
    private val browse: (String) -> Unit = ::openInBrowser,
    private val port: Int = PORT,
    /** Called once signed in, e.g. to bring the window forward from behind the browser. */
    private val onSignedIn: () -> Unit = {},
) {
    sealed interface Step {
        data object Idle : Step
        /** Waiting for the listener to finish on GitHub's page. */
        data object InBrowser : Step
        /** The link is in the mail, waiting for it to be opened. */
        data class LinkSent(val email: String) : Step
        data object Finishing : Step
        data class Failed(val reason: String) : Step
    }

    private val _step = MutableStateFlow<Step>(Step.Idle)
    val step: StateFlow<Step> = _step.asStateFlow()
    private var job: Job? = null

    private val redirect get() = "http://127.0.0.1:$port/auth/callback"

    fun withGitHub() = begin { challenge ->
        browse(supabase.authorizeUrl("github", redirect, challenge))
        Step.InBrowser
    }

    fun withEmail(email: String) = begin { challenge ->
        supabase.sendMagicLink(email, redirect, challenge)
        Step.LinkSent(email.trim())
    }

    fun cancel() {
        job?.cancel()
        job = null
        _step.value = Step.Idle
    }

    private fun begin(first: (challenge: String) -> Step) {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            try {
                val verifier = Pkce.verifier()
                // Listening before the browser opens, so the answer can't come back to nobody.
                Callback(port).use { callback ->
                    _step.value = first(Pkce.challenge(verifier))
                    val answer = callback.await()
                    answer["error_description"]?.let { throw LoginRefused(it) }
                    val code = answer["code"] ?: throw LoginRefused(answer["error"] ?: "no code")
                    _step.value = Step.Finishing
                    cloud.signIn(code, verifier)
                }
                _step.value = Step.Idle
                onSignedIn()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ErrorLog.add("Login: $e")
                _step.value = Step.Failed(
                    when (e) {
                        is LoginRefused -> e.message ?: ""
                        is CloudException -> e.message ?: ""
                        is java.net.BindException -> S.loginPortBusy
                        is java.io.IOException -> S.noConnection
                        else -> e.message ?: e.toString()
                    },
                )
            }
        }
    }

    private class LoginRefused(message: String) : Exception(message)

    /** Waits for the browser to come back to 127.0.0.1:[port]/auth/callback, and thanks it. */
    private class Callback(port: Int) : Closeable {
        private val server = ServerSocket(port, 8, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 300 }

        suspend fun await(): Map<String, String> {
            while (true) {
                coroutineContext.ensureActive()
                val socket = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                socket.use { s ->
                    s.soTimeout = 5_000
                    val line = s.getInputStream().bufferedReader().readLine() ?: return@use
                    // "GET /auth/callback?code=… HTTP/1.1"
                    val target = line.split(' ').getOrNull(1) ?: return@use
                    if (!target.startsWith("/auth/callback")) {
                        s.getOutputStream().write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        return@use
                    }
                    val params = query(target)
                    val ok = "code" in params
                    val page = page(
                        if (ok) S.loginDoneTitle else S.loginFailedTitle,
                        if (ok) S.loginDoneText else (params["error_description"] ?: params["error"] ?: ""),
                    ).toByteArray(Charsets.UTF_8)
                    val head = "HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.size}\r\nConnection: close\r\n\r\n"
                    s.getOutputStream().apply { write(head.toByteArray()); write(page); flush() }
                    return params
                }
            }
        }

        override fun close() = server.close()

        private fun query(target: String): Map<String, String> =
            target.substringAfter('?', "").split('&').filter { '=' in it }.associate {
                URLDecoder.decode(it.substringBefore('='), Charsets.UTF_8) to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
            }

        private fun page(title: String, text: String): String {
            fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            return """<!doctype html><html><head><meta charset="utf-8"><title>Echo</title>
                |<style>body{margin:0;height:100vh;display:grid;place-items:center;background:#000;color:#fff;
                |font:16px/1.5 "Segoe UI",system-ui,sans-serif}h1{font-weight:500;font-size:28px;margin:0 0 8px}
                |p{margin:0;color:#a1a1a6}div{text-align:center;padding:24px}</style></head>
                |<body><div><h1>${esc(title)}</h1><p>${esc(text)}</p></div></body></html>""".trimMargin()
        }
    }

    companion object {
        const val PORT = 47823
    }
}

fun openInBrowser(url: String) {
    runCatching { java.awt.Desktop.getDesktop().browse(java.net.URI(url)) }
}
