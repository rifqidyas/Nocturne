package dev.spooteer.data.source

import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.HomeSection
import dev.spooteer.data.model.Lyrics
import dev.spooteer.data.model.SearchResults
import dev.spooteer.data.model.Track

/*
 * The same "abilities" Spotube's plugin system defines (metadata / audio /
 * lyrics), implemented natively in Kotlin. Running native code instead of
 * Spotube's sandboxed JS plugins keeps Spooteer fast and light on Android.
 * New sources can be added by implementing one of these interfaces.
 */

interface MetadataProvider {
    val name: String
    /** True when this provider needs (and has) a signed-in account. */
    val requiresLogin: Boolean
    suspend fun home(): List<HomeSection>
    suspend fun search(query: String): SearchResults
    suspend fun collection(ref: CollectionRef): CollectionDetail
    suspend fun userLibrary(): List<CollectionRef> = emptyList()
    suspend fun likedTracks(): List<Track> = emptyList()
    suspend fun setLiked(track: Track, liked: Boolean) {}
}

/** Resolves a track into a directly playable audio URL. */
interface AudioProvider {
    val name: String
    suspend fun resolve(track: Track, preferHighQuality: Boolean): ResolvedStream
}

data class ResolvedStream(
    val url: String,
    val mimeType: String?,
    val bitrate: Int,
    /** The YouTube video the audio came from, cached so we don't search again. */
    val matchedVideoId: String,
    val expiresAtMs: Long,
)

interface LyricsProvider {
    val name: String
    suspend fun lyrics(track: Track): Lyrics?
}
