package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.desktop.Toasts
import dev.spooteer.i18n.tr
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.textEntry
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.launch

/** Import a Spotify playlist or album by its link, and the lists already imported. */
@Composable
fun ImportPage(nav: NavHostController) {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val local by c.store.state.collectAsStateWithLifecycle()
    val imported = local.playlists.filter { it.source == "Spotify" }
    val progressMap by c.trackMatcher.progress.collectAsStateWithLifecycle()

    fun runImport() {
        if (busy || link.isBlank()) return
        busy = true
        scope.launch {
            runCatching { c.spotifyLinkImporter.import(link.trim()) }
                .onSuccess { p ->
                    Toasts.show(tr("\"${p.name}\": ${p.tracks.size} lagu diimpor, sedang dicocokkan…", "\"${p.name}\": ${p.tracks.size} songs imported, matching…"))
                    c.appScope.launch { runCatching { c.trackMatcher.matchPlaylist(p.id) } }
                    link = ""
                    nav.openCollection(p.ref())
                }
                .onFailure { Toasts.show(it.message ?: tr("Gagal mengimpor", "Import failed"), long = true) }
            busy = false
        }
    }

    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 32.dp, bottom = 64.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "head") {
            PageTitle(tr("Bawa playlist Spotify-mu", "Bring your Spotify playlists"),
                tr("Cukup link playlist atau album. Tidak perlu login ke Spotify.", "Just a playlist or album link. No Spotify login needed."),
                Modifier.widthIn(max = 920.dp).padding(bottom = 12.dp))
        }
        item(key = "box") {
            Column(
                Modifier.widthIn(max = 920.dp).fillMaxWidth().clip(RoundedCornerShape(28.dp))
                    .background(if (Sp.isDark) Brush.linearGradient(listOf(Color(0xFF133763), Color(0xFF0D1E36), Color(0xFF0F141B)))
                    else Brush.linearGradient(listOf(Color(0xFFD3E7FA), Color(0xFFEAF3FC))))
                    .padding(28.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Step(1, tr("Salin link", "Copy the link"), tr("Di Spotify: ⋯ → Bagikan → Salin link", "In Spotify: ⋯ → Share → Copy link"), true, Modifier.weight(1f))
                    Step(2, tr("Tempel di sini", "Paste it here"), tr("Playlist atau album publik, maks. 100 lagu", "Public playlist or album, up to 100 songs"), false, Modifier.weight(1f))
                    Step(3, tr("Lagu dicocokkan", "Songs get matched"), tr("Tiap lagu dicari di YouTube Music", "Each song is found on YouTube Music"), false, Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        Modifier.weight(1f).height(58.dp).clip(RoundedCornerShape(18.dp)).background(Dk.Window)
                            .border(2.dp, Sp.Accent, RoundedCornerShape(18.dp)).padding(start = 18.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Link, null, tint = Sp.Accent, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.weight(1f)) {
                            if (link.isEmpty()) Text("https://open.spotify.com/playlist/…", color = Dk.Muted, fontSize = 15.sp)
                            BasicTextField(link, { link = it }, singleLine = true, textStyle = TextStyle(color = Sp.Text, fontSize = 15.sp),
                                cursorBrush = SolidColor(Sp.Accent), modifier = Modifier.fillMaxWidth().textEntry())
                        }
                        DkButton(tr("Tempel", "Paste"), {
                            runCatching {
                                (java.awt.Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as? String)?.let { link = it.trim() }
                            }
                        }, icon = Icons.Default.ContentPaste)
                    }
                    Box(
                        Modifier.height(58.dp).clip(RoundedCornerShape(18.dp)).background(Dk.Primary)
                            .clickable(enabled = !busy && link.isNotBlank()) { runImport() }.handCursor().padding(horizontal = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Dk.OnPrimary)
                        else Text(tr("Impor", "Import"), color = Dk.OnPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp)
                    }
                }
            }
        }
        if (imported.isNotEmpty()) item(key = "done-title") {
            Text(tr("Sudah diimpor", "Already imported"), style = display(22.sp), color = Sp.Text, modifier = Modifier.padding(top = 16.dp))
        }
        items(imported, key = { it.id }) { p ->
            val ids = p.tracks.map { it.id }.distinct()
            val found = ids.count { it in local.verifiedMatches }
            val missing = ids.count { it in local.unavailable }
            val prog = progressMap[p.id]
            Row(
                Modifier.widthIn(max = 920.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Dk.Panel)
                    .hoverBg(RoundedCornerShape(20.dp)).clickable { nav.openCollection(p.ref()) }.handCursor().padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RefArt(p.ref(), 56.dp, radius = 14.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(p.name, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when {
                            prog?.running == true -> tr("Mencocokkan lagu… ${prog.done} dari ${prog.total}", "Matching songs… ${prog.done} of ${prog.total}")
                            missing > 0 -> tr("${ids.size} lagu · $found cocok · $missing tidak ada di YouTube Music", "${ids.size} songs · $found matched · $missing not on YouTube Music")
                            found == ids.size -> tr("${ids.size} lagu, semua cocok", "${ids.size} songs, all matched")
                            else -> tr("${ids.size} lagu", "${ids.size} songs")
                        },
                        fontSize = 13.sp, color = if (missing > 0 && prog?.running != true) Color(0xFFF5C56B) else Dk.Dim,
                    )
                    if (prog?.running == true && prog.total > 0) ThinBar(prog.done.toFloat() / prog.total, Modifier.fillMaxWidth())
                }
                val byLink = p.id.startsWith("spotify-playlist-") || p.id.startsWith("spotify-album-")
                if (byLink) DkButton(tr("Perbarui", "Update"), {
                    c.appScope.launch {
                        runCatching { c.spotifyLinkImporter.refresh(p.id) }
                            .onSuccess { r ->
                                Toasts.show(tr("Diperbarui dari Spotify: ${r.tracks.size} lagu", "Updated from Spotify: ${r.tracks.size} songs"))
                                launch { runCatching { c.trackMatcher.matchPlaylist(r.id) } }
                            }
                            .onFailure { Toasts.show(it.message ?: tr("Gagal memperbarui", "Update failed")) }
                    }
                })
            }
        }
    }
}

@Composable
private fun Step(n: Int, title: String, desc: String, first: Boolean, modifier: Modifier) {
    Row(modifier, verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(11.dp))
                .then(if (first) Modifier.background(Dk.Primary) else Modifier.background(Dk.Selected)),
            contentAlignment = Alignment.Center,
        ) { Text("$n", fontFamily = InterFont, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = if (first) Dk.OnPrimary else Sp.Accent) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Sp.Text)
            Text(desc, fontSize = 12.sp, color = Dk.Dim, lineHeight = 17.sp)
        }
    }
}
