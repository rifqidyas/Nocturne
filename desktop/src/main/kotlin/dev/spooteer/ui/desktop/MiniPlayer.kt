package dev.spooteer.ui.desktop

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.LikeButton
import dev.spooteer.ui.components.SmoothSeekBar
import dev.spooteer.ui.components.rememberSmoothPosition
import dev.spooteer.ui.theme.Sp

/** Window sizes of the mini player: normal, and the smaller one ("Perkecil"). */
object MiniPlayerSize {
    val Normal = DpSize(520.dp, 230.dp)
    val Small = DpSize(420.dp, 128.dp)
}

private val MiniBg: Color @Composable @ReadOnlyComposable get() = Sp.shade(0xFF0F1E33)
private val MiniDim: Color @Composable @ReadOnlyComposable get() = Sp.shade(0xFF9FB8D4)

/**
 * The small window: cover, song, seek bar and the basic controls. [small]: an even smaller
 * window (one row of controls next to a thin seek bar), switched with the ⇕ button.
 */
@Composable
fun MiniPlayer(
    player: PlayerController, pinned: Boolean, onPin: () -> Unit, onExpand: () -> Unit,
    small: Boolean = false, onToggleSize: () -> Unit = {},
) {
    if (small) return SmallMiniPlayer(player, pinned, onPin, onExpand, onToggleSize)
    val ui by player.ui.collectAsStateWithLifecycle()
    val track = ui.track
    Row(Modifier.fillMaxSize().background(MiniBg).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CoverArt(track?.artworkUrl, 136.dp, shape = RoundedCornerShape(22.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(track?.title ?: tr("Belum ada lagu", "Nothing playing"), style = display(20.sp), color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track?.artistLine.orEmpty(), color = MiniDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (track != null) LikeButton(track, Modifier.size(32.dp))
                WindowButtons(pinned, onPin, onExpand, small = false, onToggleSize)
            }
            Spacer(Modifier.weight(1f))
            if (track != null) {
                SeekRow(player, ui.isPlaying, onDark = true, inline = true)
                Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                    Controls(ui, player, big = false, onDark = true, modifier = Modifier.width(250.dp))
                }
            }
        }
    }
}

/** Smaller window: cover, song, then previous / play / next beside a thin seek bar. */
@Composable
private fun SmallMiniPlayer(player: PlayerController, pinned: Boolean, onPin: () -> Unit, onExpand: () -> Unit, onToggleSize: () -> Unit) {
    val ui by player.ui.collectAsStateWithLifecycle()
    val track = ui.track
    Row(
        Modifier.fillMaxSize().background(MiniBg).padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(track?.artworkUrl, 72.dp, shape = RoundedCornerShape(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(track?.title ?: tr("Belum ada lagu", "Nothing playing"), style = display(15.sp), color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track?.artistLine.orEmpty(), color = MiniDim, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                WindowButtons(pinned, onPin, onExpand, small = true, onToggleSize)
            }
            if (track != null) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                DkIconButton(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), player::previous, tint = Color.White, size = 30.dp, iconSize = 20.dp)
                Box(
                    Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(Color.White)
                        .clickable(onClick = player::togglePlay).handCursor(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (ui.isPlaying) tr("Jeda", "Pause") else tr("Putar", "Play"), tint = Sp.shade(0xFF06101F), modifier = Modifier.size(20.dp))
                }
                DkIconButton(Icons.Default.SkipNext, tr("Berikutnya", "Next"), player::next, tint = Color.White, size = 30.dp, iconSize = 20.dp)
                Spacer(Modifier.width(8.dp))
                val pos = rememberSmoothPosition(player, ui.isPlaying, active = true, lite = false, minFrameMs = 33)
                SmoothSeekBar(pos.positionMs, pos.durationMs.value, Color.White, Color.White.copy(alpha = 0.16f),
                    { player.seekTo(it) }, {}, Modifier.weight(1f))
            }
        }
    }
}

/** Smaller / bigger, always on top, back to the main window. */
@Composable
private fun WindowButtons(pinned: Boolean, onPin: () -> Unit, onExpand: () -> Unit, small: Boolean, onToggleSize: () -> Unit) {
    val size = if (small) 28.dp else 32.dp
    DkIconButton(if (small) Icons.Default.UnfoldMore else Icons.Default.UnfoldLess,
        if (small) tr("Perbesar mini player", "Bigger mini player") else tr("Perkecil mini player", "Smaller mini player"),
        onToggleSize, tint = MiniDim, size = size, iconSize = 16.dp)
    DkIconButton(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
        if (pinned) tr("Selalu di atas: aktif", "Always on top: on") else tr("Selalu di atas", "Always on top"),
        onPin, tint = if (pinned) Sp.shade(0xFF4BB8FA) else MiniDim, size = size, iconSize = 16.dp)
    DkIconButton(Icons.Default.OpenInFull, tr("Kembali ke jendela utama", "Back to the main window"), onExpand,
        tint = MiniDim, size = size, iconSize = 16.dp)
}
