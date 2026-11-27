package dev.spooteer.data.ytmusic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/**
 * Minimal YouTube Music "InnerTube" client: the same JSON API the
 * music.youtube.com website calls (and that Echo Music / Metrolist use).
 *
 * Anonymous by default, as the web client "WEB_REMIX". When the user signed in
 * (Echo-style cookie login), only requests marked `authenticated = true`
 * carry the account. The client version and visitor id are read from the
 * music.youtube.com page once per 12 h, exactly as a browser gets them.
 * No anti-bot workarounds.
 */
class InnerTube(
    private val http: OkHttpClient,
    /** UI language for YouTube Music texts (Home shelves, moods); follows Nocturne's language setting. */
    @Volatile var language: String,
    private val country: String,
    private val account: YtmAccount? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val configLock = Mutex()
    @Volatile private var clientVersion = DEFAULT_VERSION
    @Volatile private var visitorData: String? = null
    @Volatile private var configAt = 0L

    /** Reads INNERTUBE_CLIENT_VERSION / VISITOR_DATA like a browser's first page load. */
    private suspend fun ensureConfig() {
        if (System.currentTimeMillis() - configAt < 12 * 60 * 60_000L) return
        configLock.withLock {
            if (System.currentTimeMillis() - configAt < 12 * 60 * 60_000L) return
            runCatching {
                val req = Request.Builder().url(BASE + "/")
                    .header("User-Agent", USER_AGENT).header("Cookie", CONSENT_COOKIE).header("Accept-Language", language)
                    .build()
                http.newCall(req).execute().use { r ->
                    val html = r.body?.string().orEmpty()
                    Regex("\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)?.let { clientVersion = it }
                    Regex("\"VISITOR_DATA\":\"([^\"]+)\"").find(html)?.groupValues?.get(1)?.let { visitorData = it }
                }
            }
            // Even on failure: keep the defaults and don't retry on every request.
            configAt = System.currentTimeMillis()
        }
    }

    /**
     * POST music.youtube.com/youtubei/v1/[endpoint]. [hl] can override the UI
     * language (search uses English so filter chips have stable names).
     */
    suspend fun post(
        endpoint: String,
        body: Map<String, JsonElement>,
        hl: String = language,
        /** Attach the signed-in account (personal Home, library, likes). Ignored when signed out. */
        authenticated: Boolean = false,
        /** Extra URL parameters, e.g. "&ctoken=…&continuation=…&type=next" for the next page. */
        urlParams: String = "",
    ): JsonObject = withContext(Dispatchers.IO) {
        ensureConfig()
        val auth = if (authenticated) account?.authHeaders(BASE) else null
        val context = buildJsonObject {
            put("client", buildJsonObject {
                put("clientName", CLIENT_NAME)
                put("clientVersion", clientVersion)
                put("hl", hl)
                put("gl", country)
                put("platform", "DESKTOP")
                visitorData?.let { put("visitorData", it) }
            })
            put("user", buildJsonObject { put("lockedSafetyMode", false) })
        }
        val payload = JsonObject(body + ("context" to context)).toString()
        var attempt = 0
        while (true) {
            val req = Request.Builder()
                .url("$BASE/youtubei/v1/$endpoint?prettyPrint=false$urlParams")
                .post(payload.toRequestBody(JSON_TYPE))
                .header("User-Agent", USER_AGENT)
                .header("X-YouTube-Client-Name", CLIENT_ID)
                .header("X-YouTube-Client-Version", clientVersion)
                .header("Origin", BASE)
                .header("Referer", "$BASE/")
                .header("Cookie", auth?.get("Cookie")?.let { "$CONSENT_COOKIE; $it" } ?: CONSENT_COOKIE)
                .apply {
                    visitorData?.let { header("X-Goog-Visitor-Id", it) }
                    auth?.forEach { (k, v) -> if (k != "Cookie") header(k, v) }
                }
                .build()
            val (code, text) = http.newCall(req).execute().use { resp ->
                if (auth != null) account?.onSetCookies(resp.headers("Set-Cookie"))
                resp.code to resp.body?.string().orEmpty()
            }
            when {
                code in 200..299 -> {
                    val obj = json.parseToJsonElement(text) as? JsonObject ?: throw IOException(dev.spooteer.i18n.tr("YouTube Music: respons tidak valid", "YouTube Music: invalid response"))
                    if (visitorData == null) obj.at("responseContext", "visitorData").str?.let { visitorData = it }
                    return@withContext obj
                }
                // Too many requests: wait a little and try once more, then give up (caller falls back).
                code == 429 && attempt == 0 -> { attempt++; delay(1500) }
                else -> throw IOException("YouTube Music HTTP $code")
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    companion object {
        const val BASE = "https://music.youtube.com"
        const val CLIENT_NAME = "WEB_REMIX"
        const val CLIENT_ID = "67"
        /** Seen on music.youtube.com on 2026-11-26; replaced at runtime by the live value. */
        const val DEFAULT_VERSION = "1.20261124.13.00"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        /** "Reject all" consent cookie: avoids the cookie-consent interstitial. */
        private const val CONSENT_COOKIE = "SOCS=CAI"
        private val JSON_TYPE = "application/json".toMediaType()

        fun str(value: String) = JsonPrimitive(value)
        fun bool(value: Boolean) = JsonPrimitive(value)
    }
}
