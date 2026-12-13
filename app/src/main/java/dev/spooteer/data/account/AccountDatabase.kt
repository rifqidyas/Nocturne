package dev.spooteer.data.account

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The database said no (rules, wrong URL, …), not a network problem. */
class DatabaseException(message: String, val status: Int) : IOException(message)

/**
 * Your data in the Firebase Realtime Database, through its REST API (the same on the phone and
 * Windows): users/<uid>/playlists, liked, meta and stamp. Every call carries a fresh ID token.
 */
class AccountDatabase(
    private val http: OkHttpClient,
    private val account: NocturneAccount,
    private val databaseUrl: String = FirebaseKeys.databaseUrl,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /** Long-lived connection for change events; the server sends a keep-alive every ~30 s. */
    private val streamHttp by lazy { http.newBuilder().readTimeout(90, TimeUnit.SECONDS).build() }

    private suspend fun url(uid: String, path: String, query: String = "", forceRefresh: Boolean = false): String {
        val token = account.idToken(forceRefresh)
        val p = if (path.isEmpty()) "" else "/$path"
        // A base URL may carry its own query (the Firebase emulator's ?ns=…).
        val base = databaseUrl.substringBefore('?')
        val extra = databaseUrl.substringAfter('?', "").let { if (it.isEmpty()) "" else "&$it" }
        return "$base/users/$uid$p.json?auth=$token$extra$query"
    }

    /** Runs [build] with a token; a rejected token is renewed once. */
    private suspend fun send(build: suspend (forceRefresh: Boolean) -> Request): String = withContext(Dispatchers.IO) {
        var last: DatabaseException? = null
        for (attempt in 0..1) {
            val req = build(attempt > 0)
            http.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (res.isSuccessful) return@withContext body
                last = DatabaseException(errorOf(body) ?: "HTTP ${res.code}", res.code)
                if (res.code != 401) throw last!!
            }
        }
        throw last!!
    }

    private fun errorOf(body: String): String? = runCatching {
        (json.parseToJsonElement(body) as? JsonObject)?.get("error")?.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }
    }.getOrNull()

    /**
     * Nodes under [child] uploaded after [since] (server time; 0 = everything); null when there
     * are none. Strictly after: the newest node this device already has isn't downloaded again.
     */
    suspend fun changedSince(uid: String, child: String, since: Long): JsonObject? {
        val query = if (since > 0) "&orderBy=%22u%22&startAt=${since + 1}" else ""
        val text = try {
            send { r -> Request.Builder().url(url(uid, child, query, r)).build() }
        } catch (e: DatabaseException) {
            // Rules without ".indexOn": [u] can't answer the query: fetch everything instead.
            if (e.status == 400 && since > 0) send { r -> Request.Builder().url(url(uid, child, "", r)).build() } else throw e
        }
        return json.parseToJsonElement(text) as? JsonObject
    }

    suspend fun get(uid: String, child: String): JsonElement =
        json.parseToJsonElement(send { r -> Request.Builder().url(url(uid, child, "", r)).build() })

    /** Writes several nodes at once (each path relative to users/<uid>), all or nothing. */
    suspend fun update(uid: String, values: JsonObject) {
        send { r -> Request.Builder().url(url(uid, "", "", r)).patch(values.toString().toRequestBody(JSON)).build() }
    }

    /** Deletes everything of this account. */
    suspend fun deleteAll(uid: String) {
        send { r -> Request.Builder().url(url(uid, "", "", r)).delete().build() }
    }

    /**
     * Listens to users/<uid>/stamp (a tiny node every upload changes) and calls [onChange] for
     * each change, including once right after connecting. Returns when the server ends the
     * stream or the token runs out (the caller reconnects); throws on network errors.
     */
    suspend fun listen(uid: String, onChange: suspend (JsonElement) -> Unit) {
        val req = Request.Builder().url(url(uid, "stamp")).header("Accept", "text/event-stream").build()
        val call = streamHttp.newCall(req)
        val job = currentCoroutineContext()[Job]
        val handle = job?.invokeOnCompletion { call.cancel() }
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { res ->
                    if (!res.isSuccessful) {
                        val body = res.body?.string().orEmpty()
                        if (res.code == 401) { account.idToken(forceRefresh = true); return@withContext }
                        throw DatabaseException(errorOf(body) ?: "HTTP ${res.code}", res.code)
                    }
                    val type = res.header("Content-Type").orEmpty()
                    if (!type.contains("text/event-stream")) throw IOException("Not an event stream ($type)")
                    val source = res.body?.source() ?: return@withContext
                    var event = ""
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: return@withContext
                        when {
                            line.startsWith("event:") -> event = line.substringAfter(':').trim()
                            line.startsWith("data:") -> {
                                val data = line.substringAfter(':').trim()
                                when (event) {
                                    "put", "patch" -> onChange(runCatching { json.parseToJsonElement(data) }.getOrDefault(JsonNull))
                                    "auth_revoked" -> { account.idToken(forceRefresh = true); return@withContext }
                                    "cancel" -> throw DatabaseException(data.ifBlank { "Permission denied" }, 403)
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            handle?.dispose()
        }
    }

    companion object {
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
