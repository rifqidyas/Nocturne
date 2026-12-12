package dev.spooteer.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import coil3.compose.AsyncImage
import dev.spooteer.R
import dev.spooteer.container
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.HomeSection
import dev.spooteer.data.model.Mood
import dev.spooteer.data.model.Track
import dev.spooteer.ui.components.CoverArt
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.width
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.Carousel
import dev.spooteer.ui.components.ChipRow
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.components.SectionTitle
import dev.spooteer.ui.components.ShortcutTile
import dev.spooteer.ui.components.VideoCarousel
import dev.spooteer.ui.components.pressScale
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.theme.Sp
import java.util.Calendar

val LikedRef: CollectionRef get() = CollectionRef("local:liked", CollectionType.LIKED.name, tr("Lagu yang Disukai", "Liked Songs"), "Playlist")
val DownloadsRef: CollectionRef get() = CollectionRef("local:downloads", CollectionType.DOWNLOADS.name, tr("Unduhan", "Downloads"), tr("Bisa diputar offline", "Plays offline"))

/** Leaves room for the floating mini player + tab bar. */
val BottomChromePadding = 202.dp

/**
 * Live height (px) of the floating mini player + tab bar, so buttons can sit just above
 * it (it grows when a song starts). Read it in a layout/draw lambda, not in composition.
 */
val LocalBottomChromeHeight = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<Int>> {
    androidx.compose.runtime.mutableIntStateOf(0)
}

/** Gradient used for "Lagu yang Disukai" everywhere (ocean palette). */
val LikedGradient = listOf(Color(0xFF2C5EAD), Color(0xFF00A9FF))

/** Gradient for "Unduhan" (deep ocean -> teal). */
val DownloadsGradient = listOf(Color(0xFF0D47A1), Color(0xFF16808C))

/** The first chip ("Untukmu" / "For you"): stored as "" so it survives a language switch. */
private const val FOR_YOU = ""

@Composable
fun HomeScreen(player: PlayerController, nav: NavHostController) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val ytm by c.ytmAccount.state.collectAsStateWithLifecycle()
    val signedIn = ytm as? dev.spooteer.data.ytmusic.YtmAccountState.SignedIn
    var mood by rememberSaveable { mutableStateOf(FOR_YOU) }
    // Reloads when the language changes (YouTube Music's shelves and moods are in that language).
    val (home, retry, refreshHome) = rememberRefreshableLoad(
        "home", Lang.youtubeCode, signedIn != null, fresh = { c.youtubeMusic.homeFeed(fresh = true) },
    ) { c.youtubeMusic.homeFeed() }
    // "Untukmu" from what you listen to (null until you've played/liked a few songs: YouTube Music's Home then).
    val (forYou, _, refreshForYou) = rememberRefreshableLoad(
        "for-you", Lang.youtubeCode, fresh = { c.recommender.forYou(Lang.youtubeCode, fresh = true) },
    ) { c.recommender.forYou(Lang.youtubeCode) }
    // Signed in to YouTube Music: your playlists there also appear under "Koleksimu".
    val accountBlock: suspend () -> List<CollectionRef> = {
        if (c.ytmAccount.isSignedIn) c.youtubeMusic.library().filter { it.kind == CollectionType.PLAYLIST } else emptyList()
    }
    val (accountPlaylists, _, refreshAccount) = rememberRefreshableLoad("home-account", signedIn != null, fresh = accountBlock, block = accountBlock)
    // Mood chips come from YouTube Music itself (Senang, Bersantai, Fokus, ...).
    val moods = (home.value as? Load.Ok)?.data?.moods.orEmpty()
    val chipKeys = listOf(FOR_YOU) + moods.map { it.title }
    val chipLabels = listOf(tr("Untukmu", "For you")) + moods.map { it.title }

    val name = signedIn?.name
    val photo = signedIn?.photoUrl
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Play a whole collection straight from Home (local lists instantly, others after loading).
    val playRef: (CollectionRef) -> Unit = { ref -> playCollection(context, player, ref, scope) }

    // Pull down to load a fresh Home (and your YouTube Music playlists).
    PullRefresh(onRefresh = {
        kotlinx.coroutines.coroutineScope {
            launch { refreshHome() }
            launch { refreshForYou() }
            launch { refreshAccount() }
        }
    }) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomChromePadding)) {
        item(key = "header") {
            Header(
                name = name, photo = photo,
                onAccount = { nav.navigate("settings") },
                onSearch = { nav.goToTab("search") },
                onLiked = { nav.openCollection(LikedRef) },
                onTogether = { nav.navigate("together") },
            )
        }
        item(key = "moods") {
            ChipRow(chipLabels, chipKeys.indexOf(mood).coerceAtLeast(0)) { mood = chipKeys[it] }
        }

        val selectedMood = moods.firstOrNull { it.title == mood }
        if (mood != FOR_YOU && selectedMood != null) {
            item(key = "mood-$mood") { MoodSections(selectedMood, player, nav) }
            return@LazyColumn
        }

        // ---- "Untukmu" -------------------------------------------------------
        val personal = (forYou.value as? Load.Ok)?.data
        val forYouLoading = forYou.value is Load.Loading
        val sections = personal?.sections ?: if (forYouLoading) emptyList() else (home.value as? Load.Ok)?.data?.sections.orEmpty()
        val hero = sections.firstOrNull { it.items.isNotEmpty() }
        if (hero != null) item(key = "hero") {
            SectionTitle(hero.title.ifBlank { tr("Pilihan untukmu", "Picked for you") }, Modifier.padding(top = 22.dp, bottom = 14.dp))
            FeaturedPager(hero.items.take(6), onOpen = { nav.openCollection(it) }, onPlay = playRef)
        }

        // Your lists (liked, downloads, imported & account playlists) as rows with a play button.
        val mine = buildList {
            add(LikedRef.copy(subtitle = "Playlist • " + tr("${local.liked.size} lagu", "${local.liked.size} songs")))
            if (local.downloaded.isNotEmpty()) add(DownloadsRef.copy(subtitle = tr("${local.downloaded.size} lagu • bisa diputar offline",
                "${local.downloaded.size} songs • play offline")))
            addAll(local.playlists.map { it.ref() })
            (accountPlaylists.value as? Load.Ok)?.data?.let { addAll(it) }
            addAll(local.saved)
        }.distinctBy { it.id }
        item(key = "mine-title") {
            Row(Modifier.fillMaxWidth().padding(start = Dim.ScreenPad, end = 8.dp, top = Dim.SectionGap, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Koleksimu", "Your library"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { nav.goToTab("library") }) { Text(tr("Lihat semua", "See all"), color = Sp.TextDim) }
            }
        }
        items(mine.take(5), key = { "mine-${it.id}" }) { ref ->
            CollectionPlayRow(ref, onOpen = { nav.openCollection(ref) }, onPlay = { playRef(ref) })
        }

        val songsRecent = local.recent.filterNot { it.video }.take(10)
        if (songsRecent.isNotEmpty()) item(key = "recent") {
            val refs = songsRecent.map { CollectionRef("recent:${it.id}", CollectionType.PLAYLIST.name, it.title, it.artistLine, it.artworkUrl) }
            Carousel(tr("Baru saja diputar", "Recently played"), refs) { ref ->
                player.play(songsRecent, songsRecent.indexOfFirst { "recent:${it.id}" == ref.id }.coerceAtLeast(0))
            }
        }
        (accountPlaylists.value as? Load.Ok)?.data?.takeIf { it.isNotEmpty() }?.let { lists ->
            item(key = "account") { Carousel(tr("Playlist YouTube Music kamu", "Your YouTube Music playlists"), lists) { nav.openCollection(it) } }
        }
        if (personal != null) items(personal.sections.filter { it !== hero }.distinctBy { it.title }, key = { "fy-${it.title}" }) { s -> HomeSectionView(s, player, nav) }
        else if (forYouLoading) item(key = "loading") { LoadingBox() }
        else when (val h = home.value) {
            Load.Loading -> item(key = "loading") { LoadingBox() }
            is Load.Err -> item(key = "error") { ErrorBox(h.message, retry) }
            is Load.Ok -> items(h.data.sections.filter { it !== hero }.distinctBy { it.title }, key = { it.title }) { s -> HomeSectionView(s, player, nav) }
        }
    }
    }
}

/** One Home row: quick-pick songs, a video carousel or a playlist/album carousel. */
@Composable
private fun HomeSectionView(s: HomeSection, player: PlayerController, nav: NavHostController) {
    when {
        s.tracks.isNotEmpty() -> QuickPicks(s.title, s.tracks, player)
        s.videos.isNotEmpty() -> VideoCarousel(s.title, s.videos) { i -> player.play(s.videos, i, asVideo = true) }
        else -> Carousel(s.title, s.items) { nav.openCollection(it) }
    }
}

/** "Pilihan cepat": songs in swipeable columns of 4, like YouTube Music. */
@Composable
private fun QuickPicks(title: String, tracks: List<Track>, player: PlayerController) {
    val marks = dev.spooteer.ui.components.LocalTrackMarks.current
    Column(Modifier.padding(top = Dim.SectionGap)) {
        SectionTitle(title)
        Spacer(Modifier.height(10.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Dim.ScreenPad - 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            items(tracks.chunked(4)) { column ->
                Column(Modifier.width(300.dp)) {
                    column.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .pressScale { player.play(tracks, tracks.indexOf(t)) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverArt(t.artworkUrl, 48.dp, shape = RoundedCornerShape(8.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (marks.inPlaylist(t)) {
                                        dev.spooteer.ui.components.InPlaylistBadge()
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(t.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            dev.spooteer.ui.components.LikeButton(t)
                        }
                    }
                }
            }
        }
    }
}

/** A mood chip: YouTube Music's Home filtered by that mood (its own sections). */
@Composable
private fun MoodSections(mood: Mood, player: PlayerController, nav: NavHostController) {
    val c = LocalContext.current.container
    val (feed, retry) = rememberLoad("mood", mood.title) { c.youtubeMusic.homeFeed(mood.params) }
    when (val r = feed.value) {
        Load.Loading -> LoadingBox()
        is Load.Err -> ErrorBox(r.message, retry)
        is Load.Ok -> Column { r.data.sections.forEach { HomeSectionView(it, player, nav) } }
    }
}

/**
 * Avatar on the left, round search / liked buttons on the right, then a big
 * greeting ("Hai, <name>"), like the reference design.
 */
@Composable
private fun Header(
    name: String?, photo: String?, onAccount: () -> Unit, onSearch: () -> Unit, onLiked: () -> Unit, onTogether: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = Dim.ScreenPad, end = Dim.ScreenPad, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(name, photo, onAccount)
            Spacer(Modifier.weight(1f))
            // "Dengar bersama" (blue while a session is on).
            // "Hubungkan ke perangkat" (laptop with Nocturne for Windows).
            LinkDevicesButton()
            Spacer(Modifier.width(10.dp))
            TogetherButton(onTogether)
            Spacer(Modifier.width(10.dp))
            RoundIconButton(Icons.Default.Search, tr("Cari", "Search"), onSearch)
            Spacer(Modifier.width(10.dp))
            RoundIconButton(Icons.Default.FavoriteBorder, tr("Lagu yang Disukai", "Liked Songs"), onLiked)
        }
        Spacer(Modifier.height(18.dp))
        val first = name?.trim()?.split(" ")?.firstOrNull()?.takeIf { it.isNotBlank() }
        if (first != null) {
            Text(greeting(), style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim)
            Text(tr("Hai, $first", "Hi, $first"), fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else {
            Text(greeting(), fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
        }
    }
}

@Composable
fun RoundIconButton(icon: ImageVector, description: String, onClick: () -> Unit, size: Dp = 44.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Sp.Card).pressScale(onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = Sp.Text, modifier = Modifier.size(size * 0.5f)) }
}

/** Soft palette colours for the featured cards (from the Nocturne palette, dark text on top). */
private val FeaturedColors = listOf(Color(0xFF89CFF3), Color(0xFFA0E9FF), Color(0xFFC4E2F5), Color(0xFF4BB8FA))
private val FeaturedText = Color(0xFF06223F)

/**
 * Featured cards: soft colour card, title + description, a round play button
 * and save, with the artwork on the right; the next card peeks in.
 */
@Composable
private fun FeaturedPager(items: List<CollectionRef>, onOpen: (CollectionRef) -> Unit, onPlay: (CollectionRef) -> Unit) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val pager = rememberPagerState { items.size }
    HorizontalPager(
        state = pager,
        contentPadding = PaddingValues(start = Dim.ScreenPad, end = 44.dp),
        pageSpacing = 12.dp,
        beyondViewportPageCount = 1,
    ) { page ->
        val ref = items[page]
        val bg = FeaturedColors[page % FeaturedColors.size]
        val saved = local.saved.any { it.id == ref.id }
        Box(Modifier.fillMaxWidth().height(186.dp).clip(RoundedCornerShape(28.dp)).background(bg).pressScale { onOpen(ref) }) {
            // Artwork on the right, fading into the card on its left edge.
            Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().aspectRatio(0.9f)) {
                AsyncImage(ref.artworkUrl, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 70.dp, bottomStart = 28.dp)))
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, 0.35f to bg.copy(alpha = 0f))))
            }
            Column(Modifier.fillMaxHeight().fillMaxWidth(0.62f).padding(start = 20.dp, top = 18.dp, bottom = 16.dp)) {
                Text(ref.title, color = FeaturedText, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(ref.subtitle, color = FeaturedText.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(50.dp).clip(CircleShape).background(FeaturedText).pressScale { onPlay(ref) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Default.PlayArrow, tr("Putar", "Play"), tint = Color.White, modifier = Modifier.size(28.dp)) }
                    Spacer(Modifier.width(6.dp))
                    IconButton(onClick = { c.store.toggleSaved(ref) }) {
                        Icon(if (saved) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (saved) tr("Tersimpan", "Saved") else tr("Simpan", "Save"),
                            tint = FeaturedText)
                    }
                }
            }
        }
    }
}

/** List row: artwork, title, "Playlist • 31 lagu", and a round play button (like "Top daily playlists"). */
@Composable
fun CollectionPlayRow(ref: CollectionRef, onOpen: () -> Unit, onPlay: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressScale(onOpen).padding(horizontal = Dim.ScreenPad, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (ref.kind) {
            CollectionType.LIKED -> GradientTile(LikedGradient, Icons.Default.Favorite)
            CollectionType.DOWNLOADS -> GradientTile(DownloadsGradient, Icons.Default.DownloadForOffline)
            else -> CoverArt(ref.artworkUrl, 56.dp, shape = if (ref.kind == CollectionType.ARTIST) CircleShape else RoundedCornerShape(14.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(ref.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            Text(ref.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Sp.Card).pressScale(onPlay),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.PlayArrow, tr("Putar ${ref.title}", "Play ${ref.title}"), tint = Sp.Text, modifier = Modifier.size(22.dp)) }
    }
}

@Composable
private fun GradientTile(colors: List<Color>, icon: ImageVector) {
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(colors)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(24.dp))
    }
}

/** Plays a collection: liked/downloads/imported lists instantly, others after loading their songs. */
fun playCollection(context: android.content.Context, player: PlayerController, ref: CollectionRef, scope: kotlinx.coroutines.CoroutineScope) {
    val c = context.container
    val s = c.store.state.value
    val local = when {
        ref.kind == CollectionType.LIKED -> s.liked
        ref.kind == CollectionType.DOWNLOADS -> downloadSectionsOf(s).flatMap { it.tracks }.distinctBy { it.id }
        ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST) -> s.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == ref.id }?.tracks
        else -> null
    }
    if (local != null) {
        if (local.isEmpty()) android.widget.Toast.makeText(context, tr("Belum ada lagu di sini", "No songs here yet"), android.widget.Toast.LENGTH_SHORT).show()
        else player.play(local)
        return
    }
    scope.launch {
        val tracks = runCatching { c.youtubeMusic.collection(ref).tracks }.getOrDefault(emptyList())
        if (tracks.isEmpty()) android.widget.Toast.makeText(context, tr("Tidak bisa memutar \"${ref.title}\"", "Can't play \"${ref.title}\""), android.widget.Toast.LENGTH_SHORT).show()
        else player.play(tracks)
    }
}

/** Switch to another bottom tab from inside a screen (same rules as tapping the tab bar). */
fun NavHostController.goToTab(route: String) = navigate(route) {
    popUpTo("home") { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
private fun Avatar(name: String?, photo: String?, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Sp.Accent).pressScale(onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            AsyncImage(photo, tr("Akun", "Account"), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else {
            Icon(painterResource(R.drawable.ic_wave_mark), tr("Pengaturan", "Settings"), tint = Sp.OnAccent, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
fun LikedArt(size: Dp = 58.dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
            .background(Brush.linearGradient(LikedGradient)),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.size(size / 2.6f)) }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 4..10 -> tr("Selamat pagi", "Good morning")
    in 11..14 -> tr("Selamat siang", "Good afternoon")
    in 15..17 -> tr("Selamat sore", "Good afternoon")
    else -> tr("Selamat malam", "Good evening")
}
