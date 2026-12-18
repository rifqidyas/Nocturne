package dev.spooteer.data.spotify

import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.AppLog
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import dev.spooteer.i18n.tr
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Import a Spotify playlist or album from its share link, with no Spotify login.
 *
 * Uses Spotify's public embed page (the player websites put on their pages),
 * which includes the track list. No account, no access token, no protection
 * bypassed: it only works for public playlists, and the embed may show at most
 * ~100 songs of very large playlists.
 */
class SpotifyLinkImporter(private val http: OkHttpClient, private val store: LocalStore) {
    /** The page normally takes a second: better asked again than waited for. */
    private val pages = http.newBuilder().callTimeout(12, java.util.concurrent.TimeUnit.SECONDS).build()

    data class Link(val type: String, val id: String)

    suspend fun import(link: String): LocalPlaylist = withContext(Dispatchers.IO) {
        val playlist = logged { fetch(link) }
        store.saveSpotify(playlist)
        AppLog.info(LogArea.IMPORT, tr("Playlist Spotify diimpor: ${playlist.name}, ${playlist.tracks.size} lagu", "Spotify playlist imported: ${playlist.name}, ${playlist.tracks.size} songs"))
        playlist
    }

    /**
     * An imported playlist was opened: songs added to it or removed from it on Spotify since the
     * last check change here too (see [SpotifySync]). null: checked a moment ago, or not imported by link.
     */
    suspend fun check(playlistId: String, now: Long = System.currentTimeMillis()): SpotifySync.Result? = withContext(Dispatchers.IO) {
        val link = linkOf(playlistId) ?: return@withContext null
        val last = store.state.value.spotify[playlistId]
        if (last != null && now - last.checkedAt in 0 until SpotifySync.CHECK_EVERY_MS) return@withContext null
        store.followSpotify(logged { fetch(link) }, now)
    }

    private inline fun <T> logged(f: () -> T): T = try { f() } catch (e: Exception) {
        AppLog.error(LogArea.IMPORT, tr("Playlist Spotify gagal dibaca", "Couldn't read the Spotify playlist"), e)
        throw e
    }

    private fun fetch(link: String): LocalPlaylist {
        val l = parseLink(link) ?: error(tr("Link Spotify tidak dikenali. Contoh: https://open.spotify.com/playlist/…", "Not a Spotify link. Example: https://open.spotify.com/playlist/…"))
        val req = Request.Builder().url("https://open.spotify.com/embed/${l.type}/${l.id}").header("User-Agent", UA).build()
        val html = (runCatching { pages.newCall(req).execute() }.getOrNull() ?: pages.newCall(req).execute()).use { r ->
            if (r.code == 404) error(tr("Playlist tidak ditemukan atau bersifat privat", "Playlist not found or private"))
            if (!r.isSuccessful) error("Spotify HTTP ${r.code}")
            r.body?.string().orEmpty()
        }
        val parsed = parseEmbed(html, l) ?: error(tr("Isi playlist tidak bisa dibaca. Pastikan playlist-nya publik.", "Couldn't read the playlist. Make sure it's public."))
        // Re-import / refresh: keep the covers already fetched for songs that are still there.
        val oldArt = store.state.value.playlists.firstOrNull { it.id == parsed.id }?.tracks
            ?.mapNotNull { t -> t.artworkUrl?.let { t.id to it } }?.toMap().orEmpty()
        return parsed.copy(tracks = parsed.tracks.map { t -> if (t.artworkUrl == null) oldArt[t.id]?.let { t.copy(artworkUrl = it) } ?: t else t })
    }

    /** "Perbarui dari Spotify": fetch the playlist again so it matches Spotify today. */
    suspend fun refresh(playlistId: String): LocalPlaylist =
        import(linkOf(playlistId) ?: error(tr("Playlist ini tidak diimpor lewat link", "This playlist wasn't imported by link")))

    private fun linkOf(playlistId: String): String? =
        Regex("^spotify-(playlist|album)-(.+)$").find(playlistId)?.destructured?.let { (type, id) -> "https://open.spotify.com/$type/$id" }

    private val filling = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * The embed page has no per-song covers, so fetch each one from Spotify's public
     * oEmbed endpoint (the one link previews use). Runs in the background, 4 at a
     * time, saving every few songs so covers appear while you look at the playlist.
     * Safe to call repeatedly: songs that already have a cover are skipped.
     */
    suspend fun fillArtwork(playlistId: String) {
        if (!filling.add(playlistId)) return
        try {
            val missing = store.state.value.playlists.firstOrNull { it.id == playlistId }?.tracks
                ?.filter { it.artworkUrl == null && it.id.startsWith(Track.SP) }.orEmpty()
            val gate = Semaphore(4)
            missing.chunked(12).forEach { batch ->
                val found = coroutineScope {
                    batch.map { t -> async(Dispatchers.IO) { gate.withPermit { t.id to oembedCover(t.id.removePrefix(Track.SP)) } } }
                        .awaitAll()
                }.mapNotNull { (id, url) -> url?.let { id to it } }.toMap()
                store.applyArtwork(found)
            }
        } finally {
            filling.remove(playlistId)
        }
    }

    private fun oembedCover(trackId: String): String? = runCatching {
        val url = "https://open.spotify.com/oembed?url=https://open.spotify.com/track/$trackId"
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) return null
            val thumb = Json.parseToJsonElement(r.body?.string().orEmpty()).path("thumbnail_url").asString()
            thumb?.let(::largeCover)
        }
    }.getOrNull()

    companion object {
        /** The embed page lists at most this many songs (checked: 150-song playlists return 100). */
        const val EMBED_LIMIT = 100

        /** Spotify image ids encode the size: 300px (…1e02) -> 640px (…b273). */
        fun largeCover(url: String) = url.replace("ab67616d00001e02", "ab67616d0000b273")

        private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private val NEXT_DATA = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        /** open.spotify.com/(intl-xx/)playlist|album/<id>, spotify:playlist:<id>, or a bare id. */
        fun parseLink(raw: String): Link? {
            val s = raw.trim()
            Regex("""open\.spotify\.com/(?:intl-[a-z]{2}(?:-[a-zA-Z]+)?/)?(?:embed/)?(playlist|album)/([A-Za-z0-9]{10,})""").find(s)
                ?.let { return Link(it.groupValues[1], it.groupValues[2]) }
            Regex("""spotify:(playlist|album):([A-Za-z0-9]{10,})""").find(s)?.let { return Link(it.groupValues[1], it.groupValues[2]) }
            if (Regex("^[A-Za-z0-9]{22}$").matches(s)) return Link("playlist", s)
            return null
        }

        /** Reads the embed page's __NEXT_DATA__ JSON into a local playlist. */
        fun parseEmbed(html: String, link: Link): LocalPlaylist? {
            val data = NEXT_DATA.find(html)?.groupValues?.get(1) ?: return null
            val root = runCatching { Json.parseToJsonElement(data) }.getOrNull() ?: return null
            val entity = root.path("props", "pageProps", "state", "data", "entity") as? JsonObject ?: return null
            val name = (entity.path("name") ?: entity.path("title")).asString() ?: "Playlist Spotify"
            val cover = (entity.path("coverArt", "sources") as? JsonArray)
                ?.maxByOrNull { it.path("width").asString()?.toIntOrNull() ?: 0 }?.path("url").asString()
            val tracks = (entity.path("trackList") as? JsonArray).orEmpty().mapNotNull { t ->
                val uri = t.path("uri").asString() ?: return@mapNotNull null
                if (!uri.startsWith("spotify:track:")) return@mapNotNull null // skip podcast episodes
                Track(
                    id = Track.SP + uri.removePrefix("spotify:track:"),
                    title = t.path("title").asString() ?: return@mapNotNull null,
                    artists = t.path("subtitle").asString().orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() },
                    album = if (link.type == "album") name else null,
                    artworkUrl = if (link.type == "album") cover else null,
                    durationMs = t.path("duration").asString()?.toLongOrNull() ?: 0,
                    explicit = t.path("isExplicit").asString() == "true",
                )
            }
            if (tracks.isEmpty()) return null
            val rawCount = (entity.path("trackList") as? JsonArray)?.size ?: 0
            return LocalPlaylist(
                id = "spotify-${link.type}-${link.id}", name = name, source = "Spotify",
                // Same songs, same order as on Spotify (a song listed twice stays twice).
                tracks = tracks, artworkUrl = cover,
                owner = entity.path("subtitle").asString()?.takeIf { it.isNotBlank() && link.type == "playlist" },
                truncated = rawCount >= EMBED_LIMIT,
            )
        }

        private fun JsonElement?.path(vararg keys: String): JsonElement? {
            var cur = this
            for (k in keys) cur = (cur as? JsonObject)?.get(k) ?: return null
            return cur
        }

        private fun JsonElement?.asString(): String? = (this as? JsonPrimitive)?.content
    }
}
