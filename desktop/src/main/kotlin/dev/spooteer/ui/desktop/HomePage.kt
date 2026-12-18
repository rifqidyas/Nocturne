package dev.spooteer.ui.desktop

import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.Icon
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.produceState
import dev.spooteer.ui.screens.trackActions
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.HomeSection
import dev.spooteer.download.DlState
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.DownloadsRef
import dev.spooteer.ui.screens.LikedRef
import dev.spooteer.ui.screens.Load
import dev.spooteer.ui.screens.openArtistOf
import dev.spooteer.ui.screens.playCollection
import dev.spooteer.ui.screens.rememberRefreshableLoad
import dev.spooteer.ui.theme.Sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomePage(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val (home, retry, _) = rememberRefreshableLoad(
        "home", Lang.youtubeCode, false, fresh = { c.youtubeMusic.homeFeed(fresh = true) },
    ) { c.youtubeMusic.homeFeed() }
    val (forYou, refreshForYou) = dev.spooteer.ui.screens.rememberForYou()
    val account by c.account.state.collectAsStateWithLifecycle()
    var refreshing by remember { mutableStateOf(false) }
    val open: (CollectionRef) -> Unit = { nav.openCollection(it) }
    val play: (CollectionRef) -> Unit = { playCollection(context, player, it, scope) }

    val personal = (forYou.value as? Load.Ok)?.data
    val forYouLoading = forYou.value is Load.Loading
    val sections: List<HomeSection> = personal?.sections ?: if (forYouLoading) emptyList() else (home.value as? Load.Ok)?.data?.sections.orEmpty()
    val hero = sections.firstOrNull { it.items.isNotEmpty() }

    val mine = buildList {
        add(LikedRef.copy(subtitle = tr("${local.liked.size} lagu", "${local.liked.size} songs")))
        if (local.downloaded.isNotEmpty()) add(DownloadsRef.copy(subtitle = tr("${local.downloaded.size} lagu", "${local.downloaded.size} songs")))
        addAll(local.playlists.map { it.ref() })
        addAll(local.saved)
    }.distinctBy { it.id }

    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 24.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(40.dp)) {
        // The artist you play most, big (or a greeting before you've played anything).
        val topArtist = local.plays.values.groupBy { it.track.artists.firstOrNull().orEmpty() }
            .filterKeys { it.isNotBlank() }.maxByOrNull { (_, stats) -> stats.sumOf { it.count } }
        item(key = "hero") {
            if (topArtist != null) ArtistHero(
                topArtist.key, topArtist.value.sumOf { it.count },
                topArtist.value.sortedByDescending { it.count }.map { it.track }, player, open,
            ) else Hero(dev.spooteer.data.local.Taste.recentSongs(local), local.liked, player)
        }

        val topTracks = local.plays.values.sortedByDescending { it.count }.map { it.track }.filterNot { it.video }.take(5)
        if (topTracks.isNotEmpty()) item(key = "top-tracks") {
            Column {
                SectionHead(tr("Lagu teratasmu", "Your top songs"), subtitle = tr("Yang paling sering kamu putar", "What you play the most"))
                Spacer(Modifier.height(8.dp))
                topTracks.forEachIndexed { i, t ->
                    TrackLine(
                        t, i + 1, ui.track?.id == t.id, dl[t.id],
                        actions = trackActions(context, player, t, dl[t.id], onOpen = open),
                        onClick = { player.play(topTracks, i) },
                    )
                }
            }
        }

        if (hero != null) item(key = "mixes") {
            Column {
                SectionHead(hero.title.ifBlank { tr("Racikan untukmu", "Made for you") },
                    subtitle = if (account is dev.spooteer.data.account.AccountState.SignedIn) tr("Dari yang kamu dengar di semua perangkatmu", "From what you listen to on all your devices")
                    else tr("Dari kebiasaan dengarmu", "From what you listen to"),
                    action = if (personal == null) null else if (refreshing) tr("Memuat…", "Loading…") else tr("Segarkan", "Refresh"),
                    onAction = { if (!refreshing) scope.launch { refreshing = true; try { refreshForYou() } finally { refreshing = false } } })
                Spacer(Modifier.height(14.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(hero.items.distinctBy { it.id }.take(10), key = { it.id }) { ref -> TallCard(ref, { open(ref) }) }
                }
            }
        }

        val history = local.playHistory.take(6)
        if (history.isNotEmpty()) item(key = "recent") {
            Column {
                Column(Modifier.fillMaxWidth()) {
                    SectionHead(tr("Baru saja kamu dengar", "Recently played"), action = tr("Riwayat", "History"),
                        onAction = { nav.navigate("history") { launchSingleTop = true } })
                    Spacer(Modifier.height(8.dp))
                    val time = SimpleDateFormat("HH.mm", Locale.getDefault())
                    history.forEach { e ->
                        Row(
                            Modifier.fillMaxWidth().hoverBg(RoundedCornerShape(14.dp)).clickable {
                                val tracks = history.map { it.track }.distinctBy { it.id }
                                player.play(tracks, tracks.indexOfFirst { it.id == e.track.id }.coerceAtLeast(0))
                            }.handCursor().padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(time.format(Date(e.playedAt)), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Dk.Muted, modifier = Modifier.width(48.dp))
                            CoverArt(e.track.artworkUrl, 44.dp, shape = RoundedCornerShape(12.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(e.track.artistLine, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OfflineDot(dl[e.track.id])
                        }
                    }
                }
            }
        }

        item(key = "mine") {
            Column {
                SectionHead(tr("Playlist kamu", "Your playlists"), action = tr("Buka pustaka", "Open library"),
                    onAction = { nav.navigate("library") { launchSingleTop = true } })
                Spacer(Modifier.height(12.dp))
                FlowRow(maxItemsInEachRow = 3, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    mine.take(6).forEach { ref ->
                        val tracks = when {
                            ref.kind == CollectionType.LIKED -> local.liked
                            ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST) -> local.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == ref.id }?.tracks
                            else -> null
                        }
                        val offline = tracks?.takeIf { it.isNotEmpty() }?.let { t -> t.count { dl[it.id] == DlState.DONE }.toFloat() / t.size }
                        RefRow(ref, { open(ref) }, progress = offline, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        // The rest of the feed (YouTube Music shelves / recommendations).
        val rest = sections.filter { it !== hero }.distinctBy { it.title }
        if (rest.isEmpty()) {
            when (val h = home.value) {
                Load.Loading -> item(key = "loading") { LoadingBox() }
                is Load.Err -> if (personal == null) item(key = "error") { ErrorBox(h.message, retry) }
                else -> Unit
            }
        }
        items(rest, key = { "sec-" + it.title }) { s ->
            when {
                s.tracks.isNotEmpty() -> QuickPicks(s, player)
                s.items.isNotEmpty() -> CardRow(s.title, s.items, open)
                s.videos.isNotEmpty() -> VideoRow(s, player)
            }
        }
    }
}

/**
 * Your most played artist across the top of Home: their photo on the right, name, how often you
 * played them, play your songs by them, save, open. On a deep navy card (the same in both themes).
 */
@Composable
private fun ArtistHero(name: String, plays: Int, tracks: List<dev.spooteer.data.model.Track>, player: PlayerController, onOpen: (CollectionRef) -> Unit) {
    val c = LocalContext.current.container
    val first = tracks.first()
    val artist by produceState<CollectionRef?>(null, name) {
        value = runCatching { c.youtubeMusic.findArtist(first, c.videoIdOf(first)) }.getOrNull()
    }
    val a = artist
    val saved = a != null && c.store.state.collectAsStateWithLifecycle().value.saved.any { it.id == a.id }
    val shape = RoundedCornerShape(16.dp)
    val ink = Sp.shade(0xFF0B1626)
    Box(
        Modifier.fillMaxWidth().height(240.dp).clip(shape)
            .background(Brush.linearGradient(listOf(Sp.shade(0xFF173E73), Sp.shade(0xFF0E2443), ink))),
    ) {
        coil3.compose.AsyncImage(
            a?.artworkUrl ?: first.artworkUrl, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.58f),
        )
        // The photo fades into the ink behind the text, so the text always reads.
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0.38f to ink, 0.8f to ink.copy(alpha = 0f))))
        Column(Modifier.align(Alignment.BottomStart).padding(28.dp)) {
            Text(tr("Paling sering kamu putar", "Your most played"), color = Sp.shade(0xFFA0E9FF), fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(name, style = display(40.sp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val listeners = a?.subtitle?.removePrefix("Artist • ")?.removePrefix("Artis • ")?.takeIf { it.isNotBlank() }
            Text(listOfNotNull(tr("$plays kali diputar", "$plays plays"), listeners).joinToString(" · "),
                color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Dk.Primary).clickable { player.play(tracks, 0) }.handCursor(),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.PlayArrow, tr("Putar lagu $name", "Play songs by $name"), tint = Dk.OnPrimary, modifier = Modifier.size(24.dp)) }
                if (a != null) {
                    HeroPill(if (saved) tr("Tersimpan", "Saved") else tr("Simpan", "Save")) { c.store.toggleSaved(a) }
                    HeroPill(tr("Buka artis", "Open artist")) { onOpen(a) }
                }
            }
        }
    }
}

@Composable
private fun HeroPill(text: String, onClick: () -> Unit) {
    Text(
        text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.clip(RoundedCornerShape(10.dp))
            .border(1.dp, Color.White.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick).handCursor().padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/**
 * Top of Home before you've played much: the song you played last, with its cover (the one rich
 * thing on the page), to pick up where you left off. Nothing played yet: where to start.
 */
@Composable
private fun Hero(recent: List<dev.spooteer.data.model.Track>, liked: List<dev.spooteer.data.model.Track>, player: PlayerController) {
    val last = recent.firstOrNull()
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.linearGradient(listOf(Sp.Accent.copy(alpha = if (Sp.isDark) 0.18f else 0.14f), Dk.Panel)))
            .border(1.dp, Dk.Edge, shape).padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (last != null) {
            CoverArt(last.artworkUrl, 148.dp, shape = RoundedCornerShape(12.dp))
            Spacer(Modifier.width(28.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(if (last != null) tr("Terakhir kamu putar", "Last played") else tr("Belum ada lagu yang diputar", "Nothing played yet"),
                color = Dk.Muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                last?.title ?: tr("Cari lagu lewat kolom Cari, atau impor playlist Spotify-mu", "Search for a song, or import your Spotify playlist"),
                style = display(if (last != null) 34.sp else 26.sp), color = Sp.Text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (last != null) Text(last.artistLine, color = Dk.Dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp))
            if (recent.isNotEmpty() || liked.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (recent.isNotEmpty()) DkButton(tr("Lanjutkan", "Continue"), { player.play(recent, 0) }, icon = Icons.Default.PlayArrow,
                        kind = BtnKind.PRIMARY, height = 40.dp)
                    if (liked.isNotEmpty()) DkButton(tr("Acak lagu disukai", "Shuffle liked songs"),
                        { player.play(liked, liked.indices.random(), shuffle = true) }, icon = Icons.Default.Shuffle, height = 40.dp)
                }
            }
        }
    }
}

/** Songs shelf: a few columns of rows, like a compact table. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickPicks(s: HomeSection, player: PlayerController) {
    Column {
        SectionHead(s.title)
        Spacer(Modifier.height(8.dp))
        val tracks = s.tracks.take(12)
        FlowRow(maxItemsInEachRow = 3, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tracks.forEachIndexed { i, t ->
                Row(
                    Modifier.weight(1f).hoverBg(RoundedCornerShape(12.dp)).clickable { player.play(tracks, i) }.handCursor().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(t.artworkUrl, 44.dp, shape = RoundedCornerShape(12.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(t.artistLine, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoRow(s: HomeSection, player: PlayerController) {
    Column {
        SectionHead(s.title)
        Spacer(Modifier.height(8.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(s.videos.size) { i ->
                val v = s.videos[i]
                Column(Modifier.width(240.dp).hoverBg(RoundedCornerShape(18.dp)).clickable { player.play(s.videos, i, asVideo = true) }.handCursor().padding(10.dp)) {
                    Box(Modifier.fillMaxWidth().height(124.dp).clip(RoundedCornerShape(14.dp)).background(Dk.Soft)) {
                        if (v.artworkUrl != null) coil3.compose.AsyncImage(v.artworkUrl, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.fillMaxSize())
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(v.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(v.artistLine, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
