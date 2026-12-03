package dev.spooteer.ui.desktop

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.LikeButton
import dev.spooteer.ui.screens.openArtistOf
import dev.spooteer.ui.theme.Sp

/**
 * The player as a card at the bottom of the middle column: the song on the left, controls in
 * the middle, add to playlist / queue / mini player / volume on the right, seek bar below.
 */
@Composable
fun PlayerCard(
    ui: PlayerUi,
    player: PlayerController,
    onNowPlaying: () -> Unit,
    onQueue: () -> Unit,
    onMiniPlayer: () -> Unit,
    onOpen: (CollectionRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = ui.track ?: return
    val context = LocalContext.current
    val shape = RoundedCornerShape(18.dp)
    // Like Spotify: song on the left, controls with a short seek bar under them in the middle,
    // the other buttons on the right.
    Column(modifier.fillMaxWidth().clip(shape).background(Dk.Panel).border(1.dp, Dk.Edge, shape).padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onNowPlaying).handCursor()) {
                    CoverArt(track.artworkUrl, 44.dp, shape = RoundedCornerShape(10.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(track.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(onClick = onNowPlaying).handCursor())
                    Text(track.artistLine, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { openArtistOf(context, track, onOpen) }.handCursor())
                }
                Spacer(Modifier.width(4.dp))
                LikeButton(track)
            }

            Column(Modifier.weight(1.25f).widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DkIconButton(Icons.Default.Shuffle, tr("Acak", "Shuffle"), player::toggleShuffle, tint = if (ui.shuffle) Sp.Accent else Dk.Dim, size = 32.dp, iconSize = 18.dp)
                    DkIconButton(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), player::previous, tint = Sp.Text, size = 34.dp, iconSize = 24.dp)
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(Dk.Primary).clickable(onClick = player::togglePlay).handCursor(),
                        contentAlignment = Alignment.Center,
                    ) {
                        // Play ⇄ pause fades instead of snapping.
                        androidx.compose.animation.Crossfade(if (ui.isBuffering) 2 else if (ui.isPlaying) 1 else 0, animationSpec = androidx.compose.animation.core.tween(160)) { s ->
                            when (s) {
                                2 -> CircularProgressIndicator(Modifier.size(18.dp), color = Dk.OnPrimary, strokeWidth = 2.dp)
                                1 -> Icon(Icons.Default.Pause, tr("Jeda", "Pause"), tint = Dk.OnPrimary, modifier = Modifier.size(24.dp))
                                else -> Icon(Icons.Default.PlayArrow, tr("Putar", "Play"), tint = Dk.OnPrimary, modifier = Modifier.size(24.dp))
                            }
                        }
                    }
                    DkIconButton(Icons.Default.SkipNext, tr("Berikutnya", "Next"), player::next, tint = Sp.Text, size = 34.dp, iconSize = 24.dp)
                    DkIconButton(
                        if (ui.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        tr("Ulangi", "Repeat"), player::cycleRepeat,
                        tint = if (ui.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) Sp.Accent else Dk.Dim, size = 32.dp, iconSize = 18.dp,
                    )
                }
                SeekRow(player, ui.isPlaying, inline = true, modifier = Modifier.height(22.dp))
            }

            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                DkIconButton(Icons.AutoMirrored.Filled.PlaylistAdd, tr("Tambah ke playlist", "Add to playlist"),
                    { context.container.playlistPicker.value = listOf(track) }, size = 32.dp, iconSize = 19.dp)
                DkIconButton(Icons.AutoMirrored.Filled.QueueMusic, tr("Antrean", "Queue"), onQueue, size = 32.dp, iconSize = 19.dp)
                DevicesButton(player)
                DkIconButton(Icons.Default.PictureInPictureAlt, tr("Mini player", "Mini player"), onMiniPlayer, size = 32.dp, iconSize = 18.dp)
                VolumeRow(player, width = 92.dp)
            }
        }
        ui.error?.let { Text(it, color = Dk.Danger, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
