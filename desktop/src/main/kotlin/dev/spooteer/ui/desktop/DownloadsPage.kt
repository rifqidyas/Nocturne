package dev.spooteer.ui.desktop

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.download.DlState
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.TrackPlace
import dev.spooteer.ui.screens.downloadSectionsOf
import dev.spooteer.ui.screens.trackActions
import dev.spooteer.ui.theme.Sp

/** Songs saved on this PC: storage, what's downloading, and each playlist's downloads. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloadsPage(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val progress by c.downloads.progress.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()
    val sections = remember(local.downloaded, local.downloadGroups, local.playlists, local.liked) { downloadSectionsOf(local) }
    val all = sections.flatMap { it.tracks }.distinctBy { it.id }
    val active = local.downloaded.values.filter { dl[it.id] == DlState.DOWNLOADING || dl[it.id] == DlState.QUEUED }
    val used = remember(dl) { c.downloads.usedBytes() }
    val open = remember { mutableStateMapOf<String, Boolean>() }
    var confirmDelete by remember { mutableStateOf(false) }

    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 32.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "head") {
            PageTitle(tr("Unduhan", "Downloads"), tr("Lagu yang tersimpan di laptop ini, bisa diputar tanpa internet.",
                "Songs saved on this PC, playable without internet."), Modifier.padding(bottom = 12.dp)) {
                if (all.isNotEmpty()) DkButton(tr("Putar semua", "Play all"), { player.play(all) }, icon = Icons.Default.PlayArrow, kind = BtnKind.PRIMARY)
                DkButton(tr("Buka folder", "Open folder"), {
                    runCatching { java.awt.Desktop.getDesktop().open(c.audioFiles.offlineDir.apply { mkdirs() }) }
                }, icon = Icons.Default.FolderOpen)
            }
        }
        item(key = "panels") {
            FlowRow(maxItemsInEachRow = 2, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Dk.Panel).padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Penyimpanan", "Storage"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(formatSize(used), style = display(34.sp), color = Sp.Text)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("· ${local.downloaded.size} lagu", "· ${local.downloaded.size} songs"), color = Dk.Dim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
                    }
                    Text(tr("Disimpan di folder data Nocturne di laptop ini.", "Kept in Nocturne's data folder on this PC."), color = Dk.Muted, fontSize = 12.sp)
                    if (local.downloaded.isNotEmpty()) DkButton(tr("Hapus semua unduhan", "Delete all downloads"), { confirmDelete = true }, kind = BtnKind.DANGER, height = 34.dp)
                }
                Column(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(Dk.Panel).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Text(tr("Sedang diunduh", "Downloading"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, modifier = Modifier.weight(1f))
                        Text(tr("${active.size} lagu · maks. 4 sekaligus", "${active.size} songs · 4 at a time"), fontSize = 12.sp, color = Dk.Muted)
                    }
                    if (active.isEmpty()) Text(tr("Tidak ada unduhan yang berjalan.", "Nothing downloading right now."), color = Dk.Muted, fontSize = 13.sp)
                    active.take(5).forEach { t ->
                        val p = (progress[t.id] ?: 0f).let { if (it > 1f) it / 100f else it }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CoverArt(t.artworkUrl, 40.dp, shape = RoundedCornerShape(12.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row {
                                    Text(t.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Text(if (dl[t.id] == DlState.QUEUED) tr("antre", "queued") else "${(p * 100).toInt()}%", fontSize = 12.sp, color = Sp.Accent, fontWeight = FontWeight.SemiBold)
                                }
                                ThinBar(p, Modifier.fillMaxWidth())
                            }
                            DkIconButton(Icons.Default.Close, tr("Batalkan unduhan", "Cancel download"), { c.downloads.remove(t.id) }, size = 28.dp, iconSize = 14.dp)
                        }
                    }
                    if (active.size > 5) Text(tr("+${active.size - 5} lagu lagi", "+${active.size - 5} more"), fontSize = 12.sp, color = Dk.Muted)
                }
            }
        }
        if (sections.isNotEmpty()) item(key = "per-title") {
            Text(tr("Per playlist", "By playlist"), style = display(22.sp), color = Sp.Text, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
        }
        items(sections, key = { it.id }) { sec ->
            val isOpen = open[sec.id] ?: (sections.firstOrNull()?.id == sec.id)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Dk.Panel)) {
                Row(
                    Modifier.fillMaxWidth().clickable { open[sec.id] = !isOpen }.handCursor().padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverArt(sec.tracks.firstOrNull()?.artworkUrl, 52.dp, shape = RoundedCornerShape(16.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(sec.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(tr("${sec.tracks.size} lagu", "${sec.tracks.size} songs"), fontSize = 12.sp, color = Dk.Muted)
                    }
                    Icon(if (isOpen) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = Dk.Dim)
                }
                if (isOpen) Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 10.dp)) {
                    sec.tracks.forEach { t ->
                        TrackLine(
                            t, null, ui.track?.id == t.id, dl[t.id],
                            actions = trackActions(context, player, t, dl[t.id], place = TrackPlace.Downloads) { nav.openCollection(it) },
                            onClick = { player.play(all, all.indexOfFirst { it.id == t.id }.coerceAtLeast(0)) },
                            leading = {},
                        )
                    }
                }
            }
        }
        if (sections.isEmpty()) item { Text(tr("Lagu yang diunduh akan muncul di sini dan bisa diputar tanpa internet.",
            "Downloaded songs show up here and play without internet."), color = Dk.Muted, fontSize = 14.sp) }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Hapus semua unduhan?", "Delete all downloads?")) },
        text = { Text(tr("Semua lagu offline dihapus dari laptop ini. Playlist-nya tetap ada.", "All offline songs are removed from this PC. Your playlists stay.")) },
        confirmButton = { TextButton(onClick = { c.downloads.removeAll(); confirmDelete = false }) { Text(tr("Hapus", "Delete"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble()).replace('.', ',')
    bytes >= 1L shl 20 -> "${bytes / (1L shl 20)} MB"
    else -> "${bytes / 1024} KB"
}
