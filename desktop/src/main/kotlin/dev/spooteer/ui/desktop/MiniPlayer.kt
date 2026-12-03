package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.LikeButton

/** The small window: cover, song, seek bar and the basic controls. */
@Composable
fun MiniPlayer(player: PlayerController, pinned: Boolean, onPin: () -> Unit, onExpand: () -> Unit) {
    val ui by player.ui.collectAsStateWithLifecycle()
    val track = ui.track
    Row(Modifier.fillMaxSize().background(Color(0xFF0F1E33)).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CoverArt(track?.artworkUrl, 136.dp, shape = RoundedCornerShape(22.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(track?.title ?: tr("Belum ada lagu", "Nothing playing"), style = display(20.sp), color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track?.artistLine.orEmpty(), color = Color(0xFF9FB8D4), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (track != null) LikeButton(track, Modifier.size(32.dp))
                DkIconButton(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                    if (pinned) tr("Selalu di atas: aktif", "Always on top: on") else tr("Selalu di atas", "Always on top"),
                    onPin, tint = if (pinned) Color(0xFF4BB8FA) else Color(0xFF9FB8D4), size = 32.dp, iconSize = 16.dp)
                DkIconButton(Icons.Default.OpenInFull, tr("Kembali ke jendela utama", "Back to the main window"), onExpand,
                    tint = Color(0xFF9FB8D4), size = 32.dp, iconSize = 16.dp)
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
