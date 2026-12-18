package dev.spooteer.ui.screens

import dev.spooteer.ui.components.ThemePicker
import dev.spooteer.ui.components.PalettePicker
import dev.spooteer.ui.components.appearanceSummary
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Palette
import androidx.compose.foundation.clickable
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import dev.spooteer.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.BuildConfig
import dev.spooteer.container
import dev.spooteer.data.ytmusic.YtmAccountState
import dev.spooteer.i18n.AppLanguage
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.ThemeMode
import dev.spooteer.ui.theme.title
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Image

@Composable
fun SettingsScreen(nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val settings = local.settings
    var confirmDelete by remember { mutableStateOf(false) }
    var ytmWarning by remember { mutableStateOf(false) }
    val ytm by c.ytmAccount.state.collectAsStateWithLifecycle()
    var usedBytes by remember { mutableStateOf(c.downloads.usedBytes()) }
    // Google accounts already on the phone: pick one, Google's page opens with it filled in.
    val picker = rememberGoogleAccountPicker { email -> nav.navigate("ytm-login?email=${Uri.encode(email.orEmpty())}") }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = BottomChromePadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
            Text(tr("Pengaturan", "Settings"), style = MaterialTheme.typography.titleLarge)
        }

        Section(tr("Akun & impor", "Account & import"))
        // Nocturne account: playlists and liked songs synced with Windows.
        NocturneAccountCard(Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp))
        // Two cards side by side: YouTube Music sign-in, and Spotify import by link.
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val signedIn = ytm as? YtmAccountState.SignedIn
            ServiceCard(
                title = "YouTube Music",
                subtitle = signedIn?.let { it.name ?: tr("Sudah masuk", "Signed in") } ?: tr("Belum masuk", "Not signed in"),
                photo = signedIn?.photoUrl,
                icon = Icons.Default.SmartDisplay,
                colors = listOf(Sp.tile(0xFFB3261E), Sp.tile(0xFFD25550)),
                action = if (signedIn != null) tr("Keluar", "Sign out") else "Login",
                primary = signedIn == null,
                modifier = Modifier.weight(1f),
            ) {
                if (signedIn == null) ytmWarning = true
                else c.appScope.launch {
                    c.ytmAccount.signOut()
                    c.youtubeMusic.invalidatePersonalCache()
                    Toast.makeText(context, tr("Keluar dari YouTube Music", "Signed out of YouTube Music"), Toast.LENGTH_SHORT).show()
                }
            }
            val imported = local.playlists.count { it.source == "Spotify" }
            ServiceCard(
                title = "Spotify",
                subtitle = if (imported > 0) tr("$imported playlist diimpor", "$imported playlists imported") else tr("Impor lewat link", "Import by link"),
                photo = null,
                icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                colors = listOf(Sp.tile(0xFF16808C), Sp.tile(0xFF3A9FD8)),
                action = tr("Impor", "Import"),
                primary = true,
                modifier = Modifier.weight(1f),
            ) { nav.navigate("import") }
        }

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
        SwitchRow(tr("Kualitas tinggi", "High quality"), tr("Lebih boros kuota", "Uses more data"), settings.highQuality) { on ->
            c.store.update { s -> s.copy(settings = s.settings.copy(highQuality = on)) }
        }
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            tr("Lirik latin (romanisasi)", "Romanized lyrics"),
            tr("Korea, Jepang, dan China", "Korean, Japanese and Chinese"),
            settings.romanizeLyrics,
        ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(romanizeLyrics = on)) } }

        Section(tr("Penyimpanan", "Storage"))
        Text(
            tr("Unduhan: ", "Downloads: ") + Formatter.formatShortFileSize(context, usedBytes) + " • " +
                tr("${local.downloaded.size} lagu", "${local.downloaded.size} songs"),
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp),
        )
        Row(Modifier.padding(16.dp)) {
            OutlinedButton(onClick = { confirmDelete = true }) { Text(tr("Hapus semua unduhan", "Delete all downloads")) }
            Spacer(Modifier.padding(4.dp))
            OutlinedButton(onClick = {
                c.clearStreamCache()
                Toast.makeText(context, tr("Cache streaming dibersihkan", "Streaming cache cleared"), Toast.LENGTH_SHORT).show()
            }) { Text(tr("Bersihkan cache", "Clear cache")) }
        }

        Section(tr("Bantuan", "Help"))
        dev.spooteer.ui.components.LogRow(dev.spooteer.data.log.AppLog.book) { nav.navigate("log") }

        Section(tr("Tentang", "About"))
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            // The app icon itself (same layers as the launcher icon).
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))) {
                androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize())
                androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.matchParentSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f })
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Nocturne", style = MaterialTheme.typography.titleMedium)
                Text(tr("Versi ", "Version ") + BuildConfig.VERSION_NAME, style = MaterialTheme.typography.bodySmall)
            }
            // Manual update check (the app also checks by itself when it opens).
            val updater = context.container.updater
            val update by updater.state.collectAsStateWithLifecycle()
            TextButton(onClick = {
                if (update is dev.spooteer.data.update.UpdateState.Available || update is dev.spooteer.data.update.UpdateState.Downloading ||
                    update is dev.spooteer.data.update.UpdateState.Ready
                ) updater.dialogOpen.value = true
                else updater.check(manual = true)
            }) {
                Text(
                    when (update) {
                        dev.spooteer.data.update.UpdateState.Checking -> tr("Memeriksa…", "Checking…")
                        is dev.spooteer.data.update.UpdateState.Available,
                        is dev.spooteer.data.update.UpdateState.Ready -> tr("Update tersedia", "Update available")
                        is dev.spooteer.data.update.UpdateState.Downloading -> tr("Mengunduh…", "Downloading…")
                        else -> tr("Cek pembaruan", "Check for updates")
                    },
                    color = Sp.Accent,
                )
            }
        }
        Text(
            tr(
                "Nocturne adalah pemutar musik tanpa iklan. Lagu, video, dan beranda diambil dari YouTube Music, lirik dari LRCLib. " +
                    "Kamu bisa membuat playlist sendiri, mengimpor playlist Spotify lewat link, mengunduh lagu untuk diputar offline, " +
                    "dan mengenali lagu yang sedang terdengar di sekitarmu.",
                "Nocturne is an ad-free music player. Songs, videos and Home come from YouTube Music, lyrics from LRCLib. " +
                    "Make your own playlists, import Spotify playlists by link, download songs to play offline, " +
                    "and identify music playing around you.",
            ),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
        )
        Text(
            tr("Aplikasi tidak resmi, tidak berafiliasi dengan YouTube, Spotify, atau Shazam.",
                "Unofficial app, not affiliated with YouTube, Spotify or Shazam."),
            style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
        )
        Spacer(Modifier.height(24.dp))
    }

    // Risks first, then the account picker and Google's own login page.
    if (ytmWarning) AlertDialog(
        onDismissRequest = { ytmWarning = false },
        title = { Text(tr("Sebelum masuk", "Before you sign in")) },
        text = {
            Text(
                tr(
                    "• Login di halaman resmi Google; Nocturne tidak melihat password-mu.\n" +
                        "• Sesi akun disimpan terenkripsi di HP ini.\n" +
                        "• Cara tidak resmi: Google bisa meminta login ulang.",
                    "• You sign in on Google's own page; Nocturne never sees your password.\n" +
                        "• The session is stored encrypted on this phone.\n" +
                        "• Unofficial: Google may ask you to sign in again.",
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                ytmWarning = false
                // No Google account on the phone (or picker unavailable): open the page without one.
                runCatching { picker.launch(googleAccountPickerIntent()) }.onFailure { nav.navigate("ytm-login?email=") }
            }) { Text(tr("Saya mengerti, lanjut", "I understand, continue")) }
        },
        dismissButton = { TextButton(onClick = { ytmWarning = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Hapus semua unduhan?", "Delete all downloads?")) },
        text = { Text(tr("Lagu yang diunduh tidak bisa diputar offline lagi sampai diunduh ulang.", "Downloaded songs won't play offline until you download them again.")) },
        confirmButton = {
            TextButton(onClick = {
                c.downloads.removeAll(); confirmDelete = false; usedBytes = 0
            }) { Text(tr("Hapus", "Delete"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

/** A service tile: round logo (or your account photo), name, status, and one pill button. */
@Composable
private fun ServiceCard(
    title: String, subtitle: String, photo: String?, icon: ImageVector, colors: List<Color>,
    action: String, primary: Boolean, modifier: Modifier, onAction: () -> Unit,
) {
    Column(
        modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(Sp.Card).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(Brush.linearGradient(colors)), contentAlignment = Alignment.Center) {
            if (photo != null) coil3.compose.AsyncImage(photo, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(icon, null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        Spacer(Modifier.weight(1f).height(12.dp))
        if (primary) Button(
            onClick = onAction, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
        ) { Text(action) }
        else OutlinedButton(onClick = onAction, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(action) }
    }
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

/** "Log aktivitas dan error": to see what went wrong, and to share it when asking for help. */
@Composable
fun LogScreen(nav: NavHostController) {
    val context = LocalContext.current
    val book = dev.spooteer.data.log.AppLog.book ?: return
    dev.spooteer.ui.components.LogPage(
        book, tr("Bagikan", "Share"), { shareLog(context, book) },
        header = {
            Row(Modifier.statusBarsPadding(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
                Text(tr("Log aktivitas", "Activity log"), style = MaterialTheme.typography.titleLarge)
            }
        },
    ) { content ->
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = BottomChromePadding), content = content)
    }
}

/** "Tampilan": the theme (how light) and the palette (which colour) are chosen apart, then everything else about how Nocturne looks. */
@Composable
fun AppearanceScreen(nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val settings = local.settings
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = BottomChromePadding)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
            Text(tr("Tampilan", "Appearance"), style = MaterialTheme.typography.titleLarge)
        }
        fun change(f: (dev.spooteer.data.local.AppSettings) -> dev.spooteer.data.local.AppSettings) = c.store.update { s -> s.copy(settings = f(s.settings)) }
        Text(tr("Tema", "Theme"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(16.dp))
        ThemePicker(settings, ::change, Modifier.padding(horizontal = 12.dp))
        Spacer(Modifier.height(8.dp))
        Section(tr("Palet warna", "Colour palette"))
        PalettePicker(settings, ::change, Modifier.padding(horizontal = 16.dp))

        // Your own background picture behind every tab and Search.
        Section(tr("Latar dan pemutar", "Background and player"))
        val pickBackground = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) c.appScope.launch {
                val ok = dev.spooteer.ui.theme.CustomBackground.save(context, uri)
                if (ok) c.store.update { s -> s.copy(settings = s.settings.copy(customBackground = System.currentTimeMillis())) }
                Toast.makeText(
                    context,
                    if (ok) tr("Latar belakang dipasang", "Background set") else tr("Gambar tidak bisa dibuka", "Couldn't open that picture"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        val hasBackground = settings.customBackground != 0L
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            val preview by dev.spooteer.ui.theme.CustomBackground.remember(settings.customBackground, lite = true)
            Box(
                Modifier.size(width = 44.dp, height = 98.dp).clip(RoundedCornerShape(10.dp)).background(Sp.Card),
                contentAlignment = Alignment.Center,
            ) {
                preview?.let {
                    androidx.compose.foundation.Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } ?: Icon(Icons.Default.Image, null, tint = Sp.TextMuted)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(tr("Latar belakang", "Background"))
                Text(tr("Gambar sendiri di semua tab, 1080×2400", "Your own picture behind every tab, 1080×2400"), style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton(onClick = {
                        pickBackground.launch(
                            androidx.activity.result.PickVisualMediaRequest(
                                androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
                            ),
                        )
                    }) { Text(if (hasBackground) tr("Ganti", "Change") else tr("Pilih gambar", "Choose picture"), color = Sp.Accent) }
                    if (hasBackground) TextButton(onClick = {
                        dev.spooteer.ui.theme.CustomBackground.clear(context)
                        c.store.update { s -> s.copy(settings = s.settings.copy(customBackground = 0)) }
                    }) { Text(tr("Hapus", "Remove"), color = Sp.TextDim) }
                }
            }
        }
        if (hasBackground) {
            // How dark (light theme: how pale) the picture is behind the text.
            var dim by remember(settings.backgroundDim) { mutableStateOf(settings.backgroundDim) }
            Text(
                tr("Gelapkan gambar: ", "Darken picture: ") + "${(dim * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 16.dp, top = 6.dp),
            )
            androidx.compose.material3.Slider(
                value = dim, onValueChange = { dim = it }, valueRange = 0f..0.85f,
                onValueChangeFinished = { c.store.update { s -> s.copy(settings = s.settings.copy(backgroundDim = dim)) } },
                colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = Sp.Accent, activeTrackColor = Sp.Accent),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        Spacer(Modifier.height(8.dp))
        SwitchRow(
            tr("Geser mini player", "Swipe the mini player"),
            tr("Geser kiri/kanan untuk ganti lagu", "Swipe left/right to change song"),
            settings.miniPlayerSwipe,
        ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(miniPlayerSwipe = on)) } }
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            tr("Ketuk lirik untuk lompat", "Tap lyrics to jump"),
            tr("Ketuk satu baris lirik untuk memutar dari situ", "Tap a lyric line to play from there"),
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
            tr("Sembunyikan status bar", "Hide the status bar"),
            tr("Saat lirik layar penuh", "In full-screen lyrics"),
            settings.hideStatusBarInLyrics,
        ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(hideStatusBarInLyrics = on)) } }
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            tr("Mode ringan", "Lite mode"),
            tr("Untuk HP yang kurang kuat", "For slower phones"),
            c.isLiteMode(settings),
        ) { on -> c.store.update { s -> s.copy(settings = s.settings.copy(liteMode = on)) } }
    }
}
