package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.spooteer.download.DlState
import dev.spooteer.i18n.tr
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.DownloadsRef
import dev.spooteer.ui.screens.LikedRef
import dev.spooteer.ui.screens.PlaylistNameDialog
import dev.spooteer.ui.theme.Sp

enum class Shelf(val id: String, val en: String, private val color: Long) {
    ALL("Semua", "All", 0xFFF2F6FB), PLAYLIST("Playlist", "Playlists", 0xFF4BB8FA),
    ALBUM("Album", "Albums", 0xFFC98A2E), ARTIST("Artis", "Artists", 0xFF5BE3A1),
    OFFLINE("Tersedia offline", "Available offline", 0xFFA0E9FF);
    val label get() = tr(id, en)
    val dot: Color @Composable @ReadOnlyComposable get() = Sp.shade(color)
}

/** Which shelf the library shows; the sidebar's Pustaka links set it. */
object LibraryFilter {
    var shelf by mutableStateOf(Shelf.ALL)
}

/** Library: filter chips on top, your lists as a grid or a list. */
@Composable
fun LibraryPage(nav: NavHostController) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    var shelf by LibraryFilter::shelf
    var grid by rememberSaveable { mutableStateOf(true) }
    val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    var creating by remember { mutableStateOf(false) }

    fun tracksOf(ref: CollectionRef) = when {
        ref.kind == CollectionType.LIKED -> local.liked
        ref.kind == CollectionType.DOWNLOADS -> local.downloaded.values.toList()
        ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST) -> local.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == ref.id }?.tracks.orEmpty()
        else -> emptyList()
    }
    fun offlineCount(ref: CollectionRef) = if (ref.kind == CollectionType.DOWNLOADS) local.downloaded.size
    else tracksOf(ref).count { dl[it.id] == DlState.DONE }

    val all = buildList {
        add(LikedRef.copy(subtitle = tr("${local.liked.size} lagu", "${local.liked.size} songs")))
        if (local.downloaded.isNotEmpty()) add(DownloadsRef.copy(subtitle = tr("${local.downloaded.size} lagu", "${local.downloaded.size} songs")))
        addAll(local.playlists.map { it.ref() })
        addAll(local.saved)
    }.distinctBy { it.id }
    val shown = when (shelf) {
        Shelf.ALL -> all
        Shelf.PLAYLIST -> all.filter { it.kind == CollectionType.PLAYLIST || it.kind == CollectionType.LIKED }
        Shelf.ALBUM -> all.filter { it.kind == CollectionType.ALBUM }
        Shelf.ARTIST -> all.filter { it.kind == CollectionType.ARTIST }
        Shelf.OFFLINE -> all.filter { offlineCount(it) > 0 }
    }
    fun count(s: Shelf) = when (s) {
        Shelf.ALL -> all.size
        Shelf.PLAYLIST -> all.count { it.kind == CollectionType.PLAYLIST || it.kind == CollectionType.LIKED }
        Shelf.ALBUM -> all.count { it.kind == CollectionType.ALBUM }
        Shelf.ARTIST -> all.count { it.kind == CollectionType.ARTIST }
        Shelf.OFFLINE -> all.count { offlineCount(it) > 0 }
    }

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = 28.dp, end = 28.dp, top = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Pustaka", "Library"), style = display(30.sp), color = Sp.Text, modifier = Modifier.weight(1f))
                DkButton(tr("Impor dari Spotify", "Import from Spotify"), { nav.navigate("import") { launchSingleTop = true } },
                    icon = Icons.AutoMirrored.Filled.PlaylistAdd)
                Spacer(Modifier.width(8.dp))
                DkButton(tr("Playlist baru", "New playlist"), { creating = true }, icon = Icons.Default.Add, kind = BtnKind.PRIMARY)
            }
            Spacer(Modifier.height(14.dp))
            // Filters as chips, each with its count.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Shelf.entries.forEach { s ->
                    val on = s == shelf
                    Row(
                        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(if (on) Sp.Accent else Dk.Soft)
                            .clickable { shelf = s }.handCursor().padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (s != Shelf.ALL) { Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) Dk.OnPrimary else s.dot)); Spacer(Modifier.width(7.dp)) }
                        Text(s.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Dk.OnPrimary else Sp.Text)
                        Spacer(Modifier.width(6.dp))
                        Text("${count(s)}", fontSize = 12.sp, color = if (on) Dk.OnPrimary.copy(alpha = 0.7f) else Dk.Muted)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("${shown.size} item", if (shown.size == 1) "1 item" else "${shown.size} items"), color = Dk.Dim, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Dk.Panel).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    DkIconButton(Icons.Default.GridView, tr("Petak", "Grid"), { grid = true }, tint = if (grid) Sp.Text else Dk.Muted, selected = grid, size = 32.dp, iconSize = 17.dp)
                    DkIconButton(Icons.AutoMirrored.Filled.ViewList, tr("Daftar", "List"), { grid = false }, tint = if (!grid) Sp.Text else Dk.Muted, selected = !grid, size = 32.dp, iconSize = 18.dp)
                }
            }
            Spacer(Modifier.height(16.dp))
            if (shown.isEmpty()) {
                Text(tr("Belum ada yang tersimpan di sini. Buat playlist, simpan album dari pencarian, atau impor playlist Spotify.",
                    "Nothing here yet. Create a playlist, save albums from search, or import a Spotify playlist."),
                    color = Dk.Muted, fontSize = 14.sp)
            } else if (grid) LazyVerticalGrid(
                GridCells.Adaptive(176.dp), Modifier.fillMaxSize().smoothWheel(gridState), state = gridState,
                contentPadding = PaddingValues(bottom = 48.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(shown, key = { it.id }) { ref ->
                    val off = offlineCount(ref)
                    RefCard(ref, { nav.openCollection(ref) }, badge = if (off > 0 && ref.kind != CollectionType.DOWNLOADS) "Offline" else null)
                }
            } else SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 48.dp)) {
                items(shown, key = { it.id }) { ref ->
                    val off = offlineCount(ref)
                    Row(
                        Modifier.fillMaxWidth().hoverBg(RoundedCornerShape(14.dp)).clickable { nav.openCollection(ref) }.handCursor().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RefArt(ref, 52.dp, radius = 14.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(2f)) {
                            Text(ref.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(ref.subtitle, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(if (off > 0) tr("$off offline", "$off offline") else "", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Sp.Accent)
                    }
                }
            }
        }
    }

    if (creating) PlaylistNameDialog(
        title = tr("Playlist baru", "New playlist"), confirm = tr("Buat", "Create"), onDismiss = { creating = false },
    ) { name ->
        creating = false
        val id = c.store.createPlaylist(name)
        c.store.state.value.playlists.firstOrNull { it.id == id }?.let { nav.openCollection(it.ref()) }
    }
}
