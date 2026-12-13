package dev.spooteer.data.account

import dev.spooteer.BuildConfig
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.SecureStore
import dev.spooteer.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** Project settings from firebase.properties (empty when the project isn't set up). */
object FirebaseKeys {
    val apiKey: String get() = BuildConfig.FIREBASE_API_KEY
    val databaseUrl: String get() = BuildConfig.FIREBASE_DATABASE_URL.trimEnd('/')
    /** Web OAuth client of the Firebase project (phone: Google sign-in). */
    val googleWebClientId: String get() = BuildConfig.FIREBASE_GOOGLE_WEB_CLIENT_ID
    /** "Desktop app" OAuth client (Windows: Google sign-in in the browser). */
    val googleDesktopClientId: String get() = BuildConfig.FIREBASE_GOOGLE_DESKTOP_CLIENT_ID
    val googleDesktopClientSecret: String get() = BuildConfig.FIREBASE_GOOGLE_DESKTOP_CLIENT_SECRET

    val configured: Boolean get() = apiKey.isNotBlank() && databaseUrl.startsWith("https://")
}

sealed interface AccountState {
    /** This build has no Firebase project (firebase.properties missing). */
    data object Unavailable : AccountState
    data object SignedOut : AccountState
    data class SignedIn(val uid: String, val email: String?, val name: String?, val photoUrl: String?) : AccountState
}

/** A failed account action, with a message that can be shown as is. */
class AccountException(message: String, val code: String? = null) : Exception(message)

/**
 * Your Nocturne account (Firebase Authentication, through its REST API so the phone and
 * Windows share this code). Passwords are only sent to Firebase; the refresh token is kept
 * encrypted (Android Keystore / Windows DPAPI).
 */
class NocturneAccount(
    private val http: OkHttpClient,
    private val secure: SecureStore,
    private val plain: PlainStore,
    private val apiKey: String = FirebaseKeys.apiKey,
    private val configured: Boolean = FirebaseKeys.configured,
    private val identityUrl: String = IDENTITY_URL,
    private val tokenUrl: String = TOKEN_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()

    // Read when first needed: the refresh token is decrypted then (not while the app starts).
    private val _state by lazy { MutableStateFlow(initialState()) }
    val state: StateFlow<AccountState> get() = _state

    @Volatile private var idToken: String? = null
    @Volatile private var idTokenExpires = 0L

    private fun initialState(): AccountState {
        if (!configured) return AccountState.Unavailable
        val uid = plain.get(K_UID) ?: return AccountState.SignedOut
        if (secure.get(K_REFRESH) == null) return AccountState.SignedOut
        return AccountState.SignedIn(uid, plain.get(K_EMAIL), plain.get(K_NAME), plain.get(K_PHOTO))
    }

    val signedIn: AccountState.SignedIn? get() = _state.value as? AccountState.SignedIn

    // ---- Sign in / up ---------------------------------------------------------------

    suspend fun signIn(email: String, password: String) =
        session(identity("accounts:signInWithPassword", buildJsonObject {
            put("email", email.trim()); put("password", password); put("returnSecureToken", true)
        }))

    /** A new account with your name (shown in Nocturne and the dashboard). */
    suspend fun signUp(email: String, password: String, name: String): AccountState.SignedIn {
        val clean = checkName(name)
        val user = session(identity("accounts:signUp", buildJsonObject {
            put("email", email.trim()); put("password", password); put("returnSecureToken", true)
        }))
        // The account exists now; a failed name update only means the name is set again later.
        runCatching { updateName(clean) }.onFailure { applyName(clean) }
        return signedIn ?: user
    }

    /** Changes your name on the account (Firebase Authentication) and here. */
    suspend fun updateName(name: String) {
        val clean = checkName(name)
        identity("accounts:update", buildJsonObject {
            put("idToken", idToken()); put("displayName", clean); put("returnSecureToken", false)
        })
        applyName(clean)
    }

    /** Your name as it is on the account now (e.g. changed on another device). */
    fun applyName(name: String?) {
        plain.put(K_NAME, name)
        val cur = _state.value
        if (cur is AccountState.SignedIn && cur.name != name) _state.value = cur.copy(name = name)
    }

    /** Signs in with a Google ID token (phone: Credential Manager, Windows: browser sign-in). */
    suspend fun signInWithGoogle(googleIdToken: String) =
        session(identity("accounts:signInWithIdp", buildJsonObject {
            put("postBody", "id_token=$googleIdToken&providerId=google.com")
            put("requestUri", "http://localhost")
            put("returnSecureToken", true)
            put("returnIdpCredential", true)
        }))

    /** Firebase emails a link to choose a new password. */
    suspend fun sendPasswordReset(email: String) {
        identity("accounts:sendOobCode", buildJsonObject { put("requestType", "PASSWORD_RESET"); put("email", email.trim()) })
    }

    /** Forgets the account on this device (playlists stay on the device). */
    suspend fun signOut() = lock.withLock {
        idToken = null
        secure.clear(K_REFRESH)
        plain.clear(K_UID, K_EMAIL, K_NAME, K_PHOTO)
        _state.value = if (configured) AccountState.SignedOut else AccountState.Unavailable
    }

    /**
     * Firebase only deletes an account you signed in to a few minutes ago: check that before
     * anything is deleted, so the data isn't gone while the account stays.
     */
    suspend fun requireRecentSignIn() {
        val payload = idToken().split('.').getOrNull(1)
        val authTime = runCatching {
            val claims = json.parseToJsonElement(String(java.util.Base64.getUrlDecoder().decode(payload))).jsonObject
            claims["auth_time"]?.jsonPrimitive?.content?.toLong()
        }.getOrNull()
        if (authTime == null || System.currentTimeMillis() / 1000 - authTime > 4 * 60) {
            throw AccountException(errorMessage("CREDENTIAL_TOO_OLD_LOGIN_AGAIN"), "CREDENTIAL_TOO_OLD_LOGIN_AGAIN")
        }
    }

    /** Deletes the account itself (the synced data is deleted by the caller first). */
    suspend fun deleteAccount() {
        val token = idToken(forceRefresh = true)
        identity("accounts:delete", buildJsonObject { put("idToken", token) })
        signOut()
    }

    /** A valid ID token for the database (refreshed a few minutes before it runs out). */
    suspend fun idToken(forceRefresh: Boolean = false): String = lock.withLock {
        val now = System.currentTimeMillis()
        idToken?.takeIf { !forceRefresh && now < idTokenExpires - 5 * 60_000 }?.let { return it }
        val refresh = secure.get(K_REFRESH) ?: throw AccountException(tr("Belum masuk", "Not signed in"), "SIGNED_OUT")
        val body = FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refresh).build()
        val res = call(Request.Builder().url("$tokenUrl?key=$apiKey").post(body).build())
        val token = res.str("id_token") ?: throw AccountException(tr("Sesi tidak valid", "Invalid session"))
        res.str("refresh_token")?.let { if (it != refresh) secure.put(K_REFRESH, it) }
        idToken = token
        idTokenExpires = now + (res.str("expires_in")?.toLongOrNull() ?: 3600) * 1000
        token
    }

    // ---- Internals ------------------------------------------------------------------------

    private suspend fun session(res: JsonObject): AccountState.SignedIn = lock.withLock {
        val uid = res.str("localId") ?: throw AccountException(tr("Gagal masuk", "Sign-in failed"))
        val refresh = res.str("refreshToken") ?: throw AccountException(tr("Gagal masuk", "Sign-in failed"))
        val user = AccountState.SignedIn(uid, res.str("email"), res.str("displayName")?.takeIf { it.isNotBlank() }, res.str("photoUrl"))
        secure.put(K_REFRESH, refresh)
        plain.put(K_UID, uid)
        plain.put(K_EMAIL, user.email)
        plain.put(K_NAME, user.name)
        plain.put(K_PHOTO, user.photoUrl)
        idToken = res.str("idToken")
        idTokenExpires = System.currentTimeMillis() + (res.str("expiresIn")?.toLongOrNull() ?: 3600) * 1000
        _state.value = user
        user
    }

    private suspend fun identity(method: String, body: JsonObject): JsonObject {
        if (!configured) throw AccountException(tr("Akun Nocturne belum diatur di versi ini", "Nocturne accounts aren't set up in this build"))
        val req = Request.Builder()
            .url("$identityUrl/$method?key=$apiKey")
            .post(body.toString().toRequestBody(JSON))
            .build()
        return call(req)
    }

    private suspend fun call(req: Request): JsonObject = withContext(Dispatchers.IO) {
        val (code, text) = try {
            http.newCall(req).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw AccountException(tr("Tidak ada koneksi internet", "No internet connection"), "NETWORK")
        }
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (code !in 200..299 || obj == null) {
            val raw = obj?.get("error")?.let { e ->
                runCatching { e.jsonObject["message"]?.jsonPrimitive?.content }.getOrNull() ?: runCatching { e.jsonPrimitive.content }.getOrNull()
            } ?: "HTTP $code"
            throw AccountException(errorMessage(raw), raw.substringBefore(' ').substringBefore(':'))
        }
        obj
    }

    private fun JsonObject.str(name: String): String? =
        (this[name] as? kotlinx.serialization.json.JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content

    /** The session can't be renewed (password changed, account deleted or disabled): sign in again. */
    fun isSessionGone(e: AccountException) =
        e.code in setOf("SIGNED_OUT", "TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN", "USER_NOT_FOUND", "USER_DISABLED", "INVALID_ID_TOKEN")

    companion object {
        const val NAME_MIN = 2
        const val NAME_MAX = 30

        /** Your name, trimmed; a clear message if it can't be used. */
        fun checkName(name: String): String {
            val n = name.trim().replace(Regex("\\s+"), " ")
            if (n.length < NAME_MIN) throw AccountException(tr("Nama pengguna minimal $NAME_MIN huruf", "Name must be at least $NAME_MIN characters"), "NAME")
            if (n.length > NAME_MAX) throw AccountException(tr("Nama pengguna maksimal $NAME_MAX huruf", "Name can be at most $NAME_MAX characters"), "NAME")
            return n
        }

        const val IDENTITY_URL = "https://identitytoolkit.googleapis.com/v1"
        const val TOKEN_URL = "https://securetoken.googleapis.com/v1/token"
        private val JSON = "application/json; charset=utf-8".toMediaType()

        private const val K_REFRESH = "nocturne_refresh_token"
        private const val K_UID = "nocturne_uid"
        private const val K_EMAIL = "nocturne_email"
        private const val K_NAME = "nocturne_name"
        private const val K_PHOTO = "nocturne_photo"

        /** Firebase's error codes as messages people understand. */
        fun errorMessage(raw: String): String {
            val code = raw.substringBefore(' ').substringBefore(':').trim()
            return when (code) {
                "EMAIL_EXISTS" -> tr("Email ini sudah terdaftar. Silakan masuk.", "This email is already registered. Please sign in.")
                "INVALID_LOGIN_CREDENTIALS", "INVALID_PASSWORD", "EMAIL_NOT_FOUND" ->
                    tr("Email atau password salah", "Wrong email or password")
                "INVALID_EMAIL", "MISSING_EMAIL" -> tr("Alamat email tidak valid", "Invalid email address")
                "MISSING_PASSWORD" -> tr("Isi password dulu", "Enter a password")
                "WEAK_PASSWORD" -> tr("Password minimal 6 karakter", "Password must be at least 6 characters")
                "TOO_MANY_ATTEMPTS_TRY_LATER" -> tr("Terlalu banyak percobaan. Coba lagi nanti.", "Too many attempts. Try again later.")
                "USER_DISABLED" -> tr("Akun ini dinonaktifkan", "This account has been disabled")
                "USER_NOT_FOUND", "TOKEN_EXPIRED", "INVALID_REFRESH_TOKEN", "INVALID_ID_TOKEN" ->
                    tr("Sesi berakhir. Silakan masuk lagi.", "Your session has ended. Please sign in again.")
                "CREDENTIAL_TOO_OLD_LOGIN_AGAIN" -> tr("Demi keamanan, keluar lalu masuk lagi sebelum menghapus akun.", "For security, sign out and in again before deleting the account.")
                "OPERATION_NOT_ALLOWED" -> tr("Cara masuk ini belum diaktifkan di Firebase", "This sign-in method isn't enabled in Firebase")
                "INVALID_IDP_RESPONSE" -> tr("Login Google gagal. Coba lagi.", "Google sign-in failed. Try again.")
                else -> tr("Gagal: $raw", "Failed: $raw")
            }
        }
    }
}
