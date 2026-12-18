package dev.spooteer.ui.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import dev.spooteer.ui.theme.rememberArtworkColor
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
 * Full window "Sedang diputar": big lyrics in the middle (or the queue), the song and
 * controls along the bottom. Always dark, on the song's blurred cover tinted with its colour.
 */
@Composable
fun NowPlayingFull(
    ui: PlayerUi,
    player: PlayerController,
    onClose: () -> Unit,
    onMiniPlayer: () -> Unit,
    onOpen: (CollectionRef) -> Unit,
    /** 0 = lyrics, 1 = queue. */
    startTab: Int = 0,
) {
    val track = ui.track ?: return
    val context = LocalContext.current
    val c = context.container
    val settings = c.store.state.collectAsStateWithLifecycle().value.settings
    var tab by remember(startTab) { mutableIntStateOf(startTab) }
    // The song's main colour (read only while drawing, so a new song fades without recomposing).
    val art = rememberArtworkColor(track.artworkUrl, Sp.shade(0xFF102641))
    Box(
        Modifier.fillMaxSize().background(Sp.shade(0xFF0A1220))
            // Clicks on empty space don't fall through to the page underneath.
            .clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {},
    ) {
        // Background: the song's cover, filling the window and moderately blurred.
        Crossfade(track.artworkUrl, animationSpec = tween(500), label = "cover") { url ->
            if (url != null) AsyncImage(
                ImageRequest.Builder(LocalPlatformContext.current).data(url).size(256).build(), null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(28.dp, BlurredEdgeTreatment.Rectangle),
            )
        }
        // Then the song's main colour over it, darker towards the bottom, so the white lyrics
        // and controls stay easy to read on any cover.
        Box(Modifier.fillMaxSize().drawBehind {
            val tint = art.value
            drawRect(Brush.verticalGradient(listOf(
                lerp(tint, Color.Black, 0.35f).copy(alpha = 0.62f),
                lerp(tint, Color.Black, 0.6f).copy(alpha = 0.74f),
                lerp(tint, Color.Black, 0.82f).copy(alpha = 0.9f),
            )))
        })
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            DkIconButton(Icons.Default.KeyboardArrowDown, tr("Tutup (Esc)", "Close (Esc)"), onClose, tint = Sp.shade(0xFFB8CCE2), size = 42.dp, iconSize = 24.dp)
            Text(
                tr("Sedang diputar", "Now playing"), color = Sp.shade(0xFF8FB2D6), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f),
            )
            DkIconButton(Icons.Default.PictureInPictureAlt, tr("Mini player", "Mini player"), onMiniPlayer, tint = Sp.shade(0xFFB8CCE2), size = 42.dp)
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Segmented(listOf(tr("Lirik", "Lyrics"), tr("Antrean", "Queue")), tab, { tab = it }, light = true)
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 48.dp, vertical = 12.dp), contentAlignment = Alignment.TopCenter) {
            if (tab == 0) LyricsView(track, player, small = false, center = true, modifier = Modifier.widthIn(max = 900.dp).fillMaxSize().padding(top = 24.dp))
            else QueueView(ui, player, Modifier.widthIn(max = 760.dp).fillMaxSize(), onDark = true)
        }
        Column(Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 8.dp, bottom = 24.dp)) {
            SeekRow(player, ui.isPlaying, onDark = true, inline = true)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    CoverArt(track.artworkUrl, 64.dp, shape = RoundedCornerShape(18.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f, fill = false)) {
                        Text(track.title, style = display(24.sp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artistLine, color = Sp.shade(0xFF8FB2D6), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable { onClose(); openArtistOf(context, track, onOpen) }.handCursor())
                    }
                    LikeButton(track)
                }
                Controls(ui, player, big = true, onDark = true, modifier = Modifier.width(380.dp))
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    val on = settings.romanizeLyrics
                    Text(
                        tr("Romanisasi", "Romanization"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        color = if (on) Sp.shade(0xFF06101F) else Sp.shade(0xFFB8CCE2),
                        modifier = Modifier.clip(RoundedCornerShape(10.dp))
                            .background(if (on) Sp.shade(0xFFA0E9FF) else Color.White.copy(alpha = 0.07f))
                            .clickable { c.store.update { s -> s.copy(settings = s.settings.copy(romanizeLyrics = !on)) } }.handCursor()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    VolumeRow(player, onDark = true, width = 110.dp)
                }
            }
        }
    }
    }
}
