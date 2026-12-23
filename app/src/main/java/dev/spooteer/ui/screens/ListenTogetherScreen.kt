package dev.spooteer.ui.screens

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
import dev.spooteer.data.together.TogetherTexts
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
                        Text(TogetherTexts.of(s.why), color = Sp.Text, modifier = Modifier.padding(bottom = 12.dp))
                    }
                    // Start a session.
                    Card {
                        Text(tr("Buat sesi", "Start a session"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            tr("Kamu dan temanmu mendengar lagu yang sama, di detik yang sama. Semua orang di sesi bisa memilih lagu, dari HP atau laptop.",
                                "You and your friends hear the same song at the same moment. Everyone in the session can pick the music, on a phone or a laptop."),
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
                        Text(tr("Masukkan 6 huruf kode dari temanmu. Lagu yang sedang kamu putar akan diganti.", "Enter the 6-letter code from your friend. It replaces what you are playing."),
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                        val valid = ListenTogether.isValidCode(code)
                        OutlinedTextField(
                            value = code, onValueChange = { code = ListenTogether.normalize(it) },
                            singleLine = true, placeholder = { Text("ABC234") },
                            textStyle = MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 6.sp, textAlign = TextAlign.Center),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { if (valid) together.join(code, player) }),
                            shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().textEntry(),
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
                    "Musik diputar dari perangkat masing-masing. Yang dikirim hanya info lagu, antrean, dan posisinya, lewat server gratis ntfy.sh. " +
                        "Siapa pun yang tahu kodenya bisa ikut dan mengganti lagu, jadi bagikan hanya ke teman.",
                    "Each device streams the music itself. Only the songs, the queue and the position are shared, through the free ntfy.sh server. " +
                        "Anyone with the code can join and change the music, so share it only with friends.",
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
            .background(Brush.linearGradient(listOf(Sp.tile(0xFF1E5FA8), Sp.tile(0xFF2F86D0)))).padding(20.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Text(tr("Kode sesi", "Session code"), color = Color.White.copy(alpha = 0.8f))
            Text(s.code.chunked(3).joinToString(" "), color = Color.White, fontSize = 40.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace, letterSpacing = 4.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    !s.connected -> tr("Menghubungkan…", "Connecting…")
                    s.listeners == 0 -> tr("Menunggu teman bergabung…", "Waiting for friends…")
                    else -> tr("${s.listeners} teman bergabung", if (s.listeners == 1) "1 friend joined" else "${s.listeners} friends joined")
                },
                color = Color.White,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        shareText(context, TogetherTexts.invite(s.code))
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
        tr("Putar lagu dan atur antrean seperti biasa. Teman yang bergabung juga bisa mengganti lagu, menjeda, dan menambah antrean.",
            "Play music and arrange the queue as usual. Friends who joined can change songs, pause and add to the queue too."),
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
        if (s.people > 0) Text(tr("${s.people + 1} orang mendengarkan", "${s.people + 1} people listening"),
            style = MaterialTheme.typography.bodySmall, color = Sp.TextDim, modifier = Modifier.padding(start = 18.dp, top = 2.dp))
        Spacer(Modifier.height(14.dp))
        val t = s.track
        if (t != null) Row(verticalAlignment = Alignment.CenterVertically) {
            CoverArt(t.artworkUrl, 56.dp, shape = RoundedCornerShape(10.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                Text(t.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            }
        } else Text(tr("Belum ada lagu. Putar satu, dan semua orang ikut mendengarnya.", "No music yet. Play a song and everyone hears it."), color = Sp.TextDim)
        s.note?.let { Text(TogetherTexts.of(it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp)) }
        Text(
            if (s.canControl) tr("Lagu, jeda, posisi, dan antrean yang kamu ubah berlaku untuk semua orang di sesi ini.", "Songs, pauses, seeks and queue changes you make apply to everyone in this session.")
            else tr("Temanmu memakai Nocturne versi lama, jadi hanya dia yang bisa memilih lagu.", "Your friend has an older Nocturne, so only they can pick the music."),
            style = MaterialTheme.typography.bodySmall, color = Sp.TextDim, modifier = Modifier.padding(top = 12.dp),
        )
        Spacer(Modifier.height(14.dp))
        OutlinedButton(onClick = onLeave, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(tr("Keluar dari sesi", "Leave session")) }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Sp.Card).padding(18.dp)) { content() }
}
