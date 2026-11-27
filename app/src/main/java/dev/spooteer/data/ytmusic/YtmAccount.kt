package dev.spooteer.data.ytmusic

import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest

sealed interface YtmAccountState {
    data object SignedOut : YtmAccountState
    data class SignedIn(val name: String?, val photoUrl: String?, val handle: String?) : YtmAccountState
}

/**
 * YouTube Music account, signed in the way Echo Music does it: the user logs in
 * on Google's own page inside a WebView, and the app keeps the session cookies.
 *
 * Safeguards:
 *  - only Google/YouTube session cookies are kept (allow-list), encrypted with the
 *    Android Keystore; the WebView's own cookie jar is wiped right after login;
 *  - cookies are only attached to PERSONAL requests (home, library, likes, account),
 *    never to search, charts or streams;
 *  - "Keluar" ends the session on Google's side, not just on the phone.
 */
class YtmAccount(
    private val http: OkHttpClient,
    private val secure: SecureStore,
    private val plain: PlainStore,
) {
    private val _state = MutableStateFlow<YtmAccountState>(
        if (plain.get(K_SIGNED_IN) == "1") YtmAccountState.SignedIn(plain.get(K_NAME), plain.get(K_PHOTO), plain.get(K_HANDLE))
        else YtmAccountState.SignedOut,
    )
    val state: StateFlow<YtmAccountState> = _state.asStateFlow()
    val isSignedIn: Boolean get() = _state.value is YtmAccountState.SignedIn

    /** Decrypted once, then kept in memory (Keystore decryption is slow). */
    @Volatile private var cookieCache: Map<String, String>? = null

    private fun cookies(): Map<String, String> {
        cookieCache?.let { return it }
        val parsed = parseCookies(secure.get(K_COOKIES).orEmpty())
        cookieCache = parsed
        return parsed
    }

    /** Called by the login screen with the raw `Cookie` string of music.youtube.com. */
    fun completeLogin(rawCookies: String): Boolean {
        val kept = parseCookies(rawCookies).filterKeys { it in ALLOWED }
        if (sapisid(kept) == null) return false // not actually signed in
        save(kept)
        plain.put(K_SIGNED_IN, "1")
        _state.value = YtmAccountState.SignedIn(null, null, null)
        return true
    }

    fun setProfile(name: String?, photo: String?, handle: String?) {
        plain.put(K_NAME, name); plain.put(K_PHOTO, photo); plain.put(K_HANDLE, handle)
        if (isSignedIn) _state.value = YtmAccountState.SignedIn(name, photo, handle)
    }

    /**
     * Headers for an authenticated InnerTube request, like the website sends:
     * session cookies + `Authorization: SAPISIDHASH <time>_<sha1(time SAPISID origin)>`.
     */
    fun authHeaders(origin: String): Map<String, String>? {
        if (!isSignedIn) return null
        val c = cookies()
        val sapisid = sapisid(c) ?: return null
        val now = System.currentTimeMillis() / 1000
        return mapOf(
            "Cookie" to c.entries.joinToString("; ") { "${it.key}=${it.value}" },
            "Authorization" to sapisidHash(now, sapisid, origin),
            "X-Goog-AuthUser" to "0",
            "X-Origin" to origin,
        )
    }

    /** Google rotates some session cookies (Set-Cookie); keep the fresh values so the session lasts. */
    fun onSetCookies(setCookies: List<String>) {
        if (!isSignedIn || setCookies.isEmpty()) return
        val updates = setCookies.mapNotNull { header ->
            val pair = header.substringBefore(';').split('=', limit = 2)
            if (pair.size == 2 && pair[0].trim() in ALLOWED && pair[1].isNotBlank()) pair[0].trim() to pair[1].trim() else null
        }.toMap()
        if (updates.isEmpty()) return
        val merged = cookies() + updates
        if (merged != cookies()) save(merged)
    }

    /** Ends the session at Google (best effort), then deletes everything locally. */
    suspend fun signOut() {
        val headers = authHeaders("https://music.youtube.com")
        if (headers != null) withContext(Dispatchers.IO) {
            runCatching {
                http.newCall(Request.Builder().url("https://accounts.google.com/Logout").header("Cookie", headers.getValue("Cookie")).build())
                    .execute().close()
            }
        }
        cookieCache = null
        secure.clear(K_COOKIES)
        plain.clear(K_SIGNED_IN, K_NAME, K_PHOTO, K_HANDLE)
        _state.value = YtmAccountState.SignedOut
    }

    private fun save(c: Map<String, String>) {
        cookieCache = c
        secure.put(K_COOKIES, c.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    companion object {
        private const val K_COOKIES = "ytm_cookies"
        private const val K_SIGNED_IN = "ytm_signed_in"
        private const val K_NAME = "ytm_name"
        private const val K_PHOTO = "ytm_photo"
        private const val K_HANDLE = "ytm_handle"

        /** Only Google/YouTube session cookies are kept; analytics/ads cookies are dropped. */
        val ALLOWED = setOf(
            "SID", "HSID", "SSID", "APISID", "SAPISID",
            "__Secure-1PSID", "__Secure-3PSID", "__Secure-1PAPISID", "__Secure-3PAPISID",
            "__Secure-1PSIDTS", "__Secure-3PSIDTS", "__Secure-1PSIDCC", "__Secure-3PSIDCC", "SIDCC",
            "LOGIN_INFO", "PREF", "VISITOR_INFO1_LIVE", "VISITOR_PRIVACY_METADATA",
        )

        fun parseCookies(raw: String): Map<String, String> = raw.split(';')
            .mapNotNull { part -> part.trim().split('=', limit = 2).takeIf { it.size == 2 && it[0].isNotBlank() }?.let { it[0].trim() to it[1].trim() } }
            .toMap()

        fun sapisid(c: Map<String, String>): String? = c["SAPISID"] ?: c["__Secure-3PAPISID"]

        /** "SAPISIDHASH <ts>_<sha1(ts + ' ' + SAPISID + ' ' + origin)>", as music.youtube.com computes it. */
        fun sapisidHash(timestampSec: Long, sapisid: String, origin: String): String {
            val digest = MessageDigest.getInstance("SHA-1").digest("$timestampSec $sapisid $origin".toByteArray())
            return "SAPISIDHASH ${timestampSec}_" + digest.joinToString("") { "%02x".format(it) }
        }
    }
}
