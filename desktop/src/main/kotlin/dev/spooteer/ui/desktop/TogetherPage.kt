package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.together.ListenNote
import dev.spooteer.data.together.ListenTogether
import dev.spooteer.data.together.TogetherEnd
import dev.spooteer.data.together.TogetherState
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.screens.shareText
import dev.spooteer.ui.screens.textEntry
import dev.spooteer.ui.theme.Sp

/** "Dengar bersama": open a session or join one with a code, with friends on phones and laptops. */
@Composable
fun TogetherPage(player: PlayerController) {
    val together = LocalContext.current.container.together
    val state by together.state.collectAsStateWithLifecycle()
    TogetherContent(state, onHost = { together.host(player) }, onJoin = { together.join(it, player) }, onStop = { together.stop() })
}

@Composable
fun TogetherContent(state: TogetherState, onHost: () -> Unit, onJoin: (String) -> Unit, onStop: () -> Unit) {
    Column(Modifier.fillMaxSize().smoothVerticalScroll().padding(start = 40.dp, end = 40.dp, top = 32.dp, bottom = 64.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        PageTitle(
            tr("Dengar bersama", "Listen together"),
            tr("Lagu yang sama, di detik yang sama. Semua orang di sesi bisa memilih lagu.", "The same song at the same moment. Everyone in the session can pick the music."),
            Modifier.widthIn(max = 920.dp),
        )
        when (state) {
            is TogetherState.Hosting -> Hosting(state, onStop)
            is TogetherState.Listening -> Listening(state, onStop)
            else -> Start((state as? TogetherState.Ended)?.why, onHost, onJoin)
        }
        Text(
            tr(
                "Musik diputar dari perangkat masing-masing. Yang dikirim hanya info lagu, antrean, dan posisinya, lewat server gratis ntfy.sh. " +
                    "Siapa pun yang tahu kodenya bisa ikut dan mengganti lagu, jadi bagikan hanya ke teman.",
                "Each device streams the music itself. Only the songs, the queue and the position are shared, through the free ntfy.sh server. " +
                    "Anyone with the code can join and change the music, so share it only with friends.",
            ),
            fontSize = 12.sp, lineHeight = 18.sp, color = Dk.Dim, modifier = Modifier.widthIn(max = 640.dp),
        )
    }
}

@Composable
private fun Start(ended: TogetherEnd?, onHost: () -> Unit, onJoin: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    val valid = ListenTogether.isValidCode(code)
    ended?.let { Text(it.text(), fontSize = 14.sp, color = Sp.Text) }
    Row(Modifier.widthIn(max = 920.dp).fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Text(tr("Buat sesi", "Start a session"), style = display(20.sp), color = Sp.Text)
            Text(tr("Kamu mendapat kode 6 huruf untuk dibagikan. Teman bisa ikut dari HP atau laptop.", "You get a 6-letter code to share. Friends can join from a phone or a laptop."),
                fontSize = 13.sp, lineHeight = 19.sp, color = Dk.Dim, modifier = Modifier.padding(top = 6.dp).weight(1f))
            Spacer(Modifier.height(18.dp))
            DkButton(tr("Buat sesi", "Start session"), onHost, Modifier.fillMaxWidth(), kind = BtnKind.PRIMARY, height = 46.dp)
        }
        Panel(Modifier.weight(1f).fillMaxHeight()) {
            Text(tr("Gabung sesi", "Join a session"), style = display(20.sp), color = Sp.Text)
            Text(tr("Masukkan kode dari temanmu. Lagu yang sedang kamu putar akan diganti.", "Enter the code from your friend. It replaces what you are playing."),
                fontSize = 13.sp, lineHeight = 19.sp, color = Dk.Dim, modifier = Modifier.padding(top = 6.dp).weight(1f))
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val label = tr("Kode sesi", "Session code")
                Box(
                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(13.dp)).background(Dk.Window).border(1.dp, Dk.Line, RoundedCornerShape(13.dp)).padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val style = TextStyle(color = Sp.Text, fontSize = 18.sp, fontFamily = InterFont, fontWeight = FontWeight.SemiBold, letterSpacing = 4.sp)
                    if (code.isEmpty()) Text("ABC234", style = style, color = Dk.Muted)
                    BasicTextField(
                        code, { code = ListenTogether.normalize(it) }, singleLine = true, textStyle = style, cursorBrush = SolidColor(Sp.Accent),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label }.textEntry().onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown || (e.key != Key.Enter && e.key != Key.NumPadEnter)) return@onPreviewKeyEvent false
                            if (valid) onJoin(code)
                            true
                        },
                    )
                }
                DkButton(tr("Gabung", "Join"), { onJoin(code) }, enabled = valid, height = 46.dp)
            }
        }
    }
}

@Composable
private fun Hosting(s: TogetherState.Hosting, onStop: () -> Unit) {
    val context = LocalContext.current
    Panel(Modifier.widthIn(max = 920.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Kode sesi", "Session code"), fontSize = 13.sp, color = Dk.Dim)
                SelectionContainer {
                    Text(s.code.chunked(3).joinToString(" "), fontFamily = InterFont, fontWeight = FontWeight.SemiBold, fontSize = 44.sp, letterSpacing = 5.sp, color = Sp.Text)
                }
                Status(
                    s.connected,
                    when {
                        !s.connected -> tr("Menghubungkan…", "Connecting…")
                        s.listeners == 0 -> tr("Menunggu teman bergabung", "Waiting for friends")
                        else -> tr("${s.listeners} teman bergabung", if (s.listeners == 1) "1 friend joined" else "${s.listeners} friends joined")
                    },
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(IntrinsicSize.Max)) {
                DkButton(tr("Salin undangan", "Copy invite"), { shareText(context, invite(s.code)) }, Modifier.fillMaxWidth(), icon = Icons.Default.ContentCopy, kind = BtnKind.PRIMARY)
                DkButton(tr("Akhiri sesi", "End session"), onStop, Modifier.fillMaxWidth(), kind = BtnKind.DANGER)
            }
        }
    }
    Text(tr("Putar lagu dan atur antrean seperti biasa. Teman yang bergabung juga bisa mengganti lagu, menjeda, dan menambah antrean.",
        "Play music and arrange the queue as usual. Friends who joined can change songs, pause and add to the queue too."),
        fontSize = 13.sp, lineHeight = 19.sp, color = Dk.Dim, modifier = Modifier.widthIn(max = 640.dp))
}

@Composable
private fun Listening(s: TogetherState.Listening, onStop: () -> Unit) {
    Panel(Modifier.widthIn(max = 920.dp).fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Status(s.connected, if (s.connected) tr("Terhubung ke sesi ${s.code}", "Connected to session ${s.code}") else tr("Menghubungkan ke sesi ${s.code}…", "Connecting to session ${s.code}…"))
                if (s.people > 0) Text(tr("${s.people + 1} orang mendengarkan", "${s.people + 1} people listening"), fontSize = 13.sp, color = Dk.Dim, modifier = Modifier.padding(top = 4.dp))
            }
            DkButton(tr("Keluar dari sesi", "Leave session"), onStop, kind = BtnKind.DANGER)
        }
        Spacer(Modifier.height(20.dp))
        val t = s.track
        if (t == null) Text(tr("Belum ada lagu. Putar satu, dan semua orang ikut mendengarnya.", "No music yet. Play a song and everyone hears it."), fontSize = 14.sp, color = Sp.Text)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            CoverArt(t.artworkUrl, 64.dp, shape = RoundedCornerShape(12.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(t.artistLine, fontSize = 13.sp, color = Dk.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        s.note?.let { Text(it.text(), fontSize = 13.sp, color = Sp.Text, modifier = Modifier.padding(top = 14.dp)) }
    }
    Text(
        if (s.canControl) tr("Lagu, jeda, posisi, dan antrean yang kamu ubah berlaku untuk semua orang di sesi ini.", "Songs, pauses, seeks and queue changes you make apply to everyone in this session.")
        else tr("Temanmu memakai Nocturne versi lama, jadi hanya dia yang bisa memilih lagu.", "Your friend has an older Nocturne, so only they can pick the music."),
        fontSize = 13.sp, lineHeight = 19.sp, color = Dk.Dim, modifier = Modifier.widthIn(max = 640.dp),
    )
}

@Composable
private fun Status(on: Boolean, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (on) Color(0xFF3DDC84) else Dk.Muted))
        Spacer(Modifier.width(9.dp))
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Sp.Text)
    }
}

@Composable
private fun Panel(modifier: Modifier, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(Dk.Panel).border(1.dp, Dk.Edge, shape).padding(24.dp), content = content)
}

private fun invite(code: String) = dev.spooteer.data.together.TogetherTexts.invite(code)
private fun TogetherEnd.text() = dev.spooteer.data.together.TogetherTexts.of(this)
private fun ListenNote.text() = dev.spooteer.data.together.TogetherTexts.of(this)
