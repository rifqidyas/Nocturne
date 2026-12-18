package dev.spooteer.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.launch

/**
 * An imported playlist was opened: follows what changed on Spotify (at most once an hour), and
 * fetches covers and matches the songs.
 */
@Composable
fun FollowSpotify(playlistId: String?) {
    val context = LocalContext.current
    val c = context.container
    LaunchedEffect(playlistId) {
        if (playlistId == null) return@LaunchedEffect
        suspend fun prepare() {
            c.appScope.launch { runCatching { c.spotifyLinkImporter.fillArtwork(playlistId) } }
            // Match every song to the same recording on YouTube Music (also re-checks old matches).
            runCatching { c.trackMatcher.matchPlaylist(playlistId) }
            c.downloads.recheckSpotifyDownloads() // downloads follow the confirmed recordings
        }
        // Side by side: Spotify answering late doesn't hold up the songs that are here.
        val first = c.appScope.launch { prepare() }
        c.appScope.launch {
            // No connection, or no longer public: the playlist stays as it is.
            val r = runCatching { c.spotifyLinkImporter.check(playlistId) }.getOrNull() ?: return@launch
            if (r.added + r.removed == 0) return@launch
            val what = listOfNotNull(
                if (r.added > 0) tr("${r.added} lagu baru", "${r.added} new") else null,
                if (r.removed > 0) tr("${r.removed} lagu dihapus", "${r.removed} removed") else null,
            ).joinToString(", ")
            Toast.makeText(context, tr("Mengikuti Spotify: $what", "Updated like on Spotify: $what"), Toast.LENGTH_LONG).show()
            first.join()
            prepare()
        }
    }
}

/** "7 lagu dari Spotify tidak ada di sini": put them back, or leave it so. Nothing when the lists agree. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpotifyMissing(playlist: LocalPlaylist, modifier: Modifier = Modifier) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val have = playlist.tracks.mapTo(HashSet()) { it.id }
    val missing = local.spotify[playlist.id]?.missing.orEmpty().filter { it.id !in have }
    if (missing.isEmpty()) return
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sp.Card).padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp)) {
        Text(tr("${missing.size} lagu di Spotify tidak ada di sini", "${missing.size} songs on Spotify aren't here"), color = Sp.Text, fontWeight = FontWeight.SemiBold)
        Text(missing.joinToString(", ") { it.title }, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(
                onClick = {
                    c.store.restoreSpotify(playlist.id)
                    c.appScope.launch {
                        launch { runCatching { c.spotifyLinkImporter.fillArtwork(playlist.id) } }
                        runCatching { c.trackMatcher.matchPlaylist(playlist.id) }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
            ) { Text(tr("Tambahkan", "Add them")) }
            TextButton(onClick = { c.store.dismissSpotifyMissing(playlist.id) }) { Text(tr("Biarkan", "Leave it"), color = Sp.TextDim, maxLines = 1, softWrap = false) }
        }
    }
}
