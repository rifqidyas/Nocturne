package dev.spooteer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.LogBook
import dev.spooteer.data.log.LogEntry
import dev.spooteer.data.log.LogLevel
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The way to the log page in Settings, with how the past week went. */
@Composable
fun LogRow(book: LogBook?, onClick: () -> Unit) {
    val entries by (book ?: return).entries.collectAsStateWithLifecycle()
    val problems = entries.count { it.isProblem }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Description, null, tint = Sp.Accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(tr("Log aktivitas dan error", "Activity and error log"))
            Text(
                if (problems == 0) tr("Tidak ada masalah tercatat", "No problems recorded")
                else tr("$problems masalah dalam 7 hari terakhir", if (problems == 1) "1 problem in the last 7 days" else "$problems problems in the last 7 days"),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Sp.TextMuted)
    }
}

/**
 * The log itself, newest first. [list] is the platform's own scrolling list; [share] hands the log
 * over as text ("Bagikan" on the phone, "Simpan ke file" on Windows).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LogPage(book: LogBook, shareLabel: String, share: () -> Unit, header: @Composable () -> Unit, list: @Composable (LazyListScope.() -> Unit) -> Unit) {
    val entries by book.entries.collectAsStateWithLifecycle()
    var problemsOnly by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(emptySet<Long>()) }
    var confirmClear by remember { mutableStateOf(false) }
    val problems = entries.count { it.isProblem }
    val now = System.currentTimeMillis()
    val shown = entries.filter { !problemsOnly || it.isProblem }.sortedByDescending { it.last }
    val time = remember(Lang.english) { SimpleDateFormat("HH.mm", Locale.getDefault()) }

    list {
        item(key = "head") {
            Column {
                header()
                Text(
                    tr(
                        "Disimpan 7 hari, hanya di perangkat ini, dan tidak dikirim ke mana pun. Isinya termasuk judul lagu yang diputar. " +
                            "Email, kata sandi, dan kunci akun tidak dicatat.",
                        "Kept for 7 days on this device only, and never sent anywhere. It includes the titles of songs you played. " +
                            "Emails, passwords and account keys are not recorded.",
                    ),
                    style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim, modifier = Modifier.padding(horizontal = 16.dp),
                )
                FlowRow(
                    Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Chip(tr("Semua", "All"), !problemsOnly) { problemsOnly = false }
                    Chip(tr("Masalah", "Problems") + " ($problems)", problemsOnly) { problemsOnly = true }
                    if (entries.isNotEmpty()) {
                        OutlinedButton(onClick = share) { Text(shareLabel) }
                        TextButton(onClick = { confirmClear = true }) { Text(tr("Hapus log", "Clear log"), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
        if (shown.isEmpty()) item(key = "empty") {
            Text(
                if (problemsOnly) tr("Tidak ada masalah dalam 7 hari terakhir.", "No problems in the last 7 days.")
                else tr("Log masih kosong. Kejadian berikutnya muncul di sini.", "The log is empty. What happens next shows up here."),
                color = Sp.TextDim, modifier = Modifier.padding(16.dp),
            )
        }
        shown.groupBy { day(it.last, now) }.forEach { (day, ofDay) ->
            item(key = "day-$day") { Text(day, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 4.dp)) }
            items(ofDay, key = { it.id }) { e ->
                LogLine(e, time.format(Date(e.last)), e.id in open) { open = if (e.id in open) open - e.id else open + e.id }
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(tr("Hapus log?", "Clear the log?")) },
        text = { Text(tr("Semua catatan di perangkat ini dihapus. Riwayat pemutaran dan playlist tidak ikut terhapus.", "Everything recorded on this device is removed. Your play history and playlists stay.")) },
        confirmButton = { TextButton(onClick = { book.clear(); confirmClear = false }) { Text(tr("Hapus", "Clear"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

@Composable
private fun LogLine(e: LogEntry, time: String, open: Boolean, onClick: () -> Unit) {
    val more = e.detail != null
    Column(
        Modifier.fillMaxWidth()
            .then(if (more) Modifier.clickable(role = Role.Button, onClickLabel = if (open) tr("Tutup rincian", "Hide details") else tr("Lihat rincian", "Show details"), onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(time, style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted, modifier = Modifier.padding(top = 2.dp).width(44.dp))
            Column(Modifier.weight(1f)) {
                Text(e.text, style = MaterialTheme.typography.bodyMedium, color = Sp.Text)
                Text(areaName(e.area) + if (e.times > 1) tr(", ${e.times} kali", ", ${e.times} times") else "", style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted)
            }
            when (e.level) {
                LogLevel.ERROR -> Icon(Icons.Default.ErrorOutline, tr("Error", "Error"), tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp).size(20.dp))
                LogLevel.WARN -> Icon(Icons.Default.WarningAmber, tr("Peringatan", "Warning"), tint = Sp.TextDim, modifier = Modifier.padding(start = 8.dp).size(20.dp))
                LogLevel.INFO -> Unit
            }
            if (more) Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, tint = Sp.TextMuted, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
        if (open && more) SelectionContainer {
            Text(e.detail.orEmpty(), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = Sp.TextDim, modifier = Modifier.padding(start = 44.dp, top = 6.dp))
        }
    }
}

private fun areaName(a: LogArea): String = when (a) {
    LogArea.APP -> tr("Aplikasi", "App")
    LogArea.PLAYBACK -> tr("Pemutaran", "Playback")
    LogArea.DOWNLOAD -> tr("Unduhan", "Downloads")
    LogArea.ACCOUNT -> tr("Akun", "Account")
    LogArea.LINK -> tr("Perangkat terhubung", "Linked devices")
    LogArea.IMPORT -> tr("Impor Spotify", "Spotify import")
    LogArea.RECOGNIZE -> tr("Kenali musik", "Recognize music")
    LogArea.UPDATE -> "Update"
    LogArea.NETWORK -> tr("Jaringan", "Network")
}

private fun day(at: Long, now: Long): String {
    fun start(t: Long) = Calendar.getInstance().apply { timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    return when (Math.round((start(now) - start(at)) / 86_400_000.0)) {
        0L -> tr("Hari ini", "Today")
        1L -> tr("Kemarin", "Yesterday")
        else -> SimpleDateFormat("EEEE, d MMM", if (Lang.english) Locale.ENGLISH else Locale("in", "ID")).format(Date(at))
    }
}
