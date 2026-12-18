package dev.spooteer.data.recognize

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.TimeZone
import java.util.UUID

/** A recognized song. */
@Serializable
data class RecognizedSong(
    val title: String,
    val artist: String,
    val album: String? = null,
    val artworkUrl: String? = null,
    /** When it was recognized (for the list of past results). */
    val at: Long = System.currentTimeMillis(),
)

/**
 * "Kenali musik": sends the audio fingerprint to Shazam's recognition service
 * (the endpoint its apps use; no account). No audio, no real location: the
 * geolocation field is a fixed placeholder.
 */
class Recognizer(http: OkHttpClient) {
    private val json = Json { ignoreUnknownKeys = true }
    /** An answer normally takes a second; a later question, with more of the song, is worth more than waiting. */
    private val http = http.newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()

    suspend fun recognize(signature: SignatureGenerator): RecognizedSong? = recognize(signature.uri(), signature.seconds)

    /** Null when the song wasn't recognized; throws [RecognizerBusy], or another IOException without a connection. */
    suspend fun recognize(uri: String, seconds: Double): RecognizedSong? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val body = buildJsonObject {
            put("geolocation", buildJsonObject { put("altitude", 300); put("latitude", 45); put("longitude", 2) })
            put("signature", buildJsonObject {
                put("samplems", (seconds * 1000).toLong())
                put("timestamp", now)
                put("uri", uri)
            })
            put("timestamp", now)
            put("timezone", TimeZone.getDefault().id)
        }.toString()
        val url = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/${uuid()}/${uuid()}" +
            "?sync=true&webv3=true&sampling=true&connected=&shazamapiversion=v3&sharehub=true&video=v3"
        val req = Request.Builder().url(url)
            .post(body.toRequestBody("application/json".toMediaType()))
            .header("User-Agent", USER_AGENT)
            .header("Content-Language", "en_US")
            .build()
        val text = http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw RecognizerBusy(r.code)
            r.body?.string().orEmpty()
        }
        parse(runCatching { json.parseToJsonElement(text) }.getOrElse { throw RecognizerBusy(200) })
    }

    companion object {
        private const val USER_AGENT = "Dalvik/2.1.0 (Linux; U; Android 13; SM-A536B Build/TP1A.220624.014)"

        private fun uuid() = UUID.randomUUID().toString().uppercase()

        private fun JsonElement?.obj(key: String) = (this as? JsonObject)?.get(key)
        private fun JsonElement?.str(key: String) = ((this as? JsonObject)?.get(key) as? JsonPrimitive)?.content

        /** Shazam's answer -> song, or null when "matches" is empty. */
        fun parse(root: JsonElement): RecognizedSong? {
            val track = root.obj("track") as? JsonObject ?: return null
            val title = track.str("title") ?: return null
            val images = track.obj("images")
            val album = (track.obj("sections") as? JsonArray)?.firstNotNullOfOrNull { section ->
                (section.obj("metadata") as? JsonArray)?.firstOrNull { it.str("title").equals("Album", ignoreCase = true) }?.str("text")
            }
            return RecognizedSong(
                title = title,
                artist = track.str("subtitle").orEmpty(),
                album = album,
                artworkUrl = images.str("coverarthq") ?: images.str("coverart"),
            )
        }
    }
}
