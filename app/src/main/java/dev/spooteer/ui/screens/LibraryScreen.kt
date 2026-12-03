package dev.spooteer.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.ytmusic.YtmAccountState
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.ChipRow
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.components.pressScale
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.theme.Sp

private enum class LibFilter { ALL, PLAYLIST, ALBUM, ARTIST, DOWNLOADED }

private fun LibFilter.label() = when (this) {
    LibFilter.ALL -> tr("Semua", "All")
    LibFilter.PLAYLIST -> "Playlist"
    LibFilter.ALBUM -> "Album"
    LibFilter.ARTIST -> tr("Artis", "Artists")
    LibFilter.DOWNLOADED -> tr("Diunduh", "Downloaded")
}

@Composable
fun LibraryScreen(nav: NavHostController) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val ytm by c.ytmAccount.state.collectAsStateWithLifecycle()
    val ytmSignedIn = ytm is YtmAccountState.SignedIn
    var creating by remember { mutableStateOf(false) }
    // Signed in to YouTube Music: your library there (playlists, albums, artists).
    val accountBlock: suspend () -> List<CollectionRef> = {
        if (c.ytmAccount.isSignedIn) c.youtubeMusic.library() else emptyList()
    }
    val (account, _, refreshAccount) = rememberRefreshableLoad("library-account", ytmSignedIn, fresh = accountBlock, block = accountBlock)
    val accountItems = (account.value as? Load.Ok)?.data.orEmpty()
    val all = (local.playlists.map { it.ref() } + accountItems + local.saved).distinctBy { it.id }
    val f = LibFilter.entries[filter]
    val shown = when (f) {
        LibFilter.ALL -> all
        LibFilter.PLAYLIST -> all.filter { it.kind == CollectionType.PLAYLIST }
        LibFilter.ALBUM -> all.filter { it.kind == CollectionType.ALBUM }
        LibFilter.ARTIST -> all.filter { it.kind == CollectionType.ARTIST }
        LibFilter.DOWNLOADED -> emptyList()
    }

    // The four fixed places, as big 2×2 tiles (only those that fit the chosen filter).
    val historyCount = local.playHistory.count { System.currentTimeMillis() - it.playedAt < dev.spooteer.data.local.LocalStore.HISTORY_KEEP_MS }
    val pinned = buildList {
        if (f == LibFilter.ALL || f == LibFilter.PLAYLIST) {
            add(PinnedTile("liked", tr("Lagu yang Disukai", "Liked Songs"), tr("${local.liked.size} lagu", "${local.liked.size} songs"),
                Icons.Default.Favorite, LikedGradient) { nav.openCollection(LikedRef) })
            if (ytmSignedIn) add(PinnedTile("ytm-liked", tr("Disukai di YouTube Music", "Liked on YouTube Music"), tr("Dari akun kamu", "From your account"),
                Icons.Default.SmartDisplay, listOf(Color(0xFFB3261E), Color(0xFFFF8A80))) {
                nav.openCollection(dev.spooteer.data.ytmusic.YtMusicProvider.LIKED_MUSIC)
            })
        }
        if (f == LibFilter.ALL) add(PinnedTile("history", tr("Riwayat pemutaran", "Listening history"), tr("$historyCount lagu • 2 hari", "$historyCount songs • 2 days"),
            Icons.Default.History, listOf(Color(0xFF6499E9), Color(0xFF9EDDFF))) { nav.navigate("history") })
        if (f == LibFilter.ALL || f == LibFilter.DOWNLOADED) add(PinnedTile("downloads", tr("Unduhan", "Downloads"), tr("${local.downloaded.size} lagu • offline", "${local.downloaded.size} songs • offline"),
            Icons.Default.DownloadForOffline, DownloadsGradient) { nav.openCollection(DownloadsRef) })
    }

    Box(Modifier.fillMaxSize()) {
    // Pull down to reload your YouTube Music library (local playlists are always up to date;
    // the short pause makes the gesture feel acknowledged even without an account).
    PullRefresh(onRefresh = { refreshAccount(); kotlinx.coroutines.delay(400) }) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Dim.ScreenPad, end = Dim.ScreenPad, bottom = BottomChromePadding + 72.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(tr("Koleksi", "Library"), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                    RoundIconButton(Icons.Outlined.Settings, tr("Pengaturan", "Settings"), { nav.navigate("settings") })
                }
                Spacer(Modifier.height(12.dp))
                // Chips scroll edge to edge, past the grid's side padding.
                Box(Modifier.layout { m, cs ->
                    val pad = Dim.ScreenPad.roundToPx()
                    val p = m.measure(cs.copy(maxWidth = cs.maxWidth + pad * 2, minWidth = 0))
                    layout(cs.maxWidth, p.height) { p.place(-pad, 0) }
                }) { ChipRow(LibFilter.entries.map { it.label() }, filter) { filter = it } }
            }
        }
        items(pinned, key = { it.key }, contentType = { "pinned" }) { t -> PinnedTileView(t) }
        if (shown.isNotEmpty() && pinned.isNotEmpty()) item(key = "saved-title", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                tr("Playlist & simpanan", "Playlists & saved"), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
        items(shown, key = { it.id }, contentType = { "saved" }) { ref -> LibraryCard(ref) { nav.openCollection(ref) } }
        if (shown.isEmpty() && f != LibFilter.DOWNLOADED) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
            Text(
                tr(
                    "Belum ada playlist di sini. Buat playlist dengan tombol +, simpan album/playlist, atau login akun YouTube Music di Pengaturan.",
                    "No playlists here yet. Create one with +, save albums/playlists, or sign in to YouTube Music in Settings.",
                ),
                color = Sp.TextDim, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
    }
    }
        // New playlist (no account needed): round blue button, bottom right, just above the
        // mini player / tab bar (follows it up when a song starts playing).
        NewPlaylistButton(
            lite = c.isLiteMode(local.settings),
            onClick = { creating = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp),
        )
    }

    if (creating) PlaylistNameDialog(
        title = tr("Playlist baru", "New playlist"),
        confirm = tr("Buat", "Create"),
        onDismiss = { creating = false },
    ) { name ->
        creating = false
        val id = c.store.createPlaylist(name)
        c.store.state.value.playlists.firstOrNull { it.id == id }?.let { nav.openCollection(it.ref()) }
    }
}

@Composable
private fun NewPlaylistButton(lite: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val chrome = LocalBottomChromeHeight.current
    // Pops in once with a soft spring when Koleksi opens (GPU-only: scale + fade).
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = 380f)) }
    Box(
        modifier
            .offset { IntOffset(0, -chrome.value - 4.dp.roundToPx()) }
            .graphicsLayer {
                val s = 0.6f + 0.4f * appear.value
                scaleX = s; scaleY = s; alpha = appear.value.coerceIn(0f, 1f)
            }
            .shadow(if (lite) 0.dp else 8.dp, CircleShape, ambientColor = Sp.AccentDark, spotColor = Sp.AccentDark)
            .size(58.dp)
            .background(Brush.linearGradient(listOf(Sp.Accent, Sp.AccentDark)), CircleShape)
            .pressScale(onClick)
            .semantics { role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Add, tr("Buat playlist", "New playlist"), tint = Color.White, modifier = Modifier.size(30.dp))
    }
}

/** Asks for a playlist name (create / rename). */
@Composable
fun PlaylistNameDialog(title: String, confirm: String, initial: String = "", onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                label = { Text(tr("Nama playlist", "Playlist name")) },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sp.Accent, focusedLabelColor = Sp.Accent, cursorColor = Sp.Accent),
                modifier = Modifier.textEntry(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank()) Toast.makeText(context, tr("Isi nama playlist dulu", "Enter a playlist name first"), Toast.LENGTH_SHORT).show()
                else onDone(name)
            }) { Text(confirm, color = Sp.Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

private class PinnedTile(val key: String, val title: String, val subtitle: String, val icon: ImageVector, val colors: List<Color>, val onClick: () -> Unit)

/** Big square tile (Liked, YouTube Music likes, history, downloads). */
@Composable
private fun PinnedTileView(t: PinnedTile) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f).pressScale(t.onClick).clip(shape)
            .background(Brush.linearGradient(t.colors), shape),
    ) {
        // Large faded icon in the corner as decoration; a small solid one up top.
        Icon(
            t.icon, null, tint = Color.White.copy(alpha = 0.16f),
            modifier = Modifier.align(Alignment.BottomEnd).offset(x = 18.dp, y = 18.dp).size(112.dp),
        )
        Box(
            Modifier.padding(14.dp).size(42.dp).background(Color.White.copy(alpha = 0.22f), CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(t.icon, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
        Column(Modifier.align(Alignment.BottomStart).padding(14.dp)) {
            Text(t.title, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(t.subtitle, color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Playlist / album / artist as a short rectangle, two per row; long names glide sideways. */
@Composable
private fun LibraryCard(ref: CollectionRef, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().height(64.dp).pressScale(onClick).clip(shape).background(Sp.Card, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ref.kind == CollectionType.ARTIST) {
            Spacer(Modifier.width(6.dp))
            CoverArt(ref.artworkUrl, 52.dp, shape = CircleShape)
        } else {
            CoverArt(ref.artworkUrl, 64.dp, shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(
                ref.title, maxLines = 1, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                // Only moves when the name doesn't fit; drawn with a layer, so it doesn't relayout.
                modifier = Modifier.basicMarquee(
                    iterations = Int.MAX_VALUE, initialDelayMillis = 1500, repeatDelayMillis = 2000, velocity = 28.dp,
                ),
            )
            Text(
                ref.subtitle, maxLines = 1, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.basicMarquee(
                    iterations = Int.MAX_VALUE, initialDelayMillis = 2500, repeatDelayMillis = 2500, velocity = 24.dp,
                ),
            )
        }
    }
}
