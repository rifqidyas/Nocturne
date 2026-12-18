package dev.spooteer.data.ytmusic

import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Up to 1.6.0 the phone could sign in to a YouTube Music account and kept its (encrypted)
 * session. That sign-in is gone: a session left on the phone is ended at Google and deleted.
 */
class OldYouTubeSession(
    private val http: OkHttpClient,
    private val secure: SecureStore,
    private val plain: PlainStore,
    /** Home's saved copies: one may be the account's personal Home. */
    private val homeCache: File,
    private val logoutUrl: String = "https://accounts.google.com/Logout",
) {
    /** True when a session was removed just now. No internet: the next start tries again. */
    fun end(): Boolean {
        if (plain.get(SIGNED_IN) != "1") return false
        plain.clear(*PROFILE)
        homeCache.listFiles { f -> f.name.startsWith("home_") }?.forEach { it.delete() }
        secure.get(COOKIES)?.let { cookies ->
            try {
                http.newCall(Request.Builder().url(logoutUrl).header("Cookie", cookies).build()).execute().close()
            } catch (e: IOException) {
                return false
            }
        }
        secure.clear(COOKIES)
        plain.clear(SIGNED_IN)
        return true
    }

    private companion object {
        const val COOKIES = "ytm_cookies"
        const val SIGNED_IN = "ytm_signed_in"
        val PROFILE = arrayOf("ytm_name", "ytm_photo", "ytm_handle")
    }
}
