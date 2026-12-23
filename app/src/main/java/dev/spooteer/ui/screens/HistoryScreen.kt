package dev.spooteer.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.local.HistoryEntry
import dev.spooteer.data.local.LocalStore
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.TrackRow
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.theme.Sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** "Riwayat pemutaran": every song played in the last 2 days, by day, with the time. */
@Composable
fun HistoryScreen(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val entries = local.playHistory.filter { now - it.playedAt < LocalStore.HISTORY_KEEP_MS }
    var confirmClear by remember { mutableStateOf(false) }
    val time = remember(Lang.english) { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomChromePadding)) {
        item(key = "top") {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
                Column(Modifier.weight(1f)) {
                    Text(tr("Riwayat pemutaran", "Listening history"), style = MaterialTheme.typography.titleLarge)
                    Text(tr("Dihapus otomatis setelah 2 hari", "Cleared automatically after 2 days"), style = MaterialTheme.typography.bodySmall)
                }
                if (entries.isNotEmpty()) TextButton(onClick = { confirmClear = true }) { Text(tr("Hapus semua", "Clear all"), color = Sp.Accent) }
            }
        }
        if (entries.isEmpty()) item(key = "empty") {
            ErrorBox(tr("Belum ada lagu yang diputar dalam 2 hari terakhir.", "Nothing played in the last 2 days."))
        }
        // Grouped by day: "Hari ini", "Kemarin", then the date.
        entries.groupBy { dayLabel(it.playedAt, now) }.forEach { (day, list) ->
            item(key = "day-$day") {
                Text(day, style = MaterialTheme.typography.titleMedium, color = Sp.TextDim,
                    modifier = Modifier.padding(start = Dim.ScreenPad, top = 16.dp, bottom = 4.dp))
            }
            items(list, key = { "${it.track.id}-${it.playedAt}" }) { e ->
                HistoryRow(e, time.format(Date(e.playedAt)), ui.track?.id == e.track.id, dl[e.track.id],
                    onClick = {
                        // Play from here on, like a playlist (each song once).
                        val tracks = entries.map { it.track }.distinctBy { it.id }
                        player.play(tracks, tracks.indexOfFirst { it.id == e.track.id }.coerceAtLeast(0))
                    },
                    actions = trackActions(context, player, e.track, dl[e.track.id], place = TrackPlace.History(e)) { nav.openCollection(it) },
                )
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(tr("Hapus semua riwayat?", "Clear all history?")) },
        text = { Text(tr("Daftar lagu yang pernah diputar dalam 2 hari terakhir dihapus dari HP.", "The list of songs played in the last 2 days is removed from this phone.") +
            (if (c.account.signedIn != null) tr(" Di akun Nocturne, daftar ini hilang juga dari perangkat lain. Jumlah lagu dan waktu mendengarkan per hari tetap ada.", " In your Nocturne account the list is removed from your other devices too. The number of songs and listening time per day stay.") else "")) },
        confirmButton = { TextButton(onClick = { c.store.clearHistory(); confirmClear = false }) { Text(tr("Hapus", "Clear"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

@Composable
private fun HistoryRow(
    e: HistoryEntry, time: String, current: Boolean, dl: dev.spooteer.download.DlState?,
    onClick: () -> Unit, actions: List<dev.spooteer.ui.components.TrackMenuAction>,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(time, style = MaterialTheme.typography.labelSmall, color = Sp.TextMuted, modifier = Modifier.padding(start = Dim.ScreenPad).width(40.dp))
        Box(Modifier.weight(1f)) { TrackRow(e.track, current, dl, onClick = onClick, actions = actions) }
    }
}

private fun dayLabel(at: Long, now: Long): String {
    fun dayOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    return when (dayOf(now) - dayOf(at)) {
        0 -> tr("Hari ini", "Today")
        1 -> tr("Kemarin", "Yesterday")
        else -> SimpleDateFormat("EEEE, d MMM", if (Lang.english) Locale.ENGLISH else Locale("in", "ID")).format(Date(at))
    }
}
