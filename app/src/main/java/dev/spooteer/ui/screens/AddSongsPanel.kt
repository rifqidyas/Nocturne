package dev.spooteer.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.curation.KnownSongs
import dev.spooteer.data.curation.SongSuggestions
import dev.spooteer.data.curation.SuggestionCache
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.SearchFilter
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Where the songs in "Tambah lagu" come from. */
enum class AddSource { SUGGESTED, RECENT, LIKED }

/** Suggestions per playlist, kept 5 minutes while the app runs. */
private val suggestionCache = SuggestionCache()

/**
 * "Tambah lagu" for a playlist stored in Nocturne (made here or imported), like Spotify's Add
 * panel: search, suggestions from the playlist's own songs, recently played and Liked songs.
 * Each song has a play button (plays now, the queue stays) and + / ✓ to add or remove it.
 * Phone: inside a sheet; Windows: a column next to the songs.
 */
@Composable
fun AddSongsPanel(
    playlistId: String,
    player: PlayerController,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
) {
    val c = LocalContext.current.container
    val deps = remember(player) {
        AddSongsDeps(
            store = c.store,
            playerUi = player.ui,
            playNow = player::playNow,
            togglePlay = player::togglePlay,
            searchSongs = { q ->
                withContext(Dispatchers.IO) { withTimeout(20_000) { c.youtubeMusic.search(q, SearchFilter.SONGS).tracks } }
            },
            radio = { seed ->
                c.videoIdOf(seed)?.let { vid ->
                    withContext(Dispatchers.IO) {
                        withTimeout(15_000) { c.youtubeMusic.similarSongs(vid, seed.artists.firstOrNull(), exclude = emptySet(), limit = 25) }
                    }
                } ?: emptyList()
            },
            canSeed = { c.videoIdOf(it) != null },
        )
    }
    AddSongsPanel(playlistId, deps, modifier, onClose)
}

/** What the panel works with (the app's own in the app, fakes in tests). */
class AddSongsDeps(
    val store: LocalStore,
    val playerUi: kotlinx.coroutines.flow.StateFlow<dev.spooteer.playback.PlayerUi>,
    val playNow: (Track) -> Unit,
    val togglePlay: () -> Unit,
    /** Songs for a search (may throw). */
    val searchSongs: suspend (String) -> List<Track>,
    /** YouTube Music's radio of a song (may throw). */
    val radio: suspend (Track) -> List<Track>,
    /** The song has a YouTube recording, so it can have a radio. */
    val canSeed: (Track) -> Boolean,
    val cache: SuggestionCache = suggestionCache,
)

@Composable
fun AddSongsPanel(
    playlistId: String,
    deps: AddSongsDeps,
    modifier: Modifier = Modifier,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val store = deps.store
    val local by store.state.collectAsStateWithLifecycle()
    val ui by deps.playerUi.collectAsStateWithLifecycle()
    val playlist = local.playlists.firstOrNull { it.id == playlistId }
    // Deleted meanwhile (e.g. from the other device): nothing to add to.
    LaunchedEffect(playlist == null) { if (playlist == null) onClose() }
    if (playlist == null) return

    val known = remember(playlist.tracks, local.matches) { KnownSongs.of(playlist.tracks, local.matches) }
    val scope = rememberCoroutineScope()
    var source by remember(playlistId) { mutableStateOf(AddSource.SUGGESTED) }
    var query by remember(playlistId) { mutableStateOf("") }

    // ---- Suggestions -----------------------------------------------------------------------
    var feedVersion by remember(playlistId) { mutableStateOf(0) }
    val (feed, fromPlaylist) = remember(playlistId, feedVersion) {
        deps.cache.get(playlistId) { newSuggestions(deps, playlistId) }
    }
    var suggestions by remember(feed) { mutableStateOf(feed.shown) }
    var loading by remember(feed) { mutableStateOf(false) }
    // A page has been loaded (screen state: a quick load that finds nothing still redraws the panel).
    var loaded by remember(feed) { mutableStateOf(feed.started && !(feed.shown.isEmpty() && feed.canLoadMore)) }
    fun loadMore() {
        if (loading || (feed.started && !feed.canLoadMore)) return
        loading = true
        scope.launch {
            suggestions = runCatching { feed.loadMore() }.getOrDefault(feed.shown)
            loading = false
            loaded = true
        }
    }
    // First page (also when an earlier load was cut off by closing the panel).
    LaunchedEffect(feed) { if (!feed.started || (feed.shown.isEmpty() && feed.canLoadMore)) loadMore() }

    fun toggle(t: Track) {
        val p = store.state.value.playlists.firstOrNull { it.id == playlistId } ?: return
        val at = KnownSongs.indexIn(p.tracks, t, store.state.value.matches)
        if (at >= 0) {
            store.removeFromPlaylist(p.id, at, p.tracks[at].id)
            Toast.makeText(context, tr("Dihapus dari ${p.name}", "Removed from ${p.name}"), Toast.LENGTH_SHORT).show()
        } else {
            store.addToPlaylist(p.id, listOf(t))
            Toast.makeText(context, tr("Ditambahkan ke ${p.name}", "Added to ${p.name}"), Toast.LENGTH_SHORT).show()
            // Like Spotify: 3 new suggestions from this song's radio, right under it.
            if (query.isBlank() && source == AddSource.SUGGESTED && suggestions.any { it.id == t.id }) scope.launch {
                suggestions = runCatching { feed.afterAdd(t) }.getOrDefault(feed.shown)
            }
        }
    }
    fun play(t: Track) { if (ui.track?.id == t.id) deps.togglePlay() else deps.playNow(t) }

    // ---- Search (songs only, after a short pause in typing) --------------------------------
    var results by remember(playlistId) { mutableStateOf<Load<List<Track>>?>(null) }
    var searchAgain by remember { mutableStateOf(0) }
    LaunchedEffect(query, searchAgain) {
        val q = query.trim()
        if (q.isEmpty()) { results = null; return@LaunchedEffect }
        delay(450)
        results = Load.Loading
        results = try {
            Load.Ok(deps.searchSongs(q).filter { !it.video })
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Typing on (a newer search) or the panel closed: no error to show.
            if (e is kotlinx.coroutines.TimeoutCancellationException) Load.Err(tr("Pencarian gagal. Periksa koneksi internet.", "Search failed. Check your internet connection."))
            else throw e
        } catch (e: Exception) {
            Load.Err(tr("Pencarian gagal. Periksa koneksi internet.", "Search failed. Check your internet connection."))
        }
    }

    Column(modifier) {
        // Header
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Tambah lagu", "Add songs"), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text)
                Text(playlist.name, fontSize = 13.sp, color = Sp.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = Sp.TextDim) }
        }
        if (playlist.source != LocalStore.SOURCE_WAVE) Text(
            tr("Lagu yang ditambah hanya tersimpan di Nocturne, tidak di ${playlist.source}.",
                "Songs you add are saved in Nocturne only, not on ${playlist.source}."),
            fontSize = 12.sp, color = Sp.TextMuted, lineHeight = 16.sp,
            modifier = Modifier.padding(horizontal = 18.dp).padding(top = 4.dp),
        )
        OutlinedTextField(
            value = query, onValueChange = { query = it.take(100) }, singleLine = true,
            placeholder = { Text(tr("Cari lagu", "Search for songs")) },
            leadingIcon = { Icon(Icons.Default.Search, null, tint = Sp.TextDim) },
            trailingIcon = if (query.isNotEmpty()) ({
                IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, tr("Hapus pencarian", "Clear search"), tint = Sp.TextDim) }
            }) else null,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sp.Accent, cursorColor = Sp.Accent),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).textEntry(),
        )

        if (query.isBlank()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SourceChip(tr("Disarankan", "Suggested"), source == AddSource.SUGGESTED) { source = AddSource.SUGGESTED }
                SourceChip(tr("Baru diputar", "Recently played"), source == AddSource.RECENT) { source = AddSource.RECENT }
                SourceChip(tr("Lagu disukai", "Liked songs"), source == AddSource.LIKED) { source = AddSource.LIKED }
            }
            if (source == AddSource.SUGGESTED) Text(
                if (fromPlaylist) tr("Berdasarkan lagu di playlist ini", "Based on the songs in this playlist")
                else tr("Berdasarkan lagu yang kamu dengar", "Based on what you listen to"),
                fontSize = 12.sp, color = Sp.TextMuted, modifier = Modifier.padding(horizontal = 18.dp).padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(4.dp))

        val rows: List<Track>
        val empty: String
        when {
            query.isNotBlank() -> {
                rows = (results as? Load.Ok)?.data.orEmpty()
                empty = tr("Tidak ada lagu yang cocok.", "No matching songs.")
            }
            source == AddSource.SUGGESTED -> {
                rows = suggestions
                empty = if (loaded && !loading) tr("Belum ada saran. Putar beberapa lagu, atau cari lagu di atas.",
                    "No suggestions yet. Play a few songs, or search above.") else ""
            }
            source == AddSource.RECENT -> {
                rows = remember(local.recent, local.playHistory) {
                    (local.recent + local.playHistory.map { it.track }).filter { !it.video }.distinctBy { it.id }.take(50)
                }
                empty = tr("Lagu yang baru kamu putar akan muncul di sini.", "Songs you played lately show up here.")
            }
            else -> {
                rows = local.liked
                empty = tr("Lagu yang kamu sukai akan muncul di sini.", "Songs you like show up here.")
            }
        }

        // Each list starts at its top (search results, or another source).
        val listState = remember(source, query.isBlank()) { LazyListState() }
        // Suggestions: the next page when you scroll near the end (up to 100 songs, like Spotify).
        val nearEnd by remember(listState) {
            derivedStateOf {
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                last >= listState.layoutInfo.totalItemsCount - 5
            }
        }
        LaunchedEffect(nearEnd, source, query, suggestions.size, loaded) {
            if (nearEnd && query.isBlank() && source == AddSource.SUGGESTED && loaded) loadMore()
        }

        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
            val search = results
            when {
                query.isNotBlank() && (search == null || search == Load.Loading) -> item("loading") { PanelLoading() }
                query.isNotBlank() && search is Load.Err -> item("error") {
                    PanelMessage(search.message, tr("Coba lagi", "Try again")) { searchAgain++ }
                }
                rows.isEmpty() && !(source == AddSource.SUGGESTED && query.isBlank() && (loading || !loaded)) -> item("empty") {
                    if (query.isBlank() && source == AddSource.SUGGESTED) PanelMessage(empty, tr("Coba lagi", "Try again")) {
                        deps.cache.drop(playlistId); feedVersion++
                    } else PanelMessage(empty)
                }
            }
            items(rows, key = { it.id }) { t ->
                AddSongRow(
                    t,
                    inPlaylist = known.hasExact(t),
                    current = ui.track?.id == t.id,
                    playing = ui.track?.id == t.id && (ui.isPlaying || ui.isBuffering),
                    unavailable = t.id in local.unavailable,
                    onPlay = { play(t) },
                    onToggle = { toggle(t) },
                )
            }
            if (query.isBlank() && source == AddSource.SUGGESTED && loading) item("more") { PanelLoading() }
        }
    }
}

/** A new suggestion list for the playlist: seeds from its songs (else from your listening). */
private fun newSuggestions(deps: AddSongsDeps, playlistId: String): Pair<SongSuggestions, Boolean> {
    val s = deps.store.state.value
    val p = s.playlists.firstOrNull { it.id == playlistId }
    val seeds = SongSuggestions.seedsFor(
        playlist = p?.tracks.orEmpty(),
        history = s.playHistory.map { it.track } + s.recent,
        liked = s.liked,
        canSeed = deps.canSeed,
    )
    val feed = SongSuggestions(
        seeds.tracks,
        radio = deps.radio,
        known = {
            val now = deps.store.state.value
            KnownSongs.of(now.playlists.firstOrNull { it.id == playlistId }?.tracks.orEmpty(), now.matches)
        },
    )
    return feed to seeds.fromPlaylist
}

@Composable
private fun SourceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) Sp.Accent else Sp.CardHigh)
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Sp.OnAccent else Sp.Text)
    }
}

@Composable
private fun AddSongRow(
    t: Track,
    inPlaylist: Boolean,
    current: Boolean,
    playing: Boolean,
    unavailable: Boolean,
    onPlay: () -> Unit,
    onToggle: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(t.artworkUrl, 46.dp, shape = RoundedCornerShape(8.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = when { unavailable -> Sp.TextMuted; current -> Sp.Accent; else -> Sp.Text })
            Text(t.artistLine, fontSize = 12.sp, color = Sp.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onPlay, enabled = !unavailable) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                if (playing) tr("Jeda", "Pause") else tr("Putar", "Play"), tint = if (current) Sp.Accent else Sp.TextDim)
        }
        IconButton(onClick = onToggle) {
            Icon(
                if (inPlaylist) Icons.Default.CheckCircle else Icons.Default.AddCircleOutline,
                if (inPlaylist) tr("Hapus dari playlist", "Remove from playlist") else tr("Tambahkan ke playlist", "Add to playlist"),
                tint = if (inPlaylist) Sp.Accent else Sp.TextDim,
            )
        }
    }
}

@Composable
private fun PanelLoading() {
    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp, color = Sp.Accent)
    }
}

@Composable
private fun PanelMessage(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, fontSize = 13.sp, color = Sp.TextDim, lineHeight = 18.sp)
        if (action != null) TextButton(onClick = onAction) { Text(action, color = Sp.Accent) }
    }
}
