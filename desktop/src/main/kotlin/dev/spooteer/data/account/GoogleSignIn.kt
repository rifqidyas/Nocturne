package dev.spooteer.data.account

import android.content.Context
import dev.spooteer.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.awt.Desktop
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Windows: Google sign-in in your own browser (OAuth for desktop apps: a one-time page on
 * 127.0.0.1 receives the result, with PKCE). Nocturne never sees your Google password.
 */
object GoogleSignIn {
    val available: Boolean
        get() = FirebaseKeys.googleDesktopClientId.isNotBlank() && FirebaseKeys.googleDesktopClientSecret.isNotBlank()

    private val http by lazy { OkHttpClient() }

    /** The Google ID token, or null if the browser sign-in was left unfinished for 5 minutes. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun idToken(context: Context): String? = withContext(Dispatchers.IO) {
        val verifier = random(48)
        val challenge = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = random(16)
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 1_000
            val redirect = "http://127.0.0.1:${server.localPort}"
            val url = "https://accounts.google.com/o/oauth2/v2/auth?" + listOf(
                "client_id" to FirebaseKeys.googleDesktopClientId,
                "redirect_uri" to redirect,
                "response_type" to "code",
                "scope" to "openid email profile",
                "code_challenge" to challenge,
                "code_challenge_method" to "S256",
                "state" to state,
                "prompt" to "select_account",
            ).joinToString("&") { (k, v) -> "$k=${enc(v)}" }
            runCatching { Desktop.getDesktop().browse(URI(url)) }
                .onFailure { throw AccountException(tr("Browser tidak bisa dibuka", "Couldn't open the browser")) }

            val job = currentCoroutineContext()[Job]
            val deadline = System.currentTimeMillis() + 5 * 60_000
            while (System.currentTimeMillis() < deadline && job?.isActive != false) {
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                socket.use { s ->
                    s.soTimeout = 5_000
                    // GET /?code=…&state=… HTTP/1.1 (browsers may also open idle connections: skip those)
                    val line = runCatching { s.getInputStream().bufferedReader().readLine() }.getOrNull() ?: return@use
                    val query = line.substringAfter("?", "").substringBefore(" ")
                    val params = query.split("&").filter { "=" in it }
                        .associate { it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), "UTF-8") }
                    val ok = params["state"] == state && params["code"] != null
                    if (params.isEmpty()) { reply(s, 404, ""); return@use } // e.g. /favicon.ico
                    reply(s, 200, page(ok))
                    if (params["state"] != state) return@use
                    val code = params["code"] ?: throw AccountException(tr("Login Google dibatalkan", "Google sign-in was cancelled"))
                    return@withContext exchange(code, verifier, redirect)
                }
            }
            null
        }
    }

    private fun exchange(code: String, verifier: String, redirect: String): String {
        val body = FormBody.Builder()
            .add("code", code)
            .add("client_id", FirebaseKeys.googleDesktopClientId)
            .add("client_secret", FirebaseKeys.googleDesktopClientSecret)
            .add("redirect_uri", redirect)
            .add("grant_type", "authorization_code")
            .add("code_verifier", verifier)
            .build()
        val text = http.newCall(Request.Builder().url("https://oauth2.googleapis.com/token").post(body).build()).execute()
            .use { it.body?.string().orEmpty() }
        val obj = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
        return obj?.get("id_token")?.jsonPrimitive?.content
            ?: throw AccountException(tr("Login Google gagal", "Google sign-in failed"), obj?.get("error")?.jsonPrimitive?.content)
    }

    private fun reply(s: java.net.Socket, status: Int, html: String) {
        val bytes = html.toByteArray()
        val head = "HTTP/1.1 $status ${if (status == 200) "OK" else "Not Found"}\r\n" +
            "Content-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        s.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
    }

    private fun page(ok: Boolean): String {
        val title = if (ok) tr("Berhasil masuk", "Signed in") else tr("Login dibatalkan", "Sign-in cancelled")
        val text = if (ok) tr("Silakan kembali ke Nocturne. Tab ini boleh ditutup.", "You can go back to Nocturne and close this tab.")
        else tr("Kembali ke Nocturne untuk mencoba lagi.", "Go back to Nocturne to try again.")
        return """<!doctype html><html><head><meta charset="utf-8"><title>Nocturne</title></head>
            <body style="background:#0A1220;color:#E6EEF8;font-family:Segoe UI,sans-serif;display:flex;align-items:center;justify-content:center;height:100vh;margin:0">
            <div style="text-align:center"><h2 style="color:#4BB8FA">$title</h2><p>$text</p></div></body></html>"""
    }

    private fun random(bytes: Int) = b64(ByteArray(bytes).also { SecureRandom().nextBytes(it) })
    private fun b64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
