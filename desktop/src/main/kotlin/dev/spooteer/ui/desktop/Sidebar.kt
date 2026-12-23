package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.download.DlState
import dev.spooteer.i18n.tr
import dev.spooteer.ui.screens.LikedRef
import dev.spooteer.ui.screens.PlaylistNameDialog
import dev.spooteer.ui.theme.Sp

/**
 * The left column of the glass sheet: logo, search, then plain text links grouped as Menu,
 * Pustaka and your own playlists, with Settings at the bottom.
 */
@Composable
fun Sidebar(
    route: String?,
    currentId: String?,
    onHome: () -> Unit,
    onSearchFocus: () -> Unit,
    onSubmit: (String) -> Unit,
    onHistory: () -> Unit,
    onDownloads: () -> Unit,
    onTogether: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onShelf: (Shelf) -> Unit,
    onOpen: (CollectionRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    val inLibrary = route == "library"

    Column(modifier.fillMaxHeight().padding(top = 18.dp, bottom = 12.dp)) {
        Row(Modifier.padding(start = 20.dp, end = 16.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(dev.spooteer.R.drawable.ic_wave_mark), null, tint = Sp.Accent, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(9.dp))
            Text("Nocturne", style = display(19.sp), color = Sp.Text)
        }
        SearchField(LocalSearch.current, Modifier.fillMaxWidth().padding(horizontal = 14.dp), onFocus = onSearchFocus, onSubmit = onSubmit)

        Column(Modifier.weight(1f).fillMaxWidth().smoothVerticalScroll().padding(horizontal = 10.dp)) {
            SectionLabel(tr("Menu", "Menu"))
            NavRow(Icons.Default.Home, tr("Beranda", "Home"), route == "home", onHome)
            NavRow(Icons.Default.History, tr("Riwayat", "History"), route == "history", onHistory)
            NavRow(Icons.Default.FileDownload, tr("Unduhan", "Downloads"), route == "downloads", onDownloads) { DownloadProgress() }
            NavRow(Icons.Default.Groups, tr("Dengar bersama", "Listen together"), route == "together", onTogether) { TogetherMark() }
            NavRow(Icons.AutoMirrored.Filled.PlaylistAdd, tr("Impor Spotify", "Import Spotify"), route == "import", onImport)

            SectionLabel(tr("Pustaka", "Library"))
            NavRow(Icons.Outlined.FavoriteBorder, tr("Lagu disukai", "Liked songs"), currentId == LikedRef.id, { onOpen(LikedRef) }) {
                Text("${local.liked.size}", fontSize = 11.sp, color = Dk.Muted)
            }
            NavRow(Icons.AutoMirrored.Filled.QueueMusic, tr("Playlist", "Playlists"), inLibrary && LibraryFilter.shelf == Shelf.PLAYLIST, { onShelf(Shelf.PLAYLIST) })
            NavRow(Icons.Default.Album, tr("Album", "Albums"), inLibrary && LibraryFilter.shelf == Shelf.ALBUM, { onShelf(Shelf.ALBUM) })
            NavRow(Icons.Default.Mic, tr("Artis", "Artists"), inLibrary && LibraryFilter.shelf == Shelf.ARTIST, { onShelf(Shelf.ARTIST) })

            Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Playlist kamu", "Your playlists"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Dk.Muted, modifier = Modifier.weight(1f))
                DkIconButton(Icons.Default.Add, tr("Playlist baru", "New playlist"), { creating = true }, size = 26.dp, iconSize = 16.dp)
            }
            if (local.playlists.isEmpty()) Text(
                tr("Belum ada. Buat dengan tombol +.", "None yet. Make one with +."), fontSize = 12.sp, color = Dk.Muted,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
            local.playlists.forEach { p ->
                val ref = p.ref()
                val on = currentId == ref.id
                Row(
                    Modifier.fillMaxWidth().height(36.dp).hoverBg(RoundedCornerShape(10.dp), selected = if (on) Dk.Selected else null)
                        .clickable { onOpen(ref) }.handCursor().padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RefArt(ref, 22.dp, radius = 6.dp)
                    Spacer(Modifier.width(11.dp))
                    Text(ref.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (on) Sp.Text else Dk.Dim,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        Box(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(Dk.Edge))
        Box(Modifier.padding(horizontal = 10.dp)) {
            NavRow(Icons.Outlined.Settings, tr("Pengaturan", "Settings"), route == "settings" || route == "appearance" || route == "log", onSettings)
        }
    }

    if (creating) PlaylistNameDialog(
        title = tr("Playlist baru", "New playlist"), confirm = tr("Buat", "Create"), onDismiss = { creating = false },
    ) { name ->
        creating = false
        val id = c.store.createPlaylist(name)
        c.store.state.value.playlists.firstOrNull { it.id == id }?.let { onOpen(it.ref()) }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Dk.Muted, modifier = Modifier.padding(start = 10.dp, top = 18.dp, bottom = 4.dp))
}

@Composable
private fun NavRow(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().height(38.dp).hoverBg(RoundedCornerShape(10.dp), selected = if (selected) Dk.Selected else null)
            .clickable(onClick = onClick).handCursor().padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (selected) Sp.Accent else Dk.Dim, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 13.5.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Sp.Text else Dk.Dim, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.invoke()
    }
}

/** Next to "Dengar bersama" during a session: how many people listen. */
@Composable
private fun TogetherMark() {
    val state by LocalContext.current.container.together.state.collectAsStateWithLifecycle()
    val people = when (val s = state) {
        is dev.spooteer.data.together.TogetherState.Hosting -> s.listeners + 1
        is dev.spooteer.data.together.TogetherState.Listening -> s.people + 1
        else -> return
    }
    Text(tr("$people orang", if (people == 1) "1 person" else "$people people"), fontSize = 11.sp, color = Sp.Accent)
}

/** A small ring next to "Unduhan" while songs are downloading. */
@Composable
private fun DownloadProgress() {
    val c = LocalContext.current.container
    val states by c.downloads.states.collectAsStateWithLifecycle()
    val progress by c.downloads.progress.collectAsStateWithLifecycle()
    val active = states.filterValues { it == DlState.DOWNLOADING || it == DlState.QUEUED }.keys
    if (active.isEmpty()) return
    val f = active.map { progress[it] ?: 0f }.average().toFloat()
    CircularProgressIndicator(progress = { f.coerceIn(0.05f, 1f) }, modifier = Modifier.size(14.dp), strokeWidth = 2.dp,
        color = Sp.Accent, trackColor = Dk.Line)
}
