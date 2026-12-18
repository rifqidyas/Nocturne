package dev.spooteer.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.SearchResults
import dev.spooteer.data.ytmusic.SearchFilter
import dev.spooteer.data.ytmusic.YtMusicProvider
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.ChipRow
import dev.spooteer.ui.components.CollectionCard
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.components.SectionTitle
import dev.spooteer.ui.components.TrackRow
import dev.spooteer.ui.components.VideoCarousel
import dev.spooteer.ui.components.pressScale
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.theme.Sp
import dev.spooteer.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A "Jelajahi" tile: [key] is stable (cover cache), [query] finds YouTube Music's own
 * playlist for the cover photo, [icon] is the genre's logo (also shown offline).
 */
private class Genre(val key: String, val id: String, val en: String, val query: String, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val label: String get() = tr(id, en)
}

private val BROWSE = with(Icons.Default) {
    listOf(
        Genre("pop", "Pop", "Pop", "pop hits", Mic),
        Genre("indie", "Indie", "Indie", "indie", Headphones),
        Genre("dangdut", "Dangdut", "Dangdut", "dangdut", Celebration),
        Genre("kpop", "K-Pop", "K-Pop", "k-pop hits", AutoAwesome),
        Genre("hiphop", "Hip-Hop", "Hip-Hop", "hip hop hits", GraphicEq),
        Genre("rock", "Rock", "Rock", "rock classics", ElectricBolt),
        Genre("jazz", "Jazz", "Jazz", "jazz classics", Piano),
        Genre("lofi", "Lo-fi", "Lo-fi", "lofi", Bedtime),
        Genre("rnb", "R&B", "R&B", "r&b hits", Favorite),
        Genre("edm", "EDM", "EDM", "edm hits", Equalizer),
        Genre("acoustic", "Akustik", "Acoustic", "acoustic hits", MusicNote),
        Genre("anime", "Anime", "Anime", "anime songs", Animation),
    )
}

private enum class Filter(private val id: String, private val en: String, val api: SearchFilter?) {
    ALL("Semua", "All", null), SONGS("Lagu", "Songs", SearchFilter.SONGS), VIDEOS("Video", "Videos", SearchFilter.VIDEOS),
    ALBUMS("Album", "Albums", SearchFilter.ALBUMS), PLAYLISTS("Playlist", "Playlists", SearchFilter.PLAYLISTS),
    ARTISTS("Artis", "Artists", SearchFilter.ARTISTS);

    val label: String get() = tr(id, en)
}

/**
 * Endless list of one search category: loads ~20 results at a time as you scroll.
 * Only the rows on screen are drawn (LazyColumn), so a long list stays light.
 */
class SearchPager(private val scope: CoroutineScope, private val fetch: suspend (String?) -> YtMusicProvider.SearchPage) {
    var results by mutableStateOf(SearchResults()); private set
    var loading by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var finished by mutableStateOf(false); private set
    private var started = false
    private var next: String? = null

    fun loadMore() {
        if (loading || finished) return
        loading = true
        error = null
        scope.launch {
            runCatching { fetch(if (started) next else null) }
                .onSuccess { p ->
                    results = results.merge(p.results)
                    next = p.next
                    started = true
                    finished = p.next == null || results.size() >= MAX_RESULTS
                }
                .onFailure { error = it.message ?: tr("Gagal memuat hasil berikutnya", "Couldn't load more results") }
            loading = false
        }
    }

    private companion object {
        /** Safety cap far beyond what anyone scrolls; YouTube Music usually ends sooner. */
        const val MAX_RESULTS = 1000
        fun SearchResults.size() = tracks.size + videos.size + albums.size + playlists.size + artists.size
        fun SearchResults.merge(o: SearchResults) = SearchResults(
            tracks = (tracks + o.tracks).distinctBy { it.id },
            videos = (videos + o.videos).distinctBy { it.id },
            albums = (albums + o.albums).distinctBy { it.id },
            playlists = (playlists + o.playlists).distinctBy { it.id },
            artists = (artists + o.artists).distinctBy { it.id },
        )
    }
}

/** Keeps the pagers of recent searches, so switching tabs or filters doesn't reload them. */
class SearchPagers : ViewModel() {
    private val pagers = LinkedHashMap<String, SearchPager>()
    fun get(key: String, fetch: suspend (String?) -> YtMusicProvider.SearchPage): SearchPager =
        pagers.getOrPut(key) { SearchPager(viewModelScope, fetch) }.also {
            while (pagers.size > 8) pagers.remove(pagers.keys.first())
        }
}

@Composable
fun SearchScreen(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val focus = LocalFocusManager.current
    val fieldFocus = remember { FocusRequester() }
    var query by rememberSaveable { mutableStateOf("") }
    // Like YouTube Music / Echo: typing shows suggestions; the full search runs on Enter or a tapped suggestion.
    var submitted by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var focused by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    val ui by player.ui.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val history = c.store.state.collectAsStateWithLifecycle().value.searchHistory
    val listState = rememberLazyListState()
    val pagers: SearchPagers = viewModel { SearchPagers() }
    // Genre cover photos: saved ones at once, then refreshed (at most weekly) in the background.
    var genreArt by remember { mutableStateOf(c.genreArt.cached()) }
    LaunchedEffect(Unit) {
        genreArt = runCatching { c.genreArt.load(BROWSE.associate { it.key to it.query }) }.getOrDefault(genreArt)
    }

    LaunchedEffect(query, focused) {
        val q = query.trim()
        if (!focused || q.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250) // typing pause, so not one request per letter
        suggestions = c.youtubeMusic.suggestions(q)
    }
    fun submit(q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        query = t; submitted = t; suggestions = emptyList(); focus.clearFocus()
        c.store.addSearch(t)
    }
    // A search started elsewhere (e.g. "Cari" on a recognized song).
    val pending by c.pendingSearch.collectAsStateWithLifecycle()
    LaunchedEffect(pending) {
        pending?.let { submit(it); c.pendingSearch.value = null }
    }
    // Back while typing closes the search panel (first back only hides the keyboard).
    BackHandler(enabled = focused) { focus.clearFocus() }

    val f = Filter.entries[filter]
    // "Semua" = 1 request with every category on top, then endless "more songs" below.
    val (results, retry) = rememberLoad("search", submitted) {
        if (submitted.isBlank()) SearchResults() else c.youtubeMusic.search(submitted)
    }
    val pagerFilter = f.api ?: SearchFilter.SONGS
    val pager = if (submitted.isBlank()) null
    else pagers.get("$submitted|${pagerFilter.name}") { token -> c.youtubeMusic.searchPage(submitted, pagerFilter, token) }
    val showingResults = !focused && submitted.isNotBlank()

    // Endless scroll: fetch the next page when the last rows come into view.
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 6
        }
    }
    LaunchedEffect(pager, showingResults, f) {
        val p = pager ?: return@LaunchedEffect
        if (!showingResults) return@LaunchedEffect
        // On "Semua", wait for the top results first (and skip when there are none).
        fun topReady() = (results.value as? Load.Ok)?.data?.isEmpty == false
        snapshotFlow { nearEnd && !p.loading && !p.finished && p.error == null && (f != Filter.ALL || topReady()) }
            .collect { if (it) p.loadMore() }
    }
    // A new search or filter starts at the top (but returning to the tab keeps your place).
    var lastKey by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(submitted, filter) {
        val key = "$submitted|$filter"
        if (lastKey.isNotEmpty() && lastKey != key) listState.scrollToItem(0)
        lastKey = key
    }

    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = BottomChromePadding)) {
        item(key = "field") {
            Text(tr("Cari", "Search"), style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.statusBarsPadding().padding(start = Dim.ScreenPad, top = 16.dp, bottom = 14.dp))
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(tr("Lagu, video, artis, atau album", "Songs, videos, artists or albums"), color = Color(0xFF6B6B6B)) },
                leadingIcon = { Icon(Icons.Default.Search, null, tint = Color.Black) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = {
                        query = ""; suggestions = emptyList(); fieldFocus.requestFocus()
                    }) { Icon(Icons.Default.Close, tr("Hapus", "Clear"), tint = Color.Black) }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                shape = RoundedCornerShape(14.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = if (Sp.isDark) Color.White else Sp.Card,
                    unfocusedContainerColor = if (Sp.isDark) Color.White else Sp.Card,
                    focusedTextColor = Color.Black, unfocusedTextColor = Color.Black,
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = Color.Black,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Dim.ScreenPad).textEntry()
                    .focusRequester(fieldFocus).onFocusChanged {
                        // Leaving the field without searching puts the last search back (like YouTube).
                        if (focused && !it.isFocused) query = submitted
                        focused = it.isFocused
                    },
            )
        }

        // Typing (field focused): recent searches and suggestions replace everything below,
        // like YouTube / Spotify.
        if (focused) {
            searchPanel(
                query = query.trim(), history = history, suggestions = suggestions,
                onPick = ::submit, onFill = { query = it },
                onRemove = { c.store.removeSearch(it) }, onClear = { c.store.clearSearches() },
            )
            return@LazyColumn
        }

        if (submitted.isBlank()) {
            item(key = "browse-title") {
                Text(tr("Jelajahi", "Browse"), style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = Dim.ScreenPad, top = Dim.SectionGap, bottom = 14.dp))
            }
            items(BROWSE.chunked(2), key = { it.first().key }) { pair ->
                Row(Modifier.padding(horizontal = Dim.ScreenPad, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { genre ->
                        GenreTile(genre, genreArt[genre.key], Modifier.weight(1f)) { submit(genre.label) }
                    }
                }
            }
            return@LazyColumn
        }

        item(key = "chips") {
            Spacer(Modifier.height(14.dp))
            ChipRow(Filter.entries.map { it.label }, filter) { filter = it }
        }

        val onOpen: (CollectionRef) -> Unit = { nav.openCollection(it) }

        if (f == Filter.ALL) {
            when (val r = results.value) {
                Load.Loading -> item(key = "loading") { LoadingBox() }
                is Load.Err -> item(key = "error") { ErrorBox(r.message, retry) }
                is Load.Ok -> {
                    val data = r.data
                    if (data.isEmpty) item(key = "empty") { ErrorBox(tr("Tidak ada hasil untuk \"$submitted\"", "No results for \"$submitted\"")) }
                    val top = data.tracks.take(4)
                    if (top.isNotEmpty()) item(key = "songs-title") {
                        SectionTitle(tr("Lagu", "Songs"), Modifier.padding(top = 18.dp, bottom = 6.dp))
                    }
                    items(top, key = { "t" + it.id }, contentType = { "track" }) { t ->
                        TrackRow(t, ui.track?.id == t.id, dl[t.id], onClick = { player.play(listOf(t)) },
                            actions = trackActions(context, player, t, dl[t.id], onOpen = onOpen))
                    }
                    if (data.videos.isNotEmpty()) item(key = "videos-carousel") {
                        VideoCarousel(tr("Video", "Videos"), data.videos) { i -> player.play(data.videos, i, asVideo = true) }
                    }
                    fun section(title: String, refs: List<CollectionRef>) {
                        if (refs.isEmpty()) return
                        item(key = title) {
                            SectionTitle(title, Modifier.padding(top = Dim.SectionGap, bottom = 14.dp))
                            LazyRow(contentPadding = PaddingValues(horizontal = Dim.ScreenPad), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                items(refs.distinctBy { it.id }, key = { it.id }) { CollectionCard(it, onClick = { onOpen(it) }, size = 132.dp) }
                            }
                        }
                    }
                    section(tr("Artis", "Artists"), data.artists)
                    section(tr("Album", "Albums"), data.albums)
                    section(tr("Playlist", "Playlists"), data.playlists)

                    // Endless "more songs" under the top results.
                    if (pager != null && !data.isEmpty) {
                        val shown = top.mapTo(HashSet()) { it.id }
                        val more = pager.results.tracks.filterNot { it.id in shown }
                        if (more.isNotEmpty()) item(key = "more-title") {
                            SectionTitle(tr("Lagu lainnya", "More songs"), Modifier.padding(top = Dim.SectionGap, bottom = 6.dp))
                        }
                        items(more, key = { "m" + it.id }, contentType = { "track" }) { t ->
                            TrackRow(t, ui.track?.id == t.id, dl[t.id], onClick = { player.play(listOf(t)) },
                                actions = trackActions(context, player, t, dl[t.id], onOpen = onOpen))
                        }
                        pagerFooter(pager)
                    }
                }
            }
            return@LazyColumn
        }

        // One category: the whole list, page by page.
        val p = pager ?: return@LazyColumn
        val data = p.results
        when (f) {
            Filter.SONGS -> items(data.tracks, key = { "t" + it.id }, contentType = { "track" }) { t ->
                TrackRow(t, ui.track?.id == t.id, dl[t.id], onClick = { player.play(listOf(t)) },
                    actions = trackActions(context, player, t, dl[t.id], onOpen = onOpen))
            }
            Filter.VIDEOS -> items(data.videos, key = { "v" + it.id }, contentType = { "track" }) { t ->
                TrackRow(t, ui.track?.id == t.id, dl[t.id], onClick = { player.play(data.videos, data.videos.indexOf(t), asVideo = true) },
                    actions = trackActions(context, player, t, dl[t.id], onOpen = onOpen))
            }
            Filter.ALBUMS -> items(data.albums.distinctBy { it.id }, key = { it.id }, contentType = { "ref" }) { CollectionRow(it) { onOpen(it) } }
            Filter.PLAYLISTS -> items(data.playlists.distinctBy { it.id }, key = { it.id }, contentType = { "ref" }) { CollectionRow(it) { onOpen(it) } }
            Filter.ARTISTS -> items(data.artists.distinctBy { it.id }, key = { it.id }, contentType = { "ref" }) { CollectionRow(it) { onOpen(it) } }
            Filter.ALL -> Unit
        }
        if (p.finished && data.isEmpty) item(key = "empty") { ErrorBox(tr("Tidak ada hasil untuk \"$submitted\"", "No results for \"$submitted\"")) }
        else pagerFooter(p, firstPage = data.isEmpty)
    }
}

/** Spinner while the next page loads, or a retry button if it failed. */
/**
 * Genre tile: colour, name and the genre's logo, with a cover photo tilted into the
 * bottom-right corner (YouTube Music's own playlist for that genre).
 */
@Composable
private fun GenreTile(genre: Genre, photo: String?, modifier: Modifier, onClick: () -> Unit) {
    val tint = Sp.tintFor(genre.key)
    Box(
        modifier.height(104.dp).clip(RoundedCornerShape(12.dp))
            .background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.78f))))
            .pressScale(onClick),
    ) {
        if (photo != null) {
            coil3.compose.AsyncImage(
                photo, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.align(Alignment.BottomEnd).size(74.dp)
                    .graphicsLayer { translationX = 14.dp.toPx(); translationY = 8.dp.toPx(); rotationZ = 22f }
                    .clip(RoundedCornerShape(8.dp)),
            )
        }
        Column(Modifier.padding(14.dp)) {
            Text(genre.label, style = MaterialTheme.typography.titleMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
                Icon(genre.icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

private fun LazyListScope.pagerFooter(p: SearchPager, firstPage: Boolean = false) {
    when {
        p.error != null -> item(key = "pager-error") { ErrorBox(p.error!!) { p.loadMore() } }
        firstPage && !p.finished -> item(key = "pager-first") { LoadingBox() }
        !p.finished -> item(key = "pager-loading") {
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = Sp.Accent)
            }
        }
    }
}

/** Recent searches + suggestions while the search field is focused. */
private fun LazyListScope.searchPanel(
    query: String,
    history: List<String>,
    suggestions: List<String>,
    onPick: (String) -> Unit,
    onFill: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    val recent = if (query.isEmpty()) history else history.filter { it.contains(query, ignoreCase = true) }.take(4)
    val suggested = suggestions.filterNot { s -> recent.any { it.equals(s, ignoreCase = true) } }

    if (query.isEmpty()) item(key = "history-title") {
        Row(Modifier.fillMaxWidth().padding(start = Dim.ScreenPad, end = 8.dp, top = 18.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Pencarian terakhir", "Recent searches"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f))
            if (history.isNotEmpty()) TextButton(onClick = onClear) { Text(tr("Hapus semua", "Clear all"), color = Sp.Accent) }
        }
    }
    if (query.isEmpty() && history.isEmpty()) item(key = "history-empty") {
        Text(tr("Belum ada riwayat. Lagu, artis, atau album yang kamu cari akan muncul di sini.", "No history yet. Songs, artists or albums you search for will show up here."),
            style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim,
            modifier = Modifier.padding(horizontal = Dim.ScreenPad, vertical = 12.dp))
    }
    items(recent, key = { "h-$it" }) { h ->
        PanelRow(Icons.Default.History, h, onClick = { onPick(h) }) {
            IconButton(onClick = { onRemove(h) }) { Icon(Icons.Default.Close, tr("Hapus dari riwayat", "Remove from history"), tint = Sp.TextMuted, modifier = Modifier.size(18.dp)) }
        }
    }
    items(suggested, key = { "s-$it" }) { s ->
        PanelRow(Icons.Default.Search, s, onClick = { onPick(s) }) {
            // ↖ puts the suggestion in the field so you can keep typing (like YouTube).
            IconButton(onClick = { onFill(s) }) { Icon(Icons.Default.NorthWest, tr("Isi ke kolom cari", "Fill into search box"), tint = Sp.TextMuted, modifier = Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun PanelRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = Dim.ScreenPad, end = 8.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = Sp.TextMuted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Album / playlist / artist as a list row (filtered results). */
@Composable
private fun CollectionRow(ref: CollectionRef, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressScale(onClick).padding(horizontal = Dim.ScreenPad, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(ref.artworkUrl, 60.dp, shape = if (ref.kind == CollectionType.ARTIST) CircleShape else RoundedCornerShape(12.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(ref.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(ref.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}
