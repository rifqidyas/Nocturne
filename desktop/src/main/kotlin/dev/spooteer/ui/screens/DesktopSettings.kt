package dev.spooteer.ui.screens

import dev.spooteer.ui.components.ThemePicker
import dev.spooteer.ui.components.PalettePicker
import dev.spooteer.ui.components.appearanceSummary
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Palette
import androidx.compose.foundation.clickable
import dev.spooteer.ui.desktop.smoothVerticalScroll

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.BuildConfig
import dev.spooteer.R
import dev.spooteer.container
import dev.spooteer.data.update.AppUpdater
import dev.spooteer.data.update.UpdateState
import dev.spooteer.desktop.Toasts
import dev.spooteer.i18n.AppLanguage
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.CustomBackground
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.ThemeMode
import dev.spooteer.ui.theme.title
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Settings on Windows: the phone's settings, minus what only makes sense on a phone. */
@Composable
fun SettingsScreen(nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val settings = local.settings
    var confirmDelete by remember { mutableStateOf(false) }
    var usedBytes by remember { mutableStateOf(c.downloads.usedBytes()) }

    Column(Modifier.fillMaxSize().smoothVerticalScroll().padding(bottom = 24.dp)) {
        Column(Modifier.widthIn(max = 760.dp)) {
            Text(
                tr("Pengaturan", "Settings"), style = dev.spooteer.ui.desktop.display(38.sp),
                modifier = Modifier.padding(start = 16.dp, top = 32.dp, bottom = 4.dp),
            )

            Section(tr("Akun", "Account"))
            // Nocturne account: playlists and liked songs synced with the phone.
            NocturneAccountCard(Modifier.padding(horizontal = 16.dp))

            Section(tr("Impor", "Import"))
            val imported = local.playlists.count { it.source == "Spotify" }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(20.dp)).background(Sp.Card).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(Brush.linearGradient(listOf(Sp.tile(0xFF16808C), Sp.tile(0xFF3A9FD8)))), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = Color.White)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Spotify", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (imported > 0) tr("$imported playlist diimpor", "$imported playlists imported") else tr("Impor playlist lewat link", "Import playlists by link"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Button(
                    onClick = { nav.navigate("import") }, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                ) { Text(tr("Impor", "Import")) }
            }
            Text(
                tr("Login akun YouTube Music belum tersedia di versi Windows.", "YouTube Music sign-in isn't available on Windows yet."),
                style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )

            Section(tr("Bahasa", "Language"))
            val lang = runCatching { AppLanguage.valueOf(settings.language) }.getOrDefault(AppLanguage.SYSTEM)
            AppLanguage.entries.forEach { option ->
                RadioRow(
                    selected = option == lang,
                    title = when (option) {
                        AppLanguage.SYSTEM -> tr("Sesuai sistem", "System default")
                        AppLanguage.EN -> "English"
                        AppLanguage.ID -> "Bahasa Indonesia"
                    },
                ) { c.store.update { s -> s.copy(settings = s.settings.copy(language = option.name)) } }
            }

            Section(tr("Tampilan", "Appearance"))
            AppearanceRow(settings) { nav.navigate("appearance") }

            Section(tr("Pemutaran", "Playback"))
            SwitchRow("Autoplay", tr("Putar lagu mirip saat antrean habis", "Play similar songs when the queue ends"), settings.autoplay) { on ->
                c.store.update { s -> s.copy(settings = s.settings.copy(autoplay = on)) }
            }
            Spacer(Modifier.height(8.dp))
            CrossfadeSetting(settings.crossfadeSec) { sec -> c.store.update { s -> s.copy(settings = s.settings.copy(crossfadeSec = sec)) } }
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                tr("Lirik latin (romanisasi)", "Romanized lyrics"),
                tr("Korea, Jepang, dan China", "Korean, Japanese and Chinese"),
                settings.romanizeLyrics,
            ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(romanizeLyrics = on)) } }

            Section(tr("HP", "Phone"))
            LinkSettings()

            Section(tr("Penyimpanan", "Storage"))
            Text(
                tr("Unduhan: ", "Downloads: ") + formatSize(usedBytes) + " • " + tr("${local.downloaded.size} lagu", "${local.downloaded.size} songs"),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
            )
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { confirmDelete = true }) { Text(tr("Hapus semua unduhan", "Delete all downloads")) }
                OutlinedButton(onClick = {
                    c.clearStreamCache()
                    Toasts.show(tr("Cache streaming dibersihkan", "Streaming cache cleared"))
                }) { Text(tr("Bersihkan cache", "Clear cache")) }
                TextButton(onClick = { runCatching { java.awt.Desktop.getDesktop().open(c.audioFiles.offlineDir) } }) {
                    Text(tr("Buka folder unduhan", "Open downloads folder"), color = Sp.Accent)
                }
            }

            Section(tr("Bantuan", "Help"))
            dev.spooteer.ui.components.LogRow(dev.spooteer.data.log.AppLog.book) { nav.navigate("log") }

            Section(tr("Tentang", "About"))
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))) {
                    androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize())
                    androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.matchParentSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f })
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Nocturne untuk Windows", style = MaterialTheme.typography.titleMedium)
                    Text(tr("Versi ", "Version ") + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall)
                }
                val updater = c.updater
                val update by updater.state.collectAsStateWithLifecycle()
                TextButton(onClick = {
                    if (update is UpdateState.Available || update is UpdateState.Downloading || update is UpdateState.Ready) updater.dialogOpen.value = true
                    else updater.check(manual = true)
                }) {
                    Text(
                        when (update) {
                            UpdateState.Checking -> tr("Memeriksa…", "Checking…")
                            is UpdateState.Available, is UpdateState.Ready -> tr("Update tersedia", "Update available")
                            is UpdateState.Downloading -> tr("Mengunduh…", "Downloading…")
                            else -> tr("Cek pembaruan", "Check for updates")
                        },
                        color = Sp.Accent,
                    )
                }
            }
            Text(
                tr(
                    "Nocturne adalah pemutar musik tanpa iklan. Lagu, video, dan beranda diambil dari YouTube Music, lirik dari LRCLib. " +
                        "Kamu bisa membuat playlist sendiri, mengimpor playlist Spotify lewat link, dan mengunduh lagu untuk diputar offline.",
                    "Nocturne is an ad-free music player. Songs, videos and Home come from YouTube Music, lyrics from LRCLib. " +
                        "Make your own playlists, import Spotify playlists by link, and download songs to play offline.",
                ),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            )
            Text(
                tr("Aplikasi tidak resmi, tidak berafiliasi dengan YouTube atau Spotify.", "Unofficial app, not affiliated with YouTube or Spotify."),
                style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
        }
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Hapus semua unduhan?", "Delete all downloads?")) },
        text = { Text(tr("Lagu yang diunduh tidak bisa diputar offline lagi sampai diunduh ulang.", "Downloaded songs won't play offline until you download them again.")) },
        confirmButton = {
            TextButton(onClick = { c.downloads.removeAll(); confirmDelete = false; usedBytes = 0 }) {
                Text(tr("Hapus", "Delete"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

/** Windows' own "Open" dialog, pictures only. */
private fun pickImage(title: String): File? {
    val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD)
    dialog.file = "*.jpg;*.jpeg;*.png;*.bmp;*.gif"
    dialog.isVisible = true
    val name = dialog.file ?: return null
    return File(dialog.directory, name)
}

/** "Simpan ke file": Windows' own "Save" dialog. */
private fun saveLog(book: dev.spooteer.data.log.LogBook) {
    val dialog = FileDialog(null as Frame?, tr("Simpan log", "Save the log"), FileDialog.SAVE)
    dialog.file = "nocturne-log.txt"
    dialog.isVisible = true
    val name = dialog.file ?: return
    val about = "Nocturne ${BuildConfig.VERSION_NAME}, ${System.getProperty("os.name")} ${System.getProperty("os.version")}"
    val ok = runCatching { File(dialog.directory, if (name.contains('.')) name else "$name.txt").writeText(book.asText(about)) }.isSuccess
    Toasts.show(if (ok) tr("Log disimpan", "Log saved") else tr("Log tidak bisa disimpan di folder itu", "Couldn't save the log in that folder"))
}

/** "Log aktivitas dan error": to see what went wrong, and to share it when asking for help. */
@Composable
fun LogScreen(nav: NavHostController) {
    val book = dev.spooteer.data.log.AppLog.book ?: return
    dev.spooteer.ui.components.LogPage(
        book, tr("Simpan ke file", "Save to a file"), { saveLog(book) },
        header = {
            Row(Modifier.padding(start = 6.dp, top = 32.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
                Text(tr("Log aktivitas", "Activity log"), style = dev.spooteer.ui.desktop.display(38.sp), modifier = Modifier.padding(start = 4.dp))
            }
        },
    ) { content ->
        dev.spooteer.ui.desktop.SmoothLazyColumn(Modifier.fillMaxSize().widthIn(max = 760.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 24.dp), content = content)
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun Section(title: String) {
    HorizontalDivider(color = Sp.Divider, modifier = Modifier.padding(top = 12.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
}

@Composable
private fun RadioRow(selected: Boolean, title: String, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onSelect).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Sp.Accent), modifier = Modifier.padding(8.dp))
        Text(title)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) Sp.Text else Sp.TextMuted)
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onChange, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = Sp.Accent, checkedThumbColor = Sp.OnAccent))
    }
}

/** "Nocturne x.y tersedia": download the Windows installer, then Windows Installer updates the app. */
@Composable
fun UpdateDialogHost() {
    val updater = LocalContext.current.container.updater
    val open by updater.dialogOpen.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    if (!open) return
    val close = { updater.dialogOpen.value = false }

    when (val s = state) {
        is UpdateState.Available -> UpdateAlert(
            title = tr("Nocturne ${s.release.version} tersedia", "Nocturne ${s.release.version} is available"),
            notes = s.release.notes, onDismiss = close,
            confirm = tr("Update", "Update") to { updater.download(s.release) },
            dismiss = tr("Nanti", "Later") to close,
        )
        is UpdateState.Downloading -> UpdateAlert(
            title = tr("Mengunduh Nocturne ${s.release.version}…", "Downloading Nocturne ${s.release.version}…"),
            notes = null, onDismiss = {}, confirm = null,
            dismiss = tr("Batal", "Cancel") to { updater.cancelDownload() },
            progress = s.progress,
        )
        is UpdateState.Ready -> UpdateAlert(
            title = tr("Siap dipasang", "Ready to install"),
            message = tr(
                "Nocturne akan ditutup lalu penginstal Windows terbuka. Playlist, lagu yang disukai, dan unduhanmu tetap aman.",
                "Nocturne will close and the Windows installer opens. Your playlists, likes and downloads stay.",
            ),
            notes = null, onDismiss = close,
            confirm = tr("Pasang", "Install") to { updater.install(s.file) },
            dismiss = tr("Nanti", "Later") to close,
        )
        is UpdateState.Failed -> UpdateAlert(
            title = tr("Update gagal", "Update failed"),
            message = when (s.reason) {
                UpdateState.Reason.NETWORK -> tr(
                    "Tidak bisa terhubung ke server update. Periksa koneksi internet, lalu coba lagi.",
                    "Couldn't reach the update server. Check your connection and try again.",
                )
                UpdateState.Reason.INVALID_FILE -> tr("File update tidak lengkap, jadi tidak dipasang.", "The update file is incomplete, so it wasn't installed.")
            },
            notes = null, onDismiss = close,
            confirm = s.release?.let { r -> tr("Coba lagi", "Try again") to { updater.download(r) } },
            dismiss = tr("Tutup", "Close") to close,
        )
        UpdateState.UpToDate -> UpdateAlert(
            title = tr("Sudah versi terbaru", "You're up to date"),
            message = tr("Nocturne ${BuildConfig.VERSION_NAME} adalah versi terbaru.", "Nocturne ${BuildConfig.VERSION_NAME} is the latest version."),
            notes = null, onDismiss = close,
            confirm = tr("OK", "OK") to close, dismiss = null,
        )
        UpdateState.Checking, UpdateState.Idle -> Unit
    }
}

@Composable
private fun UpdateAlert(
    title: String,
    notes: String?,
    onDismiss: () -> Unit,
    confirm: Pair<String, () -> Unit>?,
    dismiss: Pair<String, () -> Unit>?,
    message: String? = null,
    progress: Float? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sp.CardHigh,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim) }
                if (!notes.isNullOrBlank()) {
                    val plain = remember(notes) { AppUpdater.plainNotes(notes) }
                    Text(plain, style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim,
                        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()))
                }
                if (progress != null) {
                    Spacer(Modifier.height(8.dp))
                    if (progress >= 0f) {
                        LinearProgressIndicator(progress = { progress }, color = Sp.Accent, trackColor = Sp.Card, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    } else LinearProgressIndicator(color = Sp.Accent, trackColor = Sp.Card, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            confirm?.let { (label, action) ->
                Button(onClick = action, colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent)) { Text(label) }
            }
        },
        dismissButton = { dismiss?.let { (label, action) -> TextButton(onClick = action) { Text(label, color = Sp.TextDim) } } },
    )
}

/** "HP": connect a phone (QR code) and the phones connected now. */
@Composable
private fun LinkSettings() {
    val link = androidx.compose.ui.platform.LocalContext.current.container.link
    val peers by link.peers.collectAsStateWithLifecycle()
    var pairing by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("Hubungkan HP", "Connect a phone"))
            val connected = peers.filter { it.connected }
            Text(
                if (connected.isEmpty()) tr("Kendalikan laptop dari HP dan pindahkan lagu antar perangkat", "Control this laptop from your phone and move songs between them")
                else tr("Terhubung: ", "Connected: ") + connected.joinToString { it.name },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        dev.spooteer.ui.desktop.DkButton(tr("Tampilkan kode QR", "Show QR code"), { pairing = true }, icon = androidx.compose.material.icons.Icons.Default.QrCode2)
    }
    if (pairing) dev.spooteer.ui.desktop.PairDialog { pairing = false }
}

/** The way to the appearance page, with what is chosen now. */
@Composable
private fun AppearanceRow(settings: dev.spooteer.data.local.AppSettings, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Palette, null, tint = Sp.Accent)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(tr("Tema dan palet warna", "Theme and colour palette"))
            Text(appearanceSummary(settings), style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Sp.TextMuted)
    }
}

/** "Tampilan": the theme (how light) and the palette (which colour) are chosen apart, then everything else about how Nocturne looks. */
@Composable
fun AppearanceScreen(nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val settings = local.settings
    Column(Modifier.fillMaxSize().smoothVerticalScroll().padding(bottom = 24.dp)) {
        Column(Modifier.widthIn(max = 760.dp)) {
            Row(Modifier.padding(start = 6.dp, top = 32.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
                Text(tr("Tampilan", "Appearance"), style = dev.spooteer.ui.desktop.display(38.sp), modifier = Modifier.padding(start = 4.dp))
            }
            fun change(f: (dev.spooteer.data.local.AppSettings) -> dev.spooteer.data.local.AppSettings) = c.store.update { s -> s.copy(settings = f(s.settings)) }
            Text(tr("Tema", "Theme"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
            ThemePicker(settings, ::change, Modifier.padding(horizontal = 12.dp))
            Spacer(Modifier.height(8.dp))
            Section(tr("Palet warna", "Colour palette"))
            PalettePicker(settings, ::change, Modifier.padding(horizontal = 16.dp))

            Section(tr("Latar dan pemutar", "Background and player"))
            val hasBackground = settings.customBackground != 0L
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                val preview by CustomBackground.remember(settings.customBackground, lite = true)
                Box(
                    Modifier.size(width = 112.dp, height = 63.dp).clip(RoundedCornerShape(10.dp)).background(Sp.Card),
                    contentAlignment = Alignment.Center,
                ) {
                    preview?.let {
                        androidx.compose.foundation.Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } ?: Icon(Icons.Default.Image, null, tint = Sp.TextMuted)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Latar belakang", "Background"))
                    Text(tr("Gambar sendiri di belakang semua halaman", "Your own picture behind every page"), style = MaterialTheme.typography.bodySmall)
                    Row {
                        TextButton(onClick = {
                            val file = pickImage(tr("Pilih gambar latar belakang", "Choose a background picture")) ?: return@TextButton
                            c.appScope.launch {
                                val ok = CustomBackground.saveFile(context, file)
                                if (ok) c.store.update { s -> s.copy(settings = s.settings.copy(customBackground = System.currentTimeMillis())) }
                                Toasts.show(if (ok) tr("Latar belakang dipasang", "Background set") else tr("Gambar tidak bisa dibuka", "Couldn't open that picture"))
                            }
                        }) { Text(if (hasBackground) tr("Ganti", "Change") else tr("Pilih gambar", "Choose picture"), color = Sp.Accent) }
                        if (hasBackground) TextButton(onClick = {
                            CustomBackground.clear(context)
                            c.store.update { s -> s.copy(settings = s.settings.copy(customBackground = 0)) }
                        }) { Text(tr("Hapus", "Remove"), color = Sp.TextDim) }
                    }
                }
            }
            if (hasBackground) {
                var dim by remember(settings.backgroundDim) { mutableStateOf(settings.backgroundDim) }
                Text(
                    tr("Gelapkan gambar: ", "Darken picture: ") + "${(dim * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, top = 6.dp),
                )
                Slider(
                    value = dim, onValueChange = { dim = it }, valueRange = 0f..0.85f,
                    onValueChangeFinished = { c.store.update { s -> s.copy(settings = s.settings.copy(backgroundDim = dim)) } },
                    colors = SliderDefaults.colors(thumbColor = Sp.Accent, activeTrackColor = Sp.Accent),
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            Spacer(Modifier.height(8.dp))
            SwitchRow(
                tr("Klik lirik untuk lompat", "Click lyrics to jump"),
                tr("Klik satu baris lirik untuk memutar dari situ", "Click a lyric line to play from there"),
                settings.tapLyricsToSeek,
            ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(tapLyricsToSeek = on)) } }
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                tr("Tombol putar/jeda di cover", "Play/pause on the cover"),
                tr("Di lirik layar penuh", "In full-screen lyrics"),
                settings.lyricsCoverPlayPause,
            ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(lyricsCoverPlayPause = on)) } }
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                tr("Mode ringan", "Lite mode"),
                tr("Animasi lebih sedikit, untuk laptop yang kurang kuat", "Fewer animations, for slower laptops"),
                c.isLiteMode(settings),
            ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(liteMode = on)) } }
        }
    }
}
