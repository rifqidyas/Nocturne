package dev.spooteer.ui.screens

import androidx.compose.ui.platform.LocalContext
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Track
import dev.spooteer.download.DlState
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.TrackMenuAction
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars

/** Loading / success / error wrapper for screen data. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ok<T>(val data: T) : Load<T>
    data class Err(val message: String) : Load<Nothing>
}

/**
 * Holds loaded screen data in the navigation entry's ViewModel. Switching tabs
 * and coming back shows the data instantly instead of reloading (and the
 * request keeps running if you navigate away mid-load).
 */
class ScreenDataStore : ViewModel() {
    class Entry(val state: MutableState<Load<Any?>>, var job: Job? = null)

    private val entries = HashMap<String, Entry>()

    fun entry(key: String, block: suspend () -> Any?): Entry =
        entries.getOrPut(key) { Entry(mutableStateOf(Load.Loading)).also { load(it, block, showLoading = true) } }

    /** Pull to refresh: keeps what's on screen, swaps in the new data when it arrives (old data stays on failure). */
    suspend fun refresh(e: Entry, block: suspend () -> Any?) {
        e.job?.cancel()
        runCatching { block() }
            .onSuccess { e.state.value = Load.Ok(it) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it
                if (e.state.value !is Load.Ok<*>) e.state.value = Load.Err(it.message ?: tr("Terjadi kesalahan", "Something went wrong")) }
    }

    fun load(e: Entry, block: suspend () -> Any?, showLoading: Boolean) {
        e.job?.cancel()
        if (showLoading) e.state.value = Load.Loading
        e.job = viewModelScope.launch {
            e.state.value = runCatching { Load.Ok(block()) }.getOrElse { Load.Err(it.message ?: tr("Terjadi kesalahan", "Something went wrong")) }
        }
    }
}

/** Loads once per [key] (cached across tab switches); the returned lambda reloads. */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> rememberLoad(vararg key: Any?, block: suspend () -> T): Pair<State<Load<T>>, () -> Unit> {
    // Explicit initializer: the Windows version can't create ViewModels by reflection.
    val store: ScreenDataStore = viewModel { ScreenDataStore() }
    val latest = rememberUpdatedState(block)
    val k = key.joinToString("|")
    val entry = remember(store, k) { store.entry(k) { latest.value() } }
    return (entry.state as State<Load<T>>) to { store.load(entry, { latest.value() }, showLoading = true) }
}

/** Like [rememberLoad], plus a suspend "pull to refresh" that runs [fresh] and keeps the old data visible meanwhile. */
@Suppress("UNCHECKED_CAST")
@Composable
fun <T> rememberRefreshableLoad(
    vararg key: Any?, fresh: suspend () -> T, block: suspend () -> T,
): Triple<State<Load<T>>, () -> Unit, suspend () -> Unit> {
    val store: ScreenDataStore = viewModel { ScreenDataStore() }
    val latest = rememberUpdatedState(block)
    val latestFresh = rememberUpdatedState(fresh)
    val k = key.joinToString("|")
    val entry = remember(store, k) { store.entry(k) { latest.value() } }
    return Triple(
        entry.state as State<Load<T>>,
        { store.load(entry, { latest.value() }, showLoading = true) },
        { store.refresh(entry) { latestFresh.value() } },
    )
}

/**
 * "Untukmu" (null until you've played or liked a few songs), and a suspend refresh. It is made
 * again by itself, with the old one in view, when your taste is no longer what it was made for:
 * after signing in, when plays from another device arrive, or after some hours.
 */
@OptIn(kotlinx.coroutines.FlowPreview::class)
@Suppress("UNCHECKED_CAST")
@Composable
fun rememberForYou(): Pair<State<Load<dev.spooteer.data.model.HomeFeed?>>, suspend () -> Unit> {
    val c = LocalContext.current.container
    val store: ScreenDataStore = viewModel { ScreenDataStore() }
    val lang = dev.spooteer.i18n.Lang.youtubeCode
    val entry = remember(store, lang) { store.entry("for-you|$lang") { c.recommender.forYou(lang) } }
    androidx.compose.runtime.LaunchedEffect(entry) {
        c.store.state
            .distinctUntilChanged { a, b -> a.plays === b.plays && a.liked === b.liked && a.playlists === b.playlists && a.playHistory === b.playHistory }
            .debounce(4_000)
            .collect { if (entry.state.value !is Load.Loading && c.recommender.outdated(lang)) store.refresh(entry) { c.recommender.forYou(lang) } }
    }
    return (entry.state as State<Load<dev.spooteer.data.model.HomeFeed?>>) to { store.refresh(entry) { c.recommender.forYou(lang, fresh = true) } }
}

/**
 * Pull down from the top to reload. The spinner uses the app's accent colour and
 * stays until [onRefresh] finishes.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PullRefresh(onRefresh: suspend () -> Unit, content: @Composable () -> Unit) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var refreshing by remember { androidx.compose.runtime.mutableStateOf(false) }
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            refreshing = true
            scope.launch { try { onRefresh() } finally { refreshing = false } }
        },
        state = state,
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.Indicator(
                state = state, isRefreshing = refreshing,
                containerColor = dev.spooteer.ui.theme.Sp.CardHigh, color = dev.spooteer.ui.theme.Sp.Accent,
                modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.TopCenter)
                    .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.statusBars),
            )
        },
    ) { content() }
}

fun toggleLike(context: Context, track: Track) {
    val c = context.container
    val liked = c.store.toggleLiked(track)
    // Signed in to YouTube Music: the like goes to the account too (like the 👍 on YouTube Music).
    if (c.ytmAccount.isSignedIn) c.videoIdOf(track)?.let { id -> c.appScope.launch { c.youtubeMusic.setLiked(id, liked) } }
    Toast.makeText(
        context,
        if (liked) tr("Ditambahkan ke Lagu yang Disukai", "Added to Liked Songs") else tr("Dihapus dari Lagu yang Disukai", "Removed from Liked Songs"),
        Toast.LENGTH_SHORT,
    ).show()
}

/** "Buka artis": instant when the channel is known, otherwise a quick YouTube Music lookup. */
fun openArtistOf(context: Context, track: Track, onOpen: (CollectionRef) -> Unit) {
    val c = context.container
    Toast.makeText(context, tr("Membuka artis…", "Opening artist…"), Toast.LENGTH_SHORT).show()
    c.appScope.launch {
        val ref = runCatching { c.youtubeMusic.findArtist(track, c.videoIdOf(track)) }.getOrNull()
        if (ref != null) onOpen(ref) else Toast.makeText(context, tr("Artis tidak ditemukan", "Artist not found"), Toast.LENGTH_SHORT).show()
    }
}

/** "Buka album": YouTube doesn't link songs to albums, so search and verify the album contains the song. */
fun openAlbumOf(context: Context, track: Track, onOpen: (CollectionRef) -> Unit) {
    val c = context.container
    Toast.makeText(context, tr("Mencari album…", "Finding album…"), Toast.LENGTH_SHORT).show()
    c.appScope.launch {
        val ref = runCatching { c.youtubeMusic.findAlbum(track, c.videoIdOf(track)) }.getOrNull()
        if (ref != null) onOpen(ref) else Toast.makeText(context, tr("Album lagu ini tidak ditemukan", "Album not found for this song"), Toast.LENGTH_SHORT).show()
    }
}

/** Where a song is shown, so its ⋮ menu offers the matching "remove" first. */
sealed interface TrackPlace {
    data object Anywhere : TrackPlace
    data object Liked : TrackPlace
    data object Downloads : TrackPlace
    /** A playlist stored on the phone (yours or imported); [index] = position in it. */
    data class Playlist(val playlistId: String, val index: Int) : TrackPlace
    /** "Disukai di YouTube Music": unlikes on your account, then [onRemoved] reloads the list. */
    data class YtmLiked(val onRemoved: () -> Unit) : TrackPlace
    data class History(val entry: dev.spooteer.data.local.HistoryEntry) : TrackPlace
}

/** The ⋮ menu of a song; [place] decides what "remove" means here. */
fun trackActions(
    context: Context,
    player: PlayerController,
    track: Track,
    dl: DlState?,
    place: TrackPlace = TrackPlace.Anywhere,
    onOpen: (CollectionRef) -> Unit,
): List<TrackMenuAction> {
    val c = context.container
    return buildList {
        // Remove it from where it is: playlist, liked songs, downloads, history…
        when (place) {
            TrackPlace.Anywhere -> Unit
            TrackPlace.Liked -> add(TrackMenuAction(tr("Hapus dari Lagu yang Disukai", "Remove from Liked Songs")) { toggleLike(context, track) })
            TrackPlace.Downloads -> add(TrackMenuAction(tr("Hapus dari Unduhan", "Remove from Downloads")) {
                c.downloads.remove(track.id)
                Toast.makeText(context, tr("Dihapus dari Unduhan", "Removed from Downloads"), Toast.LENGTH_SHORT).show()
            })
            is TrackPlace.Playlist -> add(TrackMenuAction(tr("Hapus dari playlist ini", "Remove from this playlist")) {
                c.store.removeFromPlaylist(place.playlistId, place.index, track.id)
                Toast.makeText(context, tr("Dihapus dari playlist", "Removed from playlist"), Toast.LENGTH_SHORT).show()
            })
            is TrackPlace.YtmLiked -> add(TrackMenuAction(tr("Hapus dari Disukai di YouTube Music", "Remove from Liked on YouTube Music")) {
                val id = c.videoIdOf(track) ?: return@TrackMenuAction
                c.appScope.launch {
                    runCatching { c.youtubeMusic.setLiked(id, false) }
                        .onSuccess { c.youtubeMusic.invalidatePersonalCache(); place.onRemoved() }
                        .onFailure { Toast.makeText(context, tr("Gagal menghapus, coba lagi", "Couldn't remove it, try again"), Toast.LENGTH_SHORT).show() }
                }
            })
            is TrackPlace.History -> add(TrackMenuAction(tr("Hapus dari riwayat", "Remove from history")) { c.store.removeHistory(place.entry) })
        }
        add(TrackMenuAction(tr("Tambahkan ke antrean", "Add to queue")) {
            player.addToQueue(track)
            Toast.makeText(context, tr("Ditambahkan ke antrean", "Added to queue"), Toast.LENGTH_SHORT).show()
        })
        add(TrackMenuAction(tr("Tambahkan ke playlist", "Add to playlist")) { c.playlistPicker.value = listOf(track) })
        add(TrackMenuAction(tr("Buka artis", "Go to artist")) { openArtistOf(context, track, onOpen) })
        if (!track.video) add(TrackMenuAction(tr("Buka album", "Go to album")) { openAlbumOf(context, track, onOpen) })
        if (track.video) add(TrackMenuAction(tr("Putar sebagai video", "Play as video")) { player.play(listOf(track), asVideo = true) })
        // Liking is the heart next to each song now, so it's not repeated here.
        // (Inside Downloads the remove at the top already covers this.)
        if (place != TrackPlace.Downloads) add(
            if (dl == DlState.DONE || dl == DlState.DOWNLOADING || dl == DlState.QUEUED)
                TrackMenuAction(tr("Hapus unduhan", "Remove download")) { c.downloads.remove(track.id) }
            else
                TrackMenuAction(tr("Unduh", "Download")) { c.downloads.download(listOf(track)) },
        )
        // Spotify songs: see which YouTube Music recording plays, and pick another one if needed.
        if (!track.isYouTube) add(TrackMenuAction(tr("Pilih sumber audio", "Choose audio source")) { c.matchPicker.value = track })
    }
}
