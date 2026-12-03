package dev.spooteer.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.theme.Sp

/**
 * "Tambahkan ke playlist": "New playlist", then your playlists made in Nocturne, then the ones
 * imported (e.g. from Spotify). Songs added to an imported playlist stay when it is refreshed.
 */
@Composable
fun PlaylistPickerDialog(tracks: List<Track>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val all = c.store.state.collectAsStateWithLifecycle().value.playlists
    val own = all.filter { it.source == LocalStore.SOURCE_WAVE }
    val imported = all.filter { it.source != LocalStore.SOURCE_WAVE }
    var creating by remember { mutableStateOf(false) }

    fun addTo(id: String, name: String) {
        val added = c.store.addToPlaylist(id, tracks)
        Toast.makeText(
            context,
            if (added) tr("Ditambahkan ke \"$name\"", "Added to \"$name\"") else tr("Sudah ada di \"$name\"", "Already in \"$name\""),
            Toast.LENGTH_SHORT,
        ).show()
        onDismiss()
    }

    if (creating) {
        PlaylistNameDialog(tr("Playlist baru", "New playlist"), tr("Buat", "Create"), onDismiss = { creating = false }) { name ->
            addTo(c.store.createPlaylist(name), name.trim())
        }
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sp.CardHigh,
        title = { Text(tr("Tambahkan ke playlist", "Add to playlist")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                item(key = "new") {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { creating = true }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(Sp.Card), contentAlignment = Alignment.Center) {
                            Icon(Icons.Default.Add, null, tint = Sp.Accent)
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(tr("Playlist baru", "New playlist"), style = MaterialTheme.typography.titleSmall)
                    }
                }
                if (own.isNotEmpty() && imported.isNotEmpty()) item(key = "h-own") { Section(tr("Playlist kamu", "Your playlists")) }
                items(own, key = { it.id }) { p -> PickRow(p, tr("${p.tracks.size} lagu", "${p.tracks.size} songs")) { addTo(p.id, p.name) } }
                if (imported.isNotEmpty()) item(key = "h-imported") { Section(tr("Diimpor", "Imported")) }
                items(imported, key = { it.id }) { p ->
                    PickRow(p, tr("Dari ${p.source} · ${p.tracks.size} lagu", "From ${p.source} · ${p.tracks.size} songs")) { addTo(p.id, p.name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Tutup", "Close"), color = Sp.Accent) } },
    )
}

@Composable
private fun Section(text: String) = Text(
    text, style = MaterialTheme.typography.labelMedium, color = Sp.TextDim,
    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
)

@Composable
private fun PickRow(p: dev.spooteer.data.model.LocalPlaylist, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(p.artworkUrl ?: p.tracks.firstOrNull()?.artworkUrl, 48.dp, shape = RoundedCornerShape(10.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}
