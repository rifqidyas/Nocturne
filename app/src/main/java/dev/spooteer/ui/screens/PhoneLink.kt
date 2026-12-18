package dev.spooteer.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.navigation.NavHostController
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import dev.spooteer.container
import dev.spooteer.data.connect.LinkPeer
import dev.spooteer.data.connect.LinkProtocol
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.SmoothSeekBar
import dev.spooteer.ui.components.LinkProblemToasts
import dev.spooteer.ui.components.formatTime
import dev.spooteer.ui.components.rememberPeerPosition
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Which "Hubungkan perangkat" sheets are open (they're shown by SpooteerRoot, over everything). */
object LinkSheets {
    var devices by mutableStateOf(false)
    var remote by mutableStateOf(false)
}

/**
 * The devices button (Home header and Now Playing). Blue while a laptop is connected,
 * filled while music plays on it.
 */
@Composable
fun LinkDevicesButton(round: Boolean = true) {
    val link = LocalContext.current.container.link
    val peers by link.peers.collectAsStateWithLifecycle()
    val active by link.active.collectAsStateWithLifecycle()
    val connected = peers.any { it.connected }
    if (round) {
        val bg by animateColorAsState(if (active != null) Sp.Accent else Sp.Card, tween(200), label = "devBg")
        val fg by animateColorAsState(if (active != null) Sp.OnAccent else if (connected) Sp.Accent else Sp.Text, tween(200), label = "devFg")
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(bg).clickable { LinkSheets.devices = true },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Default.Devices, tr("Hubungkan ke perangkat", "Connect to a device"), tint = fg, modifier = Modifier.size(22.dp)) }
    } else {
        IconButton(onClick = { LinkSheets.devices = true }) {
            Icon(Icons.Default.Devices, tr("Hubungkan ke perangkat", "Connect to a device"), tint = if (connected) Sp.Accent else Sp.TextDim)
        }
    }
}

// ---- Devices sheet -------------------------------------------------------------------------

/** "Hubungkan ke perangkat": this phone, the laptops scanned before, and "Hubungkan laptop". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesSheet(player: PlayerController, onScan: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val link = context.container.link
    val peers by link.peers.collectAsStateWithLifecycle()
    val active by link.active.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close() = scope.launch { state.hide(); onDismiss() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = Sp.CardHigh) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp)) {
            Text(tr("Hubungkan ke perangkat", "Connect to a device"), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text,
                modifier = Modifier.padding(horizontal = 8.dp))
            Text(tr("Putar dan kendalikan musik di laptop dari HP ini", "Play and control music on your laptop from this phone"),
                fontSize = 13.sp, color = Sp.TextDim, modifier = Modifier.padding(horizontal = 8.dp).padding(top = 2.dp, bottom = 14.dp))

            DeviceItem(
                Icons.Default.PhoneAndroid, tr("HP ini", "This phone"),
                subtitle = when {
                    active == null && ui.isPlaying -> tr("Sedang memutar", "Playing")
                    active == null -> tr("Memutar di sini", "Plays here")
                    else -> tr("Ketuk untuk memutar di sini", "Tap to play here")
                },
                selected = active == null, playing = active == null && ui.isPlaying,
            ) {
                active?.let { link.pullHere(it) }
                close()
            }
            peers.forEach { p ->
                var menu by remember { mutableStateOf(false) }
                val t = p.state?.track
                DeviceItem(
                    Icons.Default.Computer, p.name,
                    subtitle = when {
                        p.needsScan -> tr("Kode laptop sudah diganti · ketuk untuk memindai lagi", "The laptop has a new code · tap to scan again")
                        !p.connected -> tr("Tidak terhubung · buka Nocturne di laptop, Wi-Fi yang sama", "Not connected · open Nocturne on the laptop, same Wi-Fi")
                        t != null -> "${t.title} · ${t.artistLine}"
                        else -> tr("Siap", "Ready")
                    },
                    selected = active == p.id, playing = p.state?.playing == true && p.connected,
                    dot = if (p.connected) Sp.Accent else Sp.TextMuted,
                    trailing = {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, tr("Opsi", "Options"), tint = Sp.TextDim) }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Sp.CardHigh, shape = RoundedCornerShape(14.dp)) {
                                DropdownMenuItem(text = { Text(tr("Lupakan laptop ini", "Forget this laptop")) }, onClick = { menu = false; link.forget(p.id) })
                            }
                        }
                    },
                ) {
                    if (p.needsScan) {
                        scope.launch { state.hide(); onScan() }
                    } else if (!p.connected) {
                        Toast.makeText(context, tr("${p.name} belum terhubung. Pastikan Nocturne terbuka di laptop dan Wi-Fi-nya sama.", "${p.name} isn't connected. Make sure Nocturne is open on the laptop, on the same Wi-Fi."), Toast.LENGTH_SHORT).show()
                    } else {
                        // What plays here moves to the laptop; otherwise just control what the laptop plays.
                        if (ui.track != null && active != p.id && (ui.isPlaying || p.state?.track == null)) link.transferTo(p.id) else link.select(p.id)
                        close()
                    }
                }
            }
            if (peers.isEmpty()) Text(
                tr("Belum ada laptop. Di Nocturne Windows, klik ikon perangkat di pemutar atau buka Pengaturan → HP, lalu pindai kode QR-nya.",
                    "No laptop yet. In Nocturne for Windows, click the devices icon in the player or open Settings → Phone, then scan its QR code."),
                fontSize = 13.sp, lineHeight = 18.sp, color = Sp.TextDim, modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Sp.Accent.copy(alpha = 0.12f))
                    .clickable { scope.launch { state.hide(); onScan() } }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.QrCodeScanner, null, tint = Sp.Accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Hubungkan laptop", "Connect a laptop"), color = Sp.Accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(tr("Pindai kode QR dari Nocturne di Windows", "Scan the QR code from Nocturne on Windows"), color = Sp.TextDim, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun DeviceItem(
    icon: ImageVector, title: String, subtitle: String,
    selected: Boolean, playing: Boolean, dot: Color? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val bg by animateColorAsState(if (selected) Sp.Accent.copy(alpha = 0.12f) else Color.Transparent, tween(180), label = "devItem")
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(16.dp)).background(bg)
            .clickable(onClick = onClick).padding(start = 10.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(13.dp)).background(if (selected) Sp.Accent.copy(alpha = 0.18f) else Sp.Card), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = if (selected) Sp.Accent else Sp.TextDim, modifier = Modifier.size(22.dp))
            }
            if (dot != null) Box(Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(12.dp).clip(CircleShape).background(Sp.CardHigh).padding(2.dp).clip(CircleShape).background(dot))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = if (selected) Sp.Accent else Sp.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (playing) Icon(Icons.Default.GraphicEq, null, tint = Sp.Accent, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
            Text(subtitle, color = Sp.TextDim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke() ?: Spacer(Modifier.width(8.dp))
    }
}

// ---- Remote mini player and player sheet -----------------------------------------------------

/** In place of the mini player while the laptop plays: its song, and controls sent to it. */
@Composable
fun RemoteMiniPlayer(peer: LinkPeer, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val link = LocalContext.current.container.link
    val s = peer.state ?: return
    val track = s.track ?: return
    val pos = rememberPeerPosition(peer)
    fun send(cmd: String) { link.select(peer.id); link.command(peer.id, cmd) }
    val pill = listOf(Sp.shade(0xFF12263D), Sp.shade(0xFF1A1D23))
    Row(
        modifier.fillMaxWidth().height(66.dp).shadow(8.dp, CircleShape).clip(CircleShape)
            .drawBehind { drawRect(Brush.horizontalGradient(pill)) }
            .clickable(onClick = onOpen).padding(start = 7.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { if (s.durationMs > 0) (pos.value.toFloat() / s.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.size(54.dp), strokeWidth = 3.dp,
                color = Sp.Aqua, trackColor = Color.White.copy(alpha = 0.15f), gapSize = 0.dp,
            )
            CoverArt(track.artworkUrl, 44.dp, shape = CircleShape)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Computer, null, tint = Sp.Aqua, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                Text(peer.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Sp.Aqua, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        IconButton(onClick = { send("prev") }) { Icon(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous")) }
        Box(
            Modifier.size(46.dp).clip(CircleShape).background(Sp.Accent).clickable { send("toggle") },
            contentAlignment = Alignment.Center,
        ) {
            if (s.buffering) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Sp.OnAccent)
            else Icon(if (s.playing) Icons.Default.Pause else Icons.Default.PlayArrow, tr("Putar/Jeda", "Play/Pause"), tint = Sp.OnAccent, modifier = Modifier.size(28.dp))
        }
        IconButton(onClick = { send("next") }) { Icon(Icons.Default.SkipNext, tr("Berikutnya", "Next")) }
    }
}

/** The laptop's player, full: cover, seek bar, controls, its volume, "Putar di HP ini". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemotePlayerSheet(peer: LinkPeer, onDismiss: () -> Unit) {
    val link = LocalContext.current.container.link
    val s = peer.state
    val track = s?.track
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Long?>(null) }
    val pos = rememberPeerPosition(peer)
    fun send(cmd: String, value: Long = 0) { link.select(peer.id); link.command(peer.id, cmd, value) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = Sp.shade(0xFF0D1522), contentColor = Color.White) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(Sp.Accent.copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Computer, null, tint = Sp.Aqua, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(7.dp))
                Text(tr("Memutar di ${peer.name}", "Playing on ${peer.name}"), color = Sp.Aqua, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(18.dp))
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CoverArt(track?.artworkUrl, minOf(maxWidth, 300.dp), shape = RoundedCornerShape(22.dp))
            }
            Spacer(Modifier.height(22.dp))
            Text(track?.title ?: tr("Tidak ada yang diputar", "Nothing playing"), fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            Text(track?.artistLine.orEmpty(), fontSize = 15.sp, color = Color.White.copy(alpha = 0.7f),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(10.dp))
            val duration = s?.durationMs ?: 0
            SmoothSeekBar(pos, duration, Color.White, Color.White.copy(alpha = 0.18f), { send("seek", it) }, { preview = it })
            Row(Modifier.fillMaxWidth()) {
                Text(formatTime(preview ?: pos.value), fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f))
                Spacer(Modifier.weight(1f))
                Text(formatTime(duration), fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f))
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { send("shuffle") }) {
                    Icon(Icons.Default.Shuffle, tr("Acak", "Shuffle"), tint = if (s?.shuffle == true) Sp.Accent else Color.White.copy(alpha = 0.85f))
                }
                IconButton(onClick = { send("prev") }, modifier = Modifier.size(56.dp)) { Icon(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), modifier = Modifier.size(32.dp)) }
                Box(Modifier.size(70.dp).clip(CircleShape).background(Color.White).clickable { send("toggle") }, contentAlignment = Alignment.Center) {
                    if (s?.buffering == true) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp, color = Sp.shade(0xFF06101F))
                    else Icon(if (s?.playing == true) Icons.Default.Pause else Icons.Default.PlayArrow, tr("Putar/Jeda", "Play/Pause"),
                        tint = Sp.shade(0xFF06101F), modifier = Modifier.size(36.dp))
                }
                IconButton(onClick = { send("next") }, modifier = Modifier.size(56.dp)) { Icon(Icons.Default.SkipNext, tr("Berikutnya", "Next"), modifier = Modifier.size(32.dp)) }
                IconButton(onClick = { send("repeat") }) {
                    Icon(if (s?.repeat == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, tr("Ulangi", "Repeat"),
                        tint = if ((s?.repeat ?: 0) != Player.REPEAT_MODE_OFF) Sp.Accent else Color.White.copy(alpha = 0.85f))
                }
            }
            s?.volume?.let { remoteVolume ->
                // Dragging moves the slider here; the laptop's volume follows when you let go.
                var dragging by remember { mutableStateOf<Float?>(null) }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.VolumeDown, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
                    Slider(
                        value = dragging ?: remoteVolume, onValueChange = { dragging = it },
                        onValueChangeFinished = { dragging?.let { send("volume", (it * 1000).toLong()) }; dragging = null },
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.18f)),
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SheetButton(Icons.Default.PhoneAndroid, tr("Putar di HP ini", "Play on this phone"), Modifier.weight(1f), primary = true) {
                    link.pullHere(peer.id)
                    scope.launch { sheet.hide(); onDismiss() }
                }
                SheetButton(Icons.Default.Devices, tr("Perangkat", "Devices"), Modifier.weight(1f)) {
                    scope.launch { sheet.hide(); onDismiss(); LinkSheets.devices = true }
                }
            }
        }
    }
}

@Composable
private fun SheetButton(icon: ImageVector, text: String, modifier: Modifier, primary: Boolean = false, onClick: () -> Unit) {
    Row(
        modifier.height(50.dp).clip(RoundedCornerShape(16.dp))
            .background(if (primary) Sp.Accent else Color.White.copy(alpha = 0.1f)).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        val fg = if (primary) Sp.OnAccent else Color.White
        Icon(icon, null, tint = fg, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal tailrec fun activityOf(context: Context): Activity? = when (context) {
    is Activity -> context
    is ContextWrapper -> activityOf(context.baseContext)
    else -> null
}

// ---- QR scanner ------------------------------------------------------------------------------

/** "Hubungkan laptop": the camera looks for the QR code Nocturne shows on Windows. */
@Composable
fun LinkScanScreen(nav: NavHostController) {
    val context = LocalContext.current
    val link = context.container.link
    val haptics = LocalHapticFeedback.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    // After "Don't allow" twice Android no longer asks: only its settings page can change it.
    var blocked by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
        blocked = !it && activityOf(context)?.let { a -> !ActivityCompat.shouldShowRequestPermissionRationale(a, Manifest.permission.CAMERA) } == true
    }
    // Back from the settings page: the camera may be allowed now.
    LifecycleResumeEffect(Unit) {
        granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    var wrong by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    LaunchedEffect(wrong) { if (wrong) { delay(2500); wrong = false } }
    val clipboard = LocalClipboardManager.current
    fun use(text: String) {
        if (done) return
        val p = LinkProtocol.parsePairing(text)
        if (p == null) { wrong = true; return }
        done = true
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        link.pair(p)
        Toast.makeText(context, tr("Menghubungkan ke ${p.name}…", "Connecting to ${p.name}…"), Toast.LENGTH_SHORT).show()
        nav.popBackStack()
        LinkSheets.devices = true
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (granted) {
            CameraScanner(Modifier.fillMaxSize(), ::use)
            ScanFrame(Modifier.fillMaxSize())
        } else if (asked) {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.QrCodeScanner, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(14.dp))
                Text(tr("Izinkan kamera untuk memindai kode QR di laptop.", "Allow the camera to scan the QR code on your laptop."),
                    color = Color.White, textAlign = TextAlign.Center, fontSize = 15.sp)
                Spacer(Modifier.height(18.dp))
                Box(Modifier.clip(RoundedCornerShape(50)).background(Sp.Accent).clickable {
                    if (blocked) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    else ask.launch(Manifest.permission.CAMERA)
                }.padding(horizontal = 22.dp, vertical = 12.dp)) {
                    Text(if (blocked) tr("Buka setelan izin", "Open permission settings") else tr("Izinkan kamera", "Allow camera"), color = Sp.OnAccent, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Top: back + title.
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.35f)).clickable { nav.popBackStack() }, contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back"), tint = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Text(tr("Hubungkan laptop", "Connect a laptop"), color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        }

        // Bottom: where to find the code, or why this code doesn't work.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp)
                .clip(RoundedCornerShape(20.dp)).background(Sp.shade(0xE6101A28)).padding(18.dp),
        ) {
            AnimatedVisibility(wrong, enter = fadeIn(tween(150)), exit = fadeOut(tween(200))) {
                Text(tr("Ini bukan kode dari Nocturne. Pakai kode di layar laptop.", "That's not a Nocturne code. Use the one on your laptop screen."),
                    color = Color(0xFFFF9B8F), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
            }
            Text(tr("Arahkan kamera ke kode QR di laptop", "Point the camera at the QR code on your laptop"),
                color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                tr("Di Nocturne Windows: klik ikon perangkat di pemutar → Hubungkan HP, atau Pengaturan → HP → Tampilkan kode QR.",
                    "In Nocturne for Windows: click the devices icon in the player → Connect a phone, or Settings → Phone → Show QR code."),
                color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp),
            )
            Row(
                Modifier.padding(top = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable { use(clipboard.getText()?.text.orEmpty()) }.padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.ContentPaste, null, tint = Sp.Accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(tr("Kamera bermasalah? Tempel kode yang disalin dari laptop", "Camera trouble? Paste the code copied on the laptop"),
                    color = Sp.Accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Camera preview that reports every QR code it reads (stops with the screen). */
@Composable
private fun CameraScanner(modifier: Modifier, onText: (String) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = remember { arrayOfNulls<BarcodeView>(1) }
    AndroidView(
        factory = { ctx ->
            BarcodeView(ctx).apply {
                decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
                decodeContinuous { result -> result?.text?.let(onText) }
                view[0] = this
                resume()
            }
        },
        modifier = modifier,
    )
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> view[0]?.resume()
                Lifecycle.Event.ON_PAUSE -> view[0]?.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); view[0]?.pause() }
    }
}

/** Darkens everything but a rounded square in the middle, with blue corners. */
@Composable
private fun ScanFrame(modifier: Modifier) {
    val accent = Sp.Accent
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val side = minOf(size.width, size.height) * 0.68f
        val left = (size.width - side) / 2
        val top = (size.height - side) / 2 - 40.dp.toPx()
        val r = 26.dp.toPx()
        drawRect(Color.Black.copy(alpha = 0.55f))
        drawRoundRect(Color.Transparent, Offset(left, top), Size(side, side), CornerRadius(r, r), blendMode = BlendMode.Clear)
        val arm = side * 0.16f
        val w = 4.dp.toPx()
        val stroke = Stroke(w, cap = StrokeCap.Round)
        // Four corner brackets.
        listOf(0f to 0f, 1f to 0f, 0f to 1f, 1f to 1f).forEach { (cx, cy) ->
            val x = left + cx * side
            val y = top + cy * side
            val dx = if (cx == 0f) 1f else -1f
            val dy = if (cy == 0f) 1f else -1f
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x, y + dy * arm)
                lineTo(x, y + dy * r)
                quadraticTo(x, y, x + dx * r, y)
                lineTo(x + dx * arm, y)
            }
            drawPath(path, accent, style = stroke)
        }
    }
}

/** Hosts the sheets above everything (called once from SpooteerRoot). */
@Composable
fun LinkSheetsHost(player: PlayerController, remote: LinkPeer?, nav: NavHostController) {
    LinkProblemToasts()
    if (LinkSheets.devices) DevicesSheet(player, onScan = { LinkSheets.devices = false; nav.navigate("link-scan") }, onDismiss = { LinkSheets.devices = false })
    if (LinkSheets.remote) {
        if (remote != null) dev.spooteer.ui.theme.ForceDarkColors { RemotePlayerSheet(remote) { LinkSheets.remote = false } }
        else LaunchedEffect(Unit) { LinkSheets.remote = false }
    }
}
