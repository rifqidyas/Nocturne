package dev.spooteer.ui.screens

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.together.ListenTogether
import dev.spooteer.data.together.TogetherState
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.theme.Sp

/** Round header button; blue while a session is on. */
@Composable
fun TogetherButton(onClick: () -> Unit) {
    val state by LocalContext.current.container.together.state.collectAsStateWithLifecycle()
    val active = state is TogetherState.Hosting || state is TogetherState.Listening
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(if (active) Sp.Accent else Sp.Card).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Groups, tr("Dengar bersama", "Listen together"), tint = if (active) Sp.OnAccent else Sp.Text,
            modifier = Modifier.size(22.dp))
    }
}

/**
 * "Dengar bersama": start a session (friends hear what you play) or join one with a code.
 */
@Composable
fun ListenTogetherScreen(player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val together = context.container.together
    val state by together.state.collectAsStateWithLifecycle()
    var code by rememberSaveable { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(bottom = BottomChromePadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
            Text(tr("Dengar bersama", "Listen together"), style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.padding(horizontal = Dim.ScreenPad)) {
            when (val s = state) {
                is TogetherState.Hosting -> HostingCard(s) { together.stop() }
                is TogetherState.Listening -> ListeningCard(s) { together.stop() }
                else -> {
                    if (s is TogetherState.Ended) {
                        Text(tr("Sesi sudah diakhiri oleh pembuatnya.", "The host ended the session."),
                            color = Sp.TextDim, modifier = Modifier.padding(bottom = 12.dp))
                    }
                    // Start a session.
                    Card {
                        Text(tr("Buat sesi", "Start a session"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            tr("Teman yang bergabung akan mendengar lagu yang sama denganmu, di detik yang sama. Kamu yang memilih lagunya.",
                                "Friends who join hear the same song as you, at the same moment. You pick the music."),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                        )
                        Button(
                            onClick = { together.host(player) }, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                        ) { Text(tr("Buat sesi", "Start session")) }
                    }
                    Spacer(Modifier.height(14.dp))
                    // Join with a code.
                    Card {
                        Text(tr("Gabung sesi", "Join a session"), style = MaterialTheme.typography.titleMedium)
                        Text(tr("Masukkan 6 huruf kode dari temanmu.", "Enter the 6-letter code from your friend."),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                        val valid = ListenTogether.isValidCode(code)
                        OutlinedTextField(
                            value = code, onValueChange = { code = ListenTogether.normalize(it) },
                            singleLine = true, placeholder = { Text("ABC234") },
                            textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, textAlign = TextAlign.Center),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (valid) together.join(code, player) }),
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sp.Accent, cursorColor = Sp.Accent),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(onClick = { together.join(code, player) }, enabled = valid, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                            Text(tr("Gabung", "Join"))
                        }
                    }
                }
            }
            Text(
                tr(
                    "Musik diputar dari HP masing-masing; yang dikirim hanya info lagu dan posisinya, lewat server relay gratis ntfy.sh. " +
                        "Siapa pun yang tahu kodenya bisa ikut, jadi bagikan hanya ke teman.",
                    "Each phone streams the music itself; only the song and its position are shared, through the free ntfy.sh relay. " +
                        "Anyone with the code can join, so share it only with friends.",
                ),
                style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted, modifier = Modifier.padding(top = 18.dp),
            )
        }
    }
}

@Composable
private fun HostingCard(s: TogetherState.Hosting, onEnd: () -> Unit) {
    val context = LocalContext.current
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(Sp.AccentDark, Sp.Accent))).padding(20.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Kode sesi", "Session code"), color = Color.White.copy(alpha = 0.8f))
            Text(s.code.chunked(3).joinToString(" "), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace, letterSpacing = 4.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                if (s.listeners == 0) tr("Menunggu teman bergabung…", "Waiting for friends…")
                else tr("${s.listeners} teman bergabung", "${s.listeners} friends joined"),
                color = Color.White,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        val text = tr("Dengar bareng aku di Nocturne! Buka Beranda → ikon teman → Gabung, lalu masukkan kode: ${s.code}",
                            "Listen with me on Nocturne! Open Home → friends icon → Join, and enter the code: ${s.code}")
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                    },
                    shape = CircleShape, colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Sp.AccentDark),
                ) {
                    Icon(Icons.Default.Share, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(tr("Bagikan kode", "Share code"))
                }
                OutlinedButton(onClick = onEnd, shape = CircleShape) { Text(tr("Akhiri", "End"), color = Color.White) }
            }
        }
    }
    Text(
        tr("Putar lagu seperti biasa: lagu, jeda, dan posisi yang kamu pilih ikut berubah di HP temanmu.",
            "Play music as usual: songs, pauses and seeks follow on your friends' phones."),
        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun ListeningCard(s: TogetherState.Listening, onLeave: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (s.connected) Color(0xFF3DDC84) else Sp.TextMuted))
            Spacer(Modifier.width(8.dp))
            Text(
                if (s.connected) tr("Terhubung ke sesi ${s.code}", "Connected to session ${s.code}")
                else tr("Menghubungkan ke sesi ${s.code}…", "Connecting to session ${s.code}…"),
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Spacer(Modifier.height(14.dp))
        val t = s.track
        if (t != null) Row(verticalAlignment = Alignment.CenterVertically) {
            CoverArt(t.artworkUrl, 56.dp, shape = RoundedCornerShape(10.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(t.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        } else Text(tr("Menunggu lagu dari temanmu…", "Waiting for your friend's music…"), color = Sp.TextDim)
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = onLeave, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(tr("Keluar dari sesi", "Leave session")) }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Sp.Card).padding(18.dp)) { content() }
}
