package dev.spooteer.ui.desktop

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import dev.spooteer.container
import dev.spooteer.desktop.Firewall
import dev.spooteer.data.connect.LinkPeer
import dev.spooteer.data.connect.LinkProtocol
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.SmoothSeekBar
import dev.spooteer.ui.components.formatTime
import dev.spooteer.ui.components.rememberPeerPosition
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The devices button (like Spotify's "Hubungkan ke perangkat"): which device plays, the
 * phones connected now, and "Hubungkan HP" for the QR code. Blue while a phone is connected.
 */
@Composable
fun DevicesButton(player: PlayerController, size: Dp = 32.dp, iconSize: Dp = 18.dp, tint: Color = Dk.Dim) {
    val link = LocalContext.current.container.link
    val peers by link.peers.collectAsStateWithLifecycle()
    val active by link.active.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf(false) }
    val connected = peers.filter { it.connected }
    val color by animateColorAsState(if (connected.isNotEmpty()) Sp.Accent else tint, tween(200), label = "devicesTint")
    Box {
        DkIconButton(Icons.Default.Devices, tr("Perangkat", "Devices"), { open = true }, tint = color, size = size, iconSize = iconSize, selected = open)
        if (connected.isNotEmpty()) Box(Modifier.align(Alignment.TopEnd).offset((-5).dp, 5.dp).size(7.dp).clip(CircleShape).background(Sp.Accent))
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false }, offset = DpOffset(0.dp, 6.dp),
            containerColor = if (Sp.isDark) Sp.shade(0xFF141B25) else Color.White, shape = RoundedCornerShape(16.dp),
        ) {
            Column(Modifier.width(320.dp).padding(horizontal = 6.dp)) {
                Text(tr("Perangkat", "Devices"), color = Sp.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 8.dp))
                DeviceRow(
                    Icons.Default.Computer, tr("Laptop ini", "This computer"),
                    subtitle = when {
                        active == null && ui.isPlaying -> tr("Sedang memutar", "Playing")
                        active == null -> tr("Memutar di sini", "Plays here")
                        else -> tr("Klik untuk memutar di sini", "Click to play here")
                    },
                    selected = active == null, playing = active == null && ui.isPlaying,
                ) {
                    active?.let { link.pullHere(it) }
                    open = false
                }
                connected.forEach { p ->
                    val t = p.state?.track
                    DeviceRow(
                        Icons.Default.PhoneAndroid, p.name,
                        subtitle = if (t != null) "${t.title} · ${t.artistLine}" else tr("Terhubung", "Connected"),
                        selected = active == p.id, playing = p.state?.playing == true,
                    ) {
                        // Music here moves to the phone; otherwise just control what the phone plays.
                        if (ui.track != null && active != p.id) link.transferTo(p.id) else link.select(p.id)
                        open = false
                    }
                }
                if (connected.isEmpty()) Text(
                    tr("Belum ada HP yang terhubung. Buka Nocturne di HP pada Wi-Fi yang sama.", "No phone connected yet. Open Nocturne on your phone on the same Wi-Fi."),
                    color = Dk.Muted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
                HorizontalDivider(color = Dk.Line, modifier = Modifier.padding(vertical = 6.dp))
                DeviceRow(Icons.Default.QrCode2, tr("Hubungkan HP", "Connect a phone"), tr("Pindai kode QR dari Nocturne di HP", "Scan a QR code with Nocturne on your phone")) {
                    open = false; pairing = true
                }
            }
        }
    }
    if (pairing) PairDialog { pairing = false }
}

@Composable
private fun DeviceRow(
    icon: ImageVector, title: String, subtitle: String,
    selected: Boolean = false, playing: Boolean = false, onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .hoverBg(RoundedCornerShape(12.dp), selected = if (selected) Dk.Selected else null)
            .clickable(onClick = onClick).handCursor().padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(if (selected) Sp.Accent.copy(alpha = 0.16f) else Dk.Soft), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (selected) Sp.Accent else Dk.Dim, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = if (selected) Sp.Accent else Sp.Text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (playing) Icon(Icons.Default.GraphicEq, null, tint = Sp.Accent, modifier = Modifier.padding(start = 6.dp).size(14.dp))
            }
            Text(subtitle, color = Dk.Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** "Hubungkan HP": the QR code the phone scans, with three short steps. */
@Composable
fun PairDialog(onDismiss: () -> Unit) {
    val link = LocalContext.current.container.link
    val pairing by link.hostPairing.collectAsStateWithLifecycle()
    val peers by link.peers.collectAsStateWithLifecycle()
    var confirmReset by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    var pasteHint by remember { mutableStateOf(false) }
    LaunchedEffect(copied, pairing) { if (copied) { delay(2500); copied = false } }
    // Nothing after a while: usually Windows' firewall keeps the phone out.
    val alone = peers.none { it.connected }
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(alone) { waited = false; if (alone) { delay(20_000); waited = true } }
    var firewall by remember { mutableStateOf<Firewall.Result?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { link.ensurePairing() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier.width(600.dp).clip(shape).background(if (Sp.isDark) Sp.shade(0xFF101A28) else Color.White)
                .border(1.dp, Dk.Edge, shape).padding(28.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Hubungkan HP", "Connect a phone"), style = display(26.sp), color = Sp.Text)
                    Text(
                        tr("Lihat dan kendalikan musik di laptop dari HP, atau pindahkan lagu antar perangkat.",
                            "See and control the music on this laptop from your phone, or move songs between them."),
                        color = Dk.Dim, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp),
                    )
                }
                DkIconButton(Icons.Default.Close, tr("Tutup", "Close"), onDismiss, size = 34.dp)
            }
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(232.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val p = pairing
                    if (p == null) CircularProgressIndicator(color = Sp.Accent, strokeWidth = 3.dp)
                    else QrCode(LinkProtocol.pairingUri(p), Modifier.size(200.dp))
                }
                Spacer(Modifier.width(26.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Step(1, tr("Buka Nocturne di HP", "Open Nocturne on your phone"))
                    Step(2, tr("Ketuk ikon perangkat di Beranda, lalu Hubungkan laptop", "Tap the devices icon on Home, then Connect a laptop"))
                    Step(3, tr("Arahkan kamera ke kode ini", "Point the camera at this code"))
                    val connected = peers.filter { it.connected }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (connected.isNotEmpty()) Sp.Accent.copy(alpha = 0.12f) else Dk.Panel)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (connected.isNotEmpty()) Icon(Icons.Default.CheckCircle, null, tint = Sp.Accent, modifier = Modifier.size(18.dp))
                        else CircularProgressIndicator(Modifier.size(16.dp), color = Dk.Dim, strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (connected.isNotEmpty()) tr("Terhubung: ", "Connected: ") + connected.joinToString { it.name }
                            else tr("Menunggu HP…", "Waiting for a phone…"),
                            color = if (connected.isNotEmpty()) Sp.Accent else Dk.Dim, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                tr("HP dan laptop harus memakai Wi-Fi yang sama. Jika Windows menanyakan izin jaringan untuk Nocturne, pilih Izinkan. " +
                    "Semua pesan dienkripsi dan tidak lewat server.",
                    "The phone and laptop have to be on the same Wi-Fi. If Windows asks for network access for Nocturne, choose Allow. " +
                        "All messages are encrypted and don't pass through a server."),
                color = Dk.Muted, fontSize = 12.sp, lineHeight = 17.sp,
            )
            if (pasteHint) Text(
                tr("Tempel di HP: Hubungkan laptop → Tempel kode. Jangan bagikan ke orang lain; kode ini bisa mengendalikan musik di laptop.",
                    "Paste it on your phone: Connect a laptop → Paste the code. Don't share it; it can control the music on this laptop."),
                color = Dk.Dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp),
            )
            if (waited && Firewall.available) Row(
                Modifier.fillMaxWidth().padding(top = 14.dp).clip(RoundedCornerShape(12.dp)).background(Dk.Panel).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when (firewall) {
                        Firewall.Result.ASKED -> tr("Selesai kalau kamu memilih Ya. Coba hubungkan lagi dari HP.", "Done if you chose Yes. Try again from your phone.")
                        Firewall.Result.CANCELLED -> tr("Belum diizinkan. HP mungkin masih terblokir.", "Not allowed. Your phone may still be blocked.")
                        null -> tr("HP tidak tersambung? Firewall Windows mungkin memblokirnya. Windows akan meminta izin admin.",
                            "Phone not connecting? The Windows firewall may be blocking it. Windows will ask for admin permission.")
                    },
                    color = Dk.Dim, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                DkButton(tr("Izinkan di firewall", "Allow in firewall"), { scope.launch { firewall = withContext(Dispatchers.IO) { Firewall.allow() } } }, kind = BtnKind.SOFT)
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (confirmReset) {
                    Text(tr("HP yang sudah terhubung harus memindai lagi.", "Connected phones will have to scan again."),
                        color = Dk.Danger, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    DkButton(tr("Batal", "Cancel"), { confirmReset = false }, kind = BtnKind.LINE)
                    Spacer(Modifier.width(8.dp))
                    DkButton(tr("Buat kode baru", "New code"), { link.resetPairing(); confirmReset = false }, kind = BtnKind.DANGER)
                } else {
                    DkButton(tr("Buat kode baru", "New code"), { confirmReset = true }, kind = BtnKind.LINE)
                    Spacer(Modifier.width(8.dp))
                    DkButton(if (copied) tr("Tersalin", "Copied") else tr("Salin kode", "Copy code"), {
                        pairing?.let { clipboard.setText(AnnotatedString(LinkProtocol.pairingUri(it))); copied = true; pasteHint = true }
                    }, kind = BtnKind.LINE)
                    Spacer(Modifier.weight(1f))
                    DkButton(tr("Selesai", "Done"), onDismiss, kind = BtnKind.PRIMARY)
                }
            }
        }
    }
}

@Composable
private fun Step(n: Int, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(Sp.Accent.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Text("$n", color = Sp.Accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.width(12.dp))
        Text(text, color = Sp.Text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp)
    }
}

/** A QR code drawn as squares (dark on the white box around it). */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(
            EncodeHintType.MARGIN to 0,
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        ))
    }
    Canvas(modifier) {
        val n = matrix.width
        val cell = size.minDimension / n
        val ink = Color(0xFF06101F)
        for (y in 0 until n) for (x in 0 until n) {
            if (matrix[x, y]) drawRect(ink, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/**
 * In place of the player card while a phone plays: its song, play / pause / skip / seek
 * sent to the phone, and "Putar di sini".
 */
@Composable
fun RemoteCard(peer: LinkPeer, player: PlayerController, modifier: Modifier = Modifier) {
    val link = LocalContext.current.container.link
    val state = peer.state ?: return
    val track = state.track ?: return
    val shape = RoundedCornerShape(18.dp)
    val pos = rememberPeerPosition(peer)
    var preview by remember { mutableStateOf<Long?>(null) }
    val control = { cmd: String -> link.select(peer.id); link.command(peer.id, cmd) }
    Column(modifier.fillMaxWidth().clip(shape).background(Dk.Panel).border(1.dp, Dk.Edge, shape).padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                CoverArt(track.artworkUrl, 44.dp, shape = RoundedCornerShape(10.dp))
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(track.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artistLine, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.weight(1.25f).widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DkIconButton(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), { control("prev") }, tint = Sp.Text, size = 34.dp, iconSize = 24.dp)
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Dk.Primary).clickable { control("toggle") }.handCursor(),
                        contentAlignment = Alignment.Center,
                    ) {
                        androidx.compose.animation.Crossfade(if (state.buffering) 2 else if (state.playing) 1 else 0, animationSpec = tween(160)) { s ->
                            when (s) {
                                2 -> CircularProgressIndicator(Modifier.size(18.dp), color = Dk.OnPrimary, strokeWidth = 2.dp)
                                1 -> Icon(Icons.Default.Pause, tr("Jeda", "Pause"), tint = Dk.OnPrimary, modifier = Modifier.size(24.dp))
                                else -> Icon(Icons.Default.PlayArrow, tr("Putar", "Play"), tint = Dk.OnPrimary, modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                    DkIconButton(Icons.Default.SkipNext, tr("Berikutnya", "Next"), { control("next") }, tint = Sp.Text, size = 34.dp, iconSize = 24.dp)
                }
                Row(Modifier.fillMaxWidth().height(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(formatTime(preview ?: pos.value), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Sp.Accent,
                        modifier = Modifier.width(40.dp).padding(end = 8.dp))
                    SmoothSeekBar(pos, state.durationMs, Sp.Accent, Dk.Soft, { ms -> link.select(peer.id); link.command(peer.id, "seek", ms) }, { preview = it }, Modifier.weight(1f))
                    Text(formatTime(state.durationMs), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Dk.Muted,
                        modifier = Modifier.width(40.dp).padding(start = 8.dp))
                }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                DkButton(tr("Putar di sini", "Play here"), { link.pullHere(peer.id) }, icon = Icons.Default.Computer, kind = BtnKind.SOFT, height = 34.dp)
                Spacer(Modifier.width(6.dp))
                DevicesButton(player)
            }
        }
        // Like Spotify's coloured line: where the music is playing.
        Row(Modifier.padding(start = 2.dp, top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.PhoneAndroid, null, tint = Sp.Accent, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
            Text(tr("Memutar di ${peer.name}", "Playing on ${peer.name}"),
                color = Sp.Accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
