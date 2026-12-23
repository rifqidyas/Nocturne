package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.local.LocalStore
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.TrackPlace
import dev.spooteer.ui.screens.trackActions
import dev.spooteer.ui.theme.Sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Listening history (last 2 days) as a timeline, grouped by day. */
@Composable
fun HistoryPage(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()
    val now = System.currentTimeMillis()
    val entries = local.playHistory.filter { now - it.playedAt < LocalStore.HISTORY_KEEP_MS }
    var confirmClear by remember { mutableStateOf(false) }
    val time = remember(Lang.english) { SimpleDateFormat("HH.mm", Locale.getDefault()) }
    val tracks = entries.map { it.track }.distinctBy { it.id }

    SmoothLazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 40.dp, end = 40.dp, top = 32.dp, bottom = 64.dp)) {
        item(key = "head") {
            PageTitle(
                tr("Riwayat", "History"),
                tr("${entries.size} lagu dalam 2 hari terakhir. Yang lebih lama dihapus otomatis.",
                    "${entries.size} songs in the last 2 days. Older ones are removed automatically."),
                Modifier.widthIn(max = 900.dp).padding(bottom = 24.dp),
            ) {
                if (entries.isNotEmpty()) {
                    DkButton(tr("Putar ulang semua", "Play all again"), { player.play(tracks) }, icon = Icons.Default.PlayArrow, kind = BtnKind.PRIMARY)
                    DkButton(tr("Hapus riwayat", "Clear history"), { confirmClear = true }, kind = BtnKind.DANGER)
                }
            }
        }
        if (entries.isEmpty()) item { Text(tr("Belum ada lagu yang diputar dalam 2 hari terakhir.", "Nothing played in the last 2 days."), color = Dk.Muted) }
        entries.groupBy { dayLabel(it.playedAt, now) }.forEach { (day, list) ->
            item(key = "day-$day") {
                Row(Modifier.padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                    Text(day, style = display(22.sp), color = Sp.Text)
                    Spacer(Modifier.width(10.dp))
                    Text(tr("${list.size} lagu", "${list.size} songs"), fontSize = 12.sp, color = Dk.Muted, modifier = Modifier.padding(bottom = 3.dp))
                }
            }
            items(list, key = { "${it.track.id}-${it.playedAt}" }) { e ->
                val current = ui.track?.id == e.track.id
                Row(Modifier.widthIn(max = 900.dp).height(IntrinsicSize.Min)) {
                    Text(time.format(Date(e.playedAt)), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = if (current) Sp.Accent else Dk.Muted, modifier = Modifier.width(56.dp).padding(top = 22.dp))
                    Box(Modifier.width(24.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.width(2.dp).fillMaxHeight().background(Dk.Line))
                        Box(Modifier.padding(top = 24.dp).size(12.dp).clip(CircleShape).background(if (current) Sp.Accent else Dk.Soft))
                    }
                    TrackLine(
                        e.track, null, current, dl[e.track.id],
                        actions = trackActions(context, player, e.track, dl[e.track.id], place = TrackPlace.History(e)) { nav.openCollection(it) },
                        onClick = { player.play(tracks, tracks.indexOfFirst { it.id == e.track.id }.coerceAtLeast(0)) },
                        showAlbum = false, leading = {},
                        modifier = Modifier.weight(1f).padding(vertical = 3.dp),
                    )
                }
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(tr("Hapus semua riwayat?", "Clear all history?")) },
        text = { Text(tr("Daftar lagu yang diputar dalam 2 hari terakhir dihapus dari laptop ini.", "The songs played in the last 2 days are removed from this PC.") +
            (if (c.account.signedIn != null) tr(" Di akun Nocturne, daftar ini hilang juga dari perangkat lain. Jumlah lagu dan waktu mendengarkan per hari tetap ada.", " In your Nocturne account the list is removed from your other devices too. The number of songs and listening time per day stay.") else "")) },
        confirmButton = { TextButton(onClick = { c.store.clearHistory(); confirmClear = false }) { Text(tr("Hapus", "Clear"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

private fun dayLabel(at: Long, now: Long): String {
    fun dayOf(t: Long) = Calendar.getInstance().apply { timeInMillis = t }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
    return when (dayOf(now) - dayOf(at)) {
        0 -> tr("Hari ini", "Today")
        1 -> tr("Kemarin", "Yesterday")
        else -> SimpleDateFormat("EEEE, d MMM", if (Lang.english) Locale.ENGLISH else Locale("in", "ID")).format(Date(at))
    }
}
