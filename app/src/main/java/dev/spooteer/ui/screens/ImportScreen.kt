package dev.spooteer.ui.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.launch

/** Import a Spotify playlist or album by its share link: no Spotify account needed. */
@Composable
fun ImportScreen(nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val imported = c.store.state.collectAsStateWithLifecycle().value.playlists.filter { it.source == "Spotify" }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomChromePadding)) {
        item(key = "top") {
            Row(Modifier.statusBarsPadding().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
                Text(tr("Impor dari Spotify", "Import from Spotify"), style = MaterialTheme.typography.titleLarge)
            }
        }
        item(key = "by-link") {
            Column(Modifier.padding(horizontal = Dim.ScreenPad, vertical = 8.dp)) {
                Text(
                    tr(
                        "Di Spotify: buka playlist atau album → ⋯ → Bagikan → Salin link, lalu tempel di sini. Tanpa login. " +
                            "Untuk playlist/album publik; link Spotify memberi maksimal 100 lagu.",
                        "In Spotify: open a playlist or album → ⋯ → Share → Copy link, then paste it here. No login. " +
                            "Works for public playlists/albums; a Spotify link gives at most 100 songs.",
                    ),
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 4.dp),
                )
                OutlinedTextField(
                    value = link, onValueChange = { link = it }, singleLine = true,
                    label = { Text(tr("Link playlist atau album Spotify", "Spotify playlist or album link")) },
                    placeholder = { Text("https://open.spotify.com/playlist/…") },
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sp.Accent, focusedLabelColor = Sp.Accent, cursorColor = Sp.Accent),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp).textEntry(),
                )
                Button(
                    enabled = !busy && link.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            runCatching { c.spotifyLinkImporter.import(link) }
                                .onSuccess { p ->
                                    Toast.makeText(context, tr("\"${p.name}\": ${p.tracks.size} lagu diimpor, sedang dicocokkan…",
                                        "\"${p.name}\": ${p.tracks.size} songs imported, matching…"), Toast.LENGTH_SHORT).show()
                                    c.appScope.launch { runCatching { c.trackMatcher.matchPlaylist(p.id) } }
                                    link = ""
                                    nav.openCollection(p.ref())
                                }
                                .onFailure { Toast.makeText(context, it.message ?: tr("Gagal mengimpor", "Import failed"), Toast.LENGTH_LONG).show() }
                            busy = false
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Sp.OnAccent)
                    else Text(tr("Impor", "Import"))
                }
            }
        }
        if (imported.isNotEmpty()) item(key = "imported-title") {
            Text(tr("Sudah diimpor", "Already imported"), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = Dim.ScreenPad, top = 24.dp, bottom = 4.dp))
        }
        items(imported, key = { it.id }) { p ->
            Text(
                "${p.name} →", color = Sp.Accent, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable { nav.openCollection(p.ref()) }.padding(horizontal = Dim.ScreenPad, vertical = 8.dp),
            )
        }
    }
}
