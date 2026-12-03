package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Mood
import dev.spooteer.data.model.SearchResults
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.SearchFilter
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.Load
import dev.spooteer.ui.screens.SearchPager
import dev.spooteer.ui.screens.SearchPagers
import dev.spooteer.ui.screens.playCollection
import dev.spooteer.ui.screens.rememberLoad
import dev.spooteer.ui.screens.rememberRefreshableLoad
import dev.spooteer.ui.screens.trackActions
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.delay

/** [key] matches the phone's genre keys, so both share the cached cover photos' format. */
private class GenreItem(val key: String, val id: String, val en: String, val query: String) {
    val label: String get() = tr(id, en)
}

private val GENRES = listOf(
    GenreItem("pop", "Pop", "Pop", "pop hits"), GenreItem("indie", "Indie", "Indie", "indie"), GenreItem("dangdut", "Dangdut", "Dangdut", "dangdut"),
    GenreItem("kpop", "K-Pop", "K-Pop", "k-pop hits"), GenreItem("hiphop", "Hip-Hop", "Hip-Hop", "hip hop hits"), GenreItem("rock", "Rock", "Rock", "rock classics"),
    GenreItem("jazz", "Jazz", "Jazz", "jazz classics"), GenreItem("lofi", "Lo-fi", "Lo-fi", "lofi"), GenreItem("rnb", "R&B", "R&B", "r&b hits"),
    GenreItem("edm", "EDM", "EDM", "edm hits"), GenreItem("acoustic", "Akustik", "Acoustic", "acoustic hits"), GenreItem("anime", "Anime", "Anime", "anime songs"),
)

/** Colour tile with its name and a cover photo tilted into the bottom-right corner (as on the phone). */
@Composable
private fun PhotoTile(label: String, photo: String?, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(112.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.6f))))
            .clickable(onClick = onClick).handCursor(),
    ) {
        if (photo != null) coil3.compose.AsyncImage(
            photo, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.align(Alignment.BottomEnd).size(84.dp)
                .graphicsLayer { translationX = 16.dp.toPx(); translationY = 10.dp.toPx(); rotationZ = 22f }
                .clip(RoundedCornerShape(10.dp)),
        )
        Text(label, style = display(21.sp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 18.dp, top = 16.dp, end = 70.dp))
    }
}

private enum class Kind(val id: String, val en: String, val api: SearchFilter?) {
    ALL("Semua", "All", null), SONGS("Lagu", "Songs", SearchFilter.SONGS), VIDEOS("Video", "Videos", SearchFilter.VIDEOS),
    ARTISTS("Artis", "Artists", SearchFilter.ARTISTS), ALBUMS("Album", "Albums", SearchFilter.ALBUMS),
    PLAYLISTS("Playlist", "Playlists", SearchFilter.PLAYLISTS);
    val label get() = tr(id, en)
}

/**
 * Search: before typing, recent searches, moods and genres; while typing, suggestions;
 * after Enter, the results. The field itself is in the top bar.
 */
@Composable
fun SearchPage(player: PlayerController, nav: NavHostController) {
    val search = LocalSearch.current
    val c = LocalContext.current.container
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val submit: (String) -> Unit = { q -> search.submit(q) { c.store.addSearch(it) }; focusManager.clearFocus() }
    var mood by remember { mutableStateOf<Mood?>(null) }
    // A new search or going back to the cards closes an open mood.
    LaunchedEffect(search.mode, search.submitted) { if (search.mode != SearchMode.BROWSE) mood = null }
    SearchRequests.mood?.let { mood = it; SearchRequests.mood = null }

    when {
        search.mode == SearchMode.SUGGEST && search.query.isNotBlank() -> Suggestions(search.query.trim(), submit)
        search.mode == SearchMode.RESULTS && search.submitted.isNotBlank() -> Results(search.submitted, player, nav)
        mood != null -> MoodPage(mood!!, player, nav) { mood = null }
        else -> Browse(submit) { mood = it }
    }
}

/** Lets other places (the right column's mood chips) open a mood on the search page. */
object SearchRequests {
    var mood by mutableStateOf<Mood?>(null)
}

@Composable
private fun Suggestions(query: String, submit: (String) -> Unit) {
    val c = LocalContext.current.container
    var list by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(query) {
        delay(220)
        list = runCatching { c.youtubeMusic.suggestions(query) }.getOrDefault(emptyList())
    }
    val history = c.store.state.collectAsStateWithLifecycle().value.searchHistory.filter { it.contains(query, ignoreCase = true) }.take(4)
    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 40.dp, vertical = 24.dp)) {
        item { SectionHead(tr("Saran", "Suggestions")) ; Spacer(Modifier.height(8.dp)) }
        items((history + list.filterNot { s -> history.any { it.equals(s, true) } }).distinct(), key = { it }) { s ->
            Row(
                Modifier.fillMaxWidth().hoverBg(RoundedCornerShape(12.dp)).clickable { submit(s) }.handCursor().padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, null, tint = Dk.Muted, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(14.dp))
                Text(s, fontSize = 15.sp, color = Sp.Text, modifier = Modifier.weight(1f))
            }
        }
        item { Text(tr("Tekan Enter untuk mencari \"$query\"", "Press Enter to search \"$query\""), color = Dk.Muted, fontSize = 13.sp,
            modifier = Modifier.padding(12.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Browse(submit: (String) -> Unit, openMood: (Mood) -> Unit) {
    val c = LocalContext.current.container
    val history = c.store.state.collectAsStateWithLifecycle().value.searchHistory
    val (home, _, _) = rememberRefreshableLoad("home", Lang.youtubeCode, false, fresh = { c.youtubeMusic.homeFeed(fresh = true) }) { c.youtubeMusic.homeFeed() }
    val moods = (home.value as? Load.Ok)?.data?.moods.orEmpty()
    // Cover photos for the tiles (like the phone's genre tiles): saved ones at once, then refreshed weekly.
    var art by remember { mutableStateOf(c.genreArt.cached()) }
    androidx.compose.runtime.LaunchedEffect(moods.map { it.title }) {
        val queries = GENRES.associate { it.key to it.query } + moods.associate { "mood:" + it.title to it.title + " playlist" }
        art = runCatching { c.genreArt.load(queries) }.getOrDefault(art)
    }
    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 28.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(36.dp)) {
        item(key = "recent") {
            Column {
                SectionHead(tr("Pencarian terakhir", "Recent searches"),
                    action = if (history.isNotEmpty()) tr("Hapus semua", "Clear all") else null, onAction = { c.store.clearSearches() })
                Spacer(Modifier.height(12.dp))
                if (history.isEmpty()) Text(tr("Lagu, artis, atau album yang kamu cari akan muncul di sini.",
                    "Songs, artists or albums you search for will show up here."), color = Dk.Muted, fontSize = 14.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    history.take(12).forEach { h ->
                        Row(
                            Modifier.height(36.dp).clip(RoundedCornerShape(12.dp)).background(Dk.Panel)
                                .border(1.dp, Dk.Line, RoundedCornerShape(12.dp)).clickable { submit(h) }.handCursor()
                                .padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(h, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text)
                            Spacer(Modifier.width(4.dp))
                            DkIconButton(Icons.Default.Close, tr("Hapus dari pencarian terakhir", "Remove from recent searches"),
                                { c.store.removeSearch(h) }, size = 24.dp, iconSize = 13.dp)
                        }
                    }
                }
            }
        }
        if (moods.isNotEmpty()) item(key = "moods") {
            Column {
                SectionHead(tr("Sesuai suasana", "Moods"))
                Spacer(Modifier.height(14.dp))
                FlowRow(maxItemsInEachRow = 4, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    moods.forEach { m ->
                        PhotoTile(m.title, art["mood:" + m.title], Sp.tintFor(m.title), Modifier.weight(1f)) { openMood(m) }
                    }
                }
            }
        }
        item(key = "genres") {
            Column {
                SectionHead("Genre")
                Spacer(Modifier.height(14.dp))
                FlowRow(maxItemsInEachRow = 4, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    GENRES.forEach { g ->
                        PhotoTile(g.label, art[g.key], Sp.tintFor(g.key), Modifier.weight(1f)) { submit(g.label) }
                    }
                }
            }
        }
    }
}

/** A mood: YouTube Music's own shelves for it. */
@Composable
private fun MoodPage(mood: Mood, player: PlayerController, nav: NavHostController, onBack: () -> Unit) {
    val c = LocalContext.current.container
    val (feed, retry) = rememberLoad("mood", mood.title) { c.youtubeMusic.homeFeed(mood.params) }
    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 24.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(32.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DkIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back"), onBack)
                Spacer(Modifier.width(8.dp))
                Text(mood.title, style = display(36.sp), color = Sp.Text)
            }
        }
        when (val r = feed.value) {
            Load.Loading -> item { LoadingBox() }
            is Load.Err -> item { ErrorBox(r.message, retry) }
            is Load.Ok -> items(r.data.sections, key = { it.title }) { s ->
                if (s.items.isNotEmpty()) CardRow(s.title, s.items, { nav.openCollection(it) })
                else if (s.tracks.isNotEmpty()) Column {
                    SectionHead(s.title)
                    s.tracks.take(8).forEachIndexed { i, t ->
                        TrackLine(t, i + 1, false, null, emptyList(), { player.play(s.tracks, i) }, showAlbum = true)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Results(query: String, player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val ui by player.ui.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    var kind by rememberSaveable { mutableIntStateOf(0) }
    val k = Kind.entries[kind]
    val (results, retry) = rememberLoad("search", query) { c.youtubeMusic.search(query) }
    val pagers: SearchPagers = viewModel { SearchPagers() }
    val api = k.api ?: SearchFilter.SONGS
    val pager = pagers.get("$query|${api.name}") { token -> c.youtubeMusic.searchPage(query, api, token) }
    val listState = rememberLazyListState()
    val open: (CollectionRef) -> Unit = { nav.openCollection(it) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(query, kind) { listState.scrollToItem(0) }
    val nearEnd by remember { derivedStateOf {
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
        info.totalItemsCount > 0 && last >= info.totalItemsCount - 5
    } }
    LaunchedEffect(pager, k) {
        snapshotFlow { nearEnd && !pager.loading && !pager.finished && pager.error == null && (k != Kind.ALL || (results.value as? Load.Ok)?.data?.isEmpty == false) }
            .collect { if (it) pager.loadMore() }
    }
    fun actions(t: Track) = trackActions(context, player, t, dl[t.id], onOpen = open)

    SmoothLazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 28.dp, bottom = 64.dp)) {
        item(key = "head") {
            Column {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("“$query”", style = display(34.sp), color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(12.dp))
                    Text(tr("dari YouTube Music", "from YouTube Music"), color = Dk.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Kind.entries.forEachIndexed { i, e ->
                        val on = i == kind
                        Column(Modifier.clickable { kind = i }.handCursor(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(e.label, color = if (on) Sp.Text else Dk.Muted, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 8.dp))
                            Box(Modifier.height(3.dp).width(24.dp).clip(RoundedCornerShape(2.dp)).background(if (on) Sp.Accent else Color.Transparent))
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Dk.Line))
                Spacer(Modifier.height(24.dp))
            }
        }

        if (k == Kind.ALL) {
            when (val r = results.value) {
                Load.Loading -> item { LoadingBox() }
                is Load.Err -> item { ErrorBox(r.message, retry) }
                is Load.Ok -> allResults(r.data, query, pager, ui.track?.id, dl, player, open, ::actions) { ref -> playCollection(context, player, ref, scope) }
            }
            return@SmoothLazyColumn
        }

        val data = pager.results
        when (k) {
            Kind.SONGS, Kind.VIDEOS -> {
                val list = if (k == Kind.SONGS) data.tracks else data.videos
                itemsIndexed(list, key = { _, t -> "t" + t.id }) { i, t ->
                    TrackLine(t, i + 1, ui.track?.id == t.id, dl[t.id], actions(t), { if (k == Kind.VIDEOS) player.play(list, i, asVideo = true) else player.play(listOf(t)) })
                }
            }
            else -> {
                val refs = when (k) { Kind.ARTISTS -> data.artists; Kind.ALBUMS -> data.albums; else -> data.playlists }
                items(refs.chunked(5), key = { it.first().id }) { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        row.forEach { ref -> RefCard(ref, { open(ref) }, Modifier.weight(1f)) }
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        pagerFooter(pager)
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.allResults(
    data: SearchResults, query: String, pager: SearchPager, playingId: String?,
    dl: Map<String, dev.spooteer.download.DlState>, player: PlayerController,
    open: (CollectionRef) -> Unit, actions: (Track) -> List<dev.spooteer.ui.components.TrackMenuAction>,
    playRef: (CollectionRef) -> Unit,
) {
    if (data.isEmpty) { item { ErrorBox(tr("Tidak ada hasil untuk \"$query\"", "No results for \"$query\"")) }; return }
    val top = data.artists.firstOrNull()
    if (top != null) item(key = "top") {
        Row(
            Modifier.fillMaxWidth().padding(bottom = 32.dp).clip(RoundedCornerShape(26.dp))
                .background(if (Sp.isDark) Brush.linearGradient(listOf(Color(0xFF16263C), Color(0xFF10192A), Color(0xFF0E131A)))
                else Brush.linearGradient(listOf(Color(0xFFD3E7FA), Color(0xFFEAF3FC))))
                .clickable { open(top) }.handCursor().padding(26.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(top.artworkUrl, 124.dp, shape = CircleShape)
            Spacer(Modifier.width(26.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Paling cocok · Artis", "Top result · Artist"), color = if (Sp.isDark) Color(0xFFA0E9FF) else Sp.AccentDark, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                Text(top.title, style = display(38.sp), color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (top.subtitle.isNotBlank()) Text(top.subtitle, color = Dk.Dim, fontSize = 13.sp, maxLines = 1)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DkButton(tr("Putar lagu populer", "Play top songs"), { playRef(top) }, icon = Icons.Default.PlayArrow, kind = BtnKind.PRIMARY)
                    DkButton(tr("Buka artis", "Open artist"), { open(top) })
                }
            }
        }
    }
    val songs = data.tracks.take(6)
    val albums = data.albums.take(5)
    if (songs.isNotEmpty() || albums.isNotEmpty()) item(key = "songs-albums") {
        FlowRow(maxItemsInEachRow = 2, horizontalArrangement = Arrangement.spacedBy(32.dp), modifier = Modifier.padding(bottom = 32.dp)) {
            if (songs.isNotEmpty()) Column(Modifier.weight(3f)) {
                SectionHead(tr("Lagu", "Songs"))
                Spacer(Modifier.height(6.dp))
                songs.forEachIndexed { i, t ->
                    TrackLine(t, null, playingId == t.id, dl[t.id], actions(t), { player.play(listOf(t)) }, showAlbum = false,
                        leading = {})
                }
            }
            if (albums.isNotEmpty()) Column(Modifier.weight(2f)) {
                SectionHead(tr("Album", "Albums"))
                Spacer(Modifier.height(6.dp))
                albums.forEach { a ->
                    Row(
                        Modifier.fillMaxWidth().hoverBg(RoundedCornerShape(14.dp)).clickable { open(a) }.handCursor().padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RefArt(a, 60.dp, radius = 14.dp)
                        Spacer(Modifier.width(14.dp))
                        Column {
                            Text(a.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.subtitle, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    val others = data.artists.drop(if (top != null) 1 else 0)
    if (others.isNotEmpty()) item(key = "artists") { Column(Modifier.padding(bottom = 32.dp)) { CardRow(tr("Artis", "Artists"), others, open, 150.dp) } }
    if (data.playlists.isNotEmpty()) item(key = "playlists") { Column(Modifier.padding(bottom = 32.dp)) { CardRow(tr("Playlist", "Playlists"), data.playlists, open) } }
    if (data.videos.isNotEmpty()) item(key = "videos") {
        Column(Modifier.padding(bottom = 32.dp)) {
            SectionHead(tr("Video", "Videos"))
            data.videos.take(4).forEachIndexed { i, v ->
                TrackLine(v, null, playingId == v.id, dl[v.id], actions(v), { player.play(data.videos, i, asVideo = true) }, showAlbum = false, leading = {})
            }
        }
    }
    val shown = songs.mapTo(HashSet()) { it.id }
    val more = pager.results.tracks.filterNot { it.id in shown }
    if (more.isNotEmpty()) {
        item(key = "more-title") { SectionHead(tr("Lagu lainnya", "More songs"), Modifier.padding(bottom = 6.dp)) }
        itemsIndexed(more, key = { _, t -> "m" + t.id }) { i, t ->
            TrackLine(t, i + 1, playingId == t.id, dl[t.id], actions(t), { player.play(listOf(t)) })
        }
    }
    pagerFooter(pager)
}

private fun LazyListScope.pagerFooter(p: SearchPager) {
    when {
        p.error != null -> item(key = "pager-error") { ErrorBox(p.error!!) { p.loadMore() } }
        !p.finished -> item(key = "pager-loading") {
            Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = Sp.Accent)
            }
        }
    }
}
