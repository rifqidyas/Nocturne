package dev.spooteer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.R
import dev.spooteer.data.recognize.IdentifyState
import dev.spooteer.data.recognize.RecognizedSong
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp

/** What the icon, the notification and the "Kenali musik" screen say. */
fun IdentifyState.text(): String = when (this) {
    IdentifyState.Off -> ""
    IdentifyState.Ready -> tr("Ketuk ikon Nocturne untuk mengenali lagu.", "Tap the Nocturne icon to identify a song.")
    IdentifyState.Waiting -> tr("Menunggu suara. Putar lagunya.", "Waiting for sound. Play the song.")
    is IdentifyState.Listening ->
        if (mic) tr("Mendengarkan lewat mikrofon… ${seconds.toInt()} dtk", "Listening with the microphone… ${seconds.toInt()} s")
        else tr("Mendengarkan… ${seconds.toInt()} dtk", "Listening… ${seconds.toInt()} s")
    is IdentifyState.Found -> "${song.title} · ${song.artist}"
    is IdentifyState.Problem -> when (kind) {
        IdentifyState.Problem.Kind.NOT_FOUND -> tr("Lagunya tidak dikenali. Ketuk ikon untuk mencoba lagi.", "Couldn't identify it. Tap the icon to try again.")
        IdentifyState.Problem.Kind.NOT_FOUND_MIC -> tr("Lagunya tidak dikenali. Aplikasi itu hanya bisa didengar lewat mikrofon, jadi pakai speaker HP.", "Couldn't identify it. That app can only be heard with the microphone, so use the phone's speaker.")
        IdentifyState.Problem.Kind.NOTHING_PLAYS -> tr("Belum ada yang diputar di HP ini. Putar lagunya, lalu ketuk ikon.", "Nothing plays on this phone yet. Play the song, then tap the icon.")
        IdentifyState.Problem.Kind.NO_SOUND -> tr("Suaranya tidak terdengar. Pakai speaker HP, bukan headset.", "There is no sound to hear. Use the phone's speaker, not headphones.")
        IdentifyState.Problem.Kind.BUSY -> tr("Layanan pengenal lagu sedang sibuk. Coba lagi sebentar lagi.", "The recognition service is busy. Try again in a moment.")
        IdentifyState.Problem.Kind.OFFLINE -> tr("Tidak ada koneksi internet. Coba lagi.", "No internet connection. Try again.")
    }
}

/**
 * The small Nocturne icon over other apps while "Kenali musik" runs in the background, with what
 * it has to say next to it ([talking]). [onRight]: it sits at the right edge of the screen.
 */
@Composable
fun IdentifyBubble(state: IdentifyState, onRight: Boolean, talking: Boolean, calm: Boolean, onTap: () -> Unit, onPlay: (RecognizedSong) -> Unit, onOpen: () -> Unit) {
    // From the top: the icon stays where it is when a taller card opens next to it.
    Row(Modifier.padding(6.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!onRight) Mark(state, calm, onTap)
        if (talking && state != IdentifyState.Off && state != IdentifyState.Ready) {
            val shape = RoundedCornerShape(18.dp)
            Box(Modifier.heightIn(min = 56.dp), contentAlignment = Alignment.Center) { Box(Modifier.shadow(6.dp, shape).clip(shape).background(Sp.Elevated).border(1.dp, Sp.Divider, shape)) {
                if (state is IdentifyState.Found) Result(state.song, onPlay, onOpen)
                else Text(state.text(), color = Sp.Text, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.widthIn(max = 220.dp).padding(horizontal = 14.dp, vertical = 10.dp))
            } }
        }
        if (onRight) Mark(state, calm, onTap)
    }
}

@Composable
private fun Mark(state: IdentifyState, calm: Boolean, onTap: () -> Unit) {
    val busy = state is IdentifyState.Listening || state == IdentifyState.Waiting
    Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
        if (busy && !calm) {
            val t by rememberInfiniteTransition(label = "hearing").animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart), label = "ring")
            Box(Modifier.size(44.dp).graphicsLayer { scaleX = 1f + t * 0.27f; scaleY = 1f + t * 0.27f; alpha = 1f - t }.border(2.dp, Sp.Accent, CircleShape))
        }
        Box(
            Modifier.size(44.dp).shadow(5.dp, CircleShape).clip(CircleShape).background(if (busy) Sp.AccentDark else Sp.Accent).clickable(onClick = onTap),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_wave_mark), if (busy) tr("Berhenti mendengarkan", "Stop listening") else tr("Kenali musik", "Identify music"),
                tint = Sp.OnAccent, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun Result(song: RecognizedSong, onPlay: (RecognizedSong) -> Unit, onOpen: () -> Unit) {
    Column(Modifier.width(232.dp).padding(12.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
            CoverArt(song.artworkUrl, 48.dp, shape = RoundedCornerShape(10.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, color = Sp.Text, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = Sp.TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { onPlay(song) }, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
        ) {
            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(tr("Putar di Nocturne", "Play in Nocturne"), maxLines = 1)
        }
    }
}

/** On the "Kenali musik" screen: switches the icon on and off. */
@Composable
fun IdentifyElsewhereCard(state: IdentifyState, onStart: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val on = state != IdentifyState.Off
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Sp.Card).padding(18.dp)) {
        Text(tr("Lagu di aplikasi lain", "Songs in other apps"), style = MaterialTheme.typography.titleMedium)
        Text(
            if (on) state.text() + "\n" + tr("Seret ikonnya ke tanda × di bawah layar untuk mematikan.", "Drag the icon to the × at the bottom of the screen to switch it off.")
            else tr("Kenali lagu dari video di Instagram, TikTok, dan lainnya. Ikon kecil Nocturne tampil di atas aplikasi itu selama fitur ini menyala.",
                "Identify songs in videos on Instagram, TikTok and others. A small Nocturne icon shows on top of the app while this is on."),
            style = MaterialTheme.typography.bodySmall, color = Sp.TextDim, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        if (on) OutlinedButton(onClick = onStop, shape = CircleShape, modifier = Modifier.fillMaxWidth()) { Text(tr("Matikan", "Switch off")) }
        else {
            Button(onClick = onStart, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent)) { Text(tr("Nyalakan", "Switch on")) }
            Text(
                tr("Android akan menanyakan izin merekam layar, karena suara aplikasi lain termasuk di dalamnya. Nocturne hanya mendengarkan suaranya dan tidak menyimpan apa pun. " +
                    "Kalau kamu menolak, mikrofon yang dipakai.",
                    "Android will ask about recording the screen, because that covers the sound of other apps. Nocturne only listens to the sound and saves nothing. " +
                        "If you decline, it uses the microphone."),
                style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted, modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
