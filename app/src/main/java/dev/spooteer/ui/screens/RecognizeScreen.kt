package dev.spooteer.ui.screens

import dev.spooteer.data.log.LogArea
import dev.spooteer.data.log.AppLog
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.R
import dev.spooteer.container
import dev.spooteer.data.recognize.MicListener
import dev.spooteer.data.recognize.MicUnavailable
import dev.spooteer.data.recognize.RecognizedSong
import dev.spooteer.data.recognize.RecognizerBusy
import dev.spooteer.data.recognize.SongHearing
import dev.spooteer.data.ytmusic.SearchFilter
import dev.spooteer.i18n.tr
import dev.spooteer.identify.IdentifyService
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.components.IdentifyElsewhereCard
import dev.spooteer.ui.components.pressScale
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface Listen {
    data object Idle : Listen
    data object Listening : Listen
    data class Found(val song: RecognizedSong) : Listen
    data object NotFound : Listen
    data class Failed(val message: String) : Listen
}

/** "Kenali musik": tap, let the phone hear the song for a few seconds, see what it is. */
@Composable
fun RecognizeScreen(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val past = c.store.state.collectAsStateWithLifecycle().value.recognized
    var state by remember { mutableStateOf<Listen>(Listen.Idle) }
    var heard by remember { mutableFloatStateOf(0f) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun start() {
        // Nocturne's own music would be "heard" instead of the song around you.
        player.pause()
        heard = 0f
        state = Listen.Listening
        job?.cancel()
        job = scope.launch {
            val result = runCatching { MicListener(c.recognizer).listen { heard = it } }.onSuccess { r ->
                when (r) {
                    is SongHearing.Result.Found -> AppLog.info(LogArea.RECOGNIZE, tr("Lagu dikenali: ", "Song recognized: ") + r.song.title)
                    SongHearing.Result.NotFound -> AppLog.info(LogArea.RECOGNIZE, tr("Lagu tidak dikenali", "Song not recognized"))
                    SongHearing.Result.Silent -> AppLog.warn(LogArea.RECOGNIZE, tr("Mikrofon tidak mendengar suara", "The microphone heard nothing"))
                }
            }.onFailure { AppLog.error(LogArea.RECOGNIZE, tr("Kenali musik gagal", "Recognizing failed"), it) }.fold(
                onSuccess = { r ->
                    when (r) {
                        is SongHearing.Result.Found -> { c.store.addRecognized(r.song); Listen.Found(r.song) }
                        SongHearing.Result.NotFound -> Listen.NotFound
                        SongHearing.Result.Silent -> Listen.Failed(tr("Mikrofon tidak mendengar suara apa pun. Periksa apakah mikrofon dimatikan di panel cepat HP.", "The microphone hears nothing. Check that it isn't switched off in the quick settings."))
                    }
                },
                onFailure = { e ->
                    Listen.Failed(
                        when (e) {
                            is kotlinx.coroutines.CancellationException -> throw e // stopped, maybe started again meanwhile
                            is MicUnavailable, is SecurityException -> tr("Mikrofon tidak bisa dipakai. Tutup aplikasi lain yang memakai mikrofon.", "The microphone isn't available. Close other apps using it.")
                            is RecognizerBusy -> tr("Layanan pengenal lagu sedang sibuk. Coba lagi sebentar lagi.", "The recognition service is busy. Try again in a moment.")
                            else -> tr("Tidak ada koneksi internet. Coba lagi.", "No internet connection. Try again.")
                        },
                    )
                },
            )
            state = result
        }
    }
    var micBlocked by remember { mutableStateOf(false) }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // After "Don't allow" twice Android no longer asks: only its settings page can change it.
        micBlocked = !granted && activityOf(context)?.let { !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.RECORD_AUDIO) } == true
        if (granted) start()
        else Toast.makeText(context, tr("Izin mikrofon dibutuhkan untuk mengenali lagu", "Microphone permission is needed to recognize songs"), Toast.LENGTH_LONG).show()
    }
    fun tap() {
        if (state == Listen.Listening) { job?.cancel(); state = Listen.Idle; return }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    // ---- Songs in other apps: icon on top of them, microphone, then Android's question about their sound.
    val elsewhere by c.identify.collectAsStateWithLifecycle()
    fun goElsewhere(answer: Intent?) {
        job?.cancel(); if (state == Listen.Listening) state = Listen.Idle
        player.pause()
        IdentifyService.start(context, answer)
        Toast.makeText(context, tr("Buka aplikasi yang memutar lagunya", "Open the app that plays the song"), Toast.LENGTH_LONG).show()
        // Back to the app you came from.
        activityOf(context)?.moveTaskToBack(true)
    }
    val askSound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> goElsewhere(r.data.takeIf { r.resultCode == Activity.RESULT_OK }) }
    fun afterMic() {
        val screens = context.getSystemService(MediaProjectionManager::class.java)
        val question = when {
            screens == null || Build.VERSION.SDK_INT < 29 -> null
            // The whole phone, not one app: the song may play in any of them.
            Build.VERSION.SDK_INT >= 34 -> screens.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else -> screens.createScreenCaptureIntent()
        }
        if (question == null || runCatching { askSound.launch(question) }.isFailure) goElsewhere(null)
    }
    val askMicElsewhere = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        micBlocked = !granted && activityOf(context)?.let { !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.RECORD_AUDIO) } == true
        if (granted) afterMic()
        else Toast.makeText(context, tr("Izin mikrofon dibutuhkan untuk mengenali lagu", "Microphone permission is needed to recognize songs"), Toast.LENGTH_LONG).show()
    }
    fun afterIcon() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) afterMic()
        else askMicElsewhere.launch(Manifest.permission.RECORD_AUDIO)
    }
    val askIcon = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (IdentifyService.canShowIcon(context)) afterIcon()
        else Toast.makeText(context, tr("Izinkan Nocturne tampil di atas aplikasi lain, supaya ikonnya terlihat", "Allow Nocturne to show on top of other apps, so its icon can be seen"), Toast.LENGTH_LONG).show()
    }
    fun startElsewhere() {
        if (IdentifyService.canShowIcon(context)) { afterIcon(); return }
        val page = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
        if (runCatching { askIcon.launch(page) }.isFailure) afterIcon()
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = BottomChromePadding)) {
        item(key = "title") {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = Dim.ScreenPad, end = Dim.ScreenPad, top = 16.dp)) {
                Text(tr("Kenali musik", "Identify music"), style = MaterialTheme.typography.headlineMedium)
                Text(
                    tr("Dekatkan HP ke sumber suara lagu, lalu ketuk tombolnya.", "Hold your phone near the music, then tap the button."),
                    style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        item(key = "button") {
            Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ListenButton(listening = state == Listen.Listening, lite = c.isLiteMode(), onTap = ::tap)
                Spacer(Modifier.height(22.dp))
                Text(
                    when (val s = state) {
                        Listen.Idle -> tr("Ketuk untuk mengenali", "Tap to identify")
                        Listen.Listening -> tr("Mendengarkan… ${heard.toInt()} dtk", "Listening… ${heard.toInt()} s")
                        is Listen.Found -> tr("Ketemu!", "Found it!")
                        Listen.NotFound -> tr("Lagunya tidak dikenali. Coba lebih dekat ke sumber suara.", "Couldn't identify it. Try closer to the music.")
                        is Listen.Failed -> s.message
                    },
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 32.dp),
                )
                if (state == Listen.Listening) Text(
                    tr("Ketuk lagi untuk berhenti", "Tap again to stop"),
                    style = MaterialTheme.typography.bodySmall, color = Sp.TextDim, modifier = Modifier.padding(top = 4.dp),
                )
                if (micBlocked && state != Listen.Listening) TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                }) { Text(tr("Izinkan mikrofon di setelan", "Allow the microphone in settings"), color = Sp.Accent) }
            }
        }
        (state as? Listen.Found)?.let { found ->
            item(key = "result") { ResultCard(found.song, onPlay = { playSong(context, player, found.song) }, onSearch = {
                c.pendingSearch.value = "${found.song.title} ${found.song.artist}"
                nav.goToTab("search")
            }) }
        }
        item(key = "elsewhere") {
            IdentifyElsewhereCard(elsewhere, onStart = ::startElsewhere, onStop = { IdentifyService.stop(context) },
                Modifier.padding(start = Dim.ScreenPad, end = Dim.ScreenPad, bottom = 12.dp))
        }
        if (past.isNotEmpty()) item(key = "past-title") {
            Text(tr("Hasil sebelumnya", "Earlier results"), style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = Dim.ScreenPad, top = 12.dp, bottom = 6.dp))
        }
        items(past, key = { "${it.title}|${it.artist}|${it.at}" }) { song ->
            Row(
                Modifier.fillMaxWidth().pressScale { playSong(context, player, song) }.padding(horizontal = Dim.ScreenPad, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(song.artworkUrl, 52.dp, shape = RoundedCornerShape(10.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(song.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = { c.store.removeRecognized(song) }) {
                    Icon(Icons.Default.Close, tr("Hapus dari daftar", "Remove from list"), tint = Sp.TextMuted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Big round button; soft rings pulse out while it's listening (no rings in lite mode). */
@Composable
private fun ListenButton(listening: Boolean, lite: Boolean, onTap: () -> Unit) {
    Box(Modifier.size(230.dp), contentAlignment = Alignment.Center) {
        if (listening && !lite) {
            val pulse = rememberInfiniteTransition(label = "pulse")
            repeat(2) { i ->
                val t by pulse.animateFloat(
                    0f, 1f, infiniteRepeatable(tween(1800, delayMillis = i * 900, easing = LinearEasing), RepeatMode.Restart), label = "ring$i",
                )
                Box(
                    Modifier.size(150.dp).graphicsLayer { scaleX = 1f + t * 0.55f; scaleY = 1f + t * 0.55f; alpha = 1f - t }
                        .border(3.dp, Sp.Accent, CircleShape),
                )
            }
        }
        Box(
            Modifier.size(150.dp).clip(CircleShape).background(if (listening) Sp.AccentDark else Sp.Accent).pressScale(onTap),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_wave_mark), tr("Kenali musik", "Identify music"), tint = Sp.OnAccent, modifier = Modifier.size(78.dp))
        }
    }
}

@Composable
private fun ResultCard(song: RecognizedSong, onPlay: () -> Unit, onSearch: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dim.ScreenPad).clip(RoundedCornerShape(22.dp)).background(Sp.Card).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CoverArt(song.artworkUrl, 180.dp, shape = RoundedCornerShape(18.dp))
        Spacer(Modifier.height(14.dp))
        Text(song.title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(song.artist, style = MaterialTheme.typography.bodyLarge, color = Sp.TextDim, textAlign = TextAlign.Center)
        song.album?.let { Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp)) }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onPlay, shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent)) {
                Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(tr("Putar", "Play"))
            }
            OutlinedButton(onClick = onSearch, shape = CircleShape) {
                Icon(Icons.Default.Search, null); Spacer(Modifier.width(6.dp)); Text(tr("Cari", "Search"))
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

/** Plays the recognized song from YouTube Music (best song result for its title and artist). */
internal fun playSong(context: android.content.Context, player: PlayerController, song: RecognizedSong) {
    val c = context.container
    Toast.makeText(context, tr("Mencari \"${song.title}\"…", "Finding \"${song.title}\"…"), Toast.LENGTH_SHORT).show()
    c.appScope.launch {
        val tracks = runCatching { c.youtubeMusic.search("${song.title} ${song.artist}", SearchFilter.SONGS).tracks }.getOrDefault(emptyList())
        val track = dev.spooteer.data.match.MatchScoring.pick(song.title, song.artist, tracks)
        if (track == null) Toast.makeText(context, tr("Lagu ini tidak ada di YouTube Music", "This song isn't on YouTube Music"), Toast.LENGTH_SHORT).show()
        else player.play(listOf(track))
    }
}
