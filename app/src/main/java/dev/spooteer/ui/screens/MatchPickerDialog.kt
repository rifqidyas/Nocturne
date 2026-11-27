package dev.spooteer.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.match.MatchScoring
import dev.spooteer.data.model.Track
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.theme.Sp
import dev.spooteer.i18n.tr

/**
 * "Pilih sumber audio": the YouTube Music recordings that could be this Spotify
 * song, with how well each one fits (length, artist). Tapping one makes it the
 * song's audio from now on.
 */
@Composable
fun MatchPickerDialog(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val current = local.matches[track.id]?.takeIf { track.id in local.verifiedMatches }
    val candidates by produceState<List<MatchScoring.Scored>?>(null, track.id) {
        value = runCatching { c.trackMatcher.candidates(track) }.getOrDefault(emptyList())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sp.CardHigh,
        title = {
            Column {
                Text(tr("Pilih sumber audio", "Choose audio source"), style = MaterialTheme.typography.titleLarge)
                Text("${track.title} — ${track.artistLine} • ${fmt(track.durationMs)} " + tr("di Spotify", "on Spotify"),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            when (val list = candidates) {
                null -> LoadingBox()
                else -> if (list.isEmpty()) Text(tr("Tidak ada hasil di YouTube Music untuk lagu ini.", "No YouTube Music results for this song."), style = MaterialTheme.typography.bodyMedium)
                else LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(list, key = { it.candidate.id }) { s ->
                        CandidateRow(s, selected = current == s.candidate.id.removePrefix(Track.YT)) {
                            c.trackMatcher.choose(track, s.candidate)
                            c.resolver.invalidate(track.id)
                            c.downloads.recheckSpotifyDownloads() // a downloaded copy is replaced by the chosen recording
                            Toast.makeText(context, tr("Sumber audio disimpan", "Audio source saved"), Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Tutup", "Close"), color = Sp.Accent) } },
    )
}

@Composable
private fun CandidateRow(s: MatchScoring.Scored, selected: Boolean, onClick: () -> Unit) {
    val t = s.candidate
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
            .then(if (selected) Modifier.background(Sp.Card) else Modifier).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(t.artworkUrl, 48.dp, shape = RoundedCornerShape(8.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium)
            Text(
                listOfNotNull(
                    if (t.video) "Video" else tr("Lagu", "Song"),
                    t.artistLine.takeIf { it.isNotBlank() },
                    fmt(t.durationMs) + (s.durationDiff?.let { if (it == 0) tr(" (sama)", " (same)") else tr(" (selisih $it dtk)", " ($it s off)") } ?: ""),
                ).joinToString(" • "),
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
            )
            if (s.accepted) Text(tr("Cocok", "Match"), color = Sp.Accent, style = MaterialTheme.typography.labelSmall)
        }
        if (selected) Box(Modifier.padding(start = 6.dp)) { Icon(Icons.Default.CheckCircle, tr("Dipakai sekarang", "In use"), tint = Sp.Accent) }
    }
}

private fun fmt(ms: Long): String {
    if (ms <= 0) return "?"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
