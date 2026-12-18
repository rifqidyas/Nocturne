package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.MusicNote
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Lyrics
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.DragHandle
import dev.spooteer.ui.components.QueueEntry
import dev.spooteer.ui.components.queueEntries
import dev.spooteer.ui.components.rememberDragOrder
import dev.spooteer.ui.components.LikeButton
import dev.spooteer.ui.components.SmoothSeekBar
import dev.spooteer.ui.components.formatTime
import dev.spooteer.ui.components.rememberSmoothPosition
import dev.spooteer.ui.screens.openArtistOf
import dev.spooteer.ui.theme.Sp
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState


@Composable
fun Segmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, light: Boolean = false) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(if (light) Color.White.copy(alpha = 0.07f) else Dk.Panel).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f, fill = !light).height(32.dp).clip(RoundedCornerShape(9.dp))
                    .background(if (on) (if (light) Color.White else Dk.Selected) else Color.Transparent)
                    .clickable { onSelect(i) }.handCursor().padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = when { on && light -> Sp.shade(0xFF06101F); on -> Sp.Text; light -> Sp.shade(0xFFB8CCE2); else -> Dk.Muted })
            }
        }
    }
}

/** Thin seek bar with the elapsed and total time. */
@Composable
fun SeekRow(player: PlayerController, playing: Boolean, modifier: Modifier = Modifier, onDark: Boolean = false, inline: Boolean = false) {
    val pos = rememberSmoothPosition(player, playing, active = true, lite = false, minFrameMs = 33)
    var preview by remember { mutableStateOf<Long?>(null) }
    val activeColor = if (onDark) Color.White else Sp.Accent
    val inactive = if (onDark) Color.White.copy(alpha = 0.16f) else Dk.Soft
    val elapsed = formatTime(preview ?: pos.positionMs.value)
    val total = formatTime(pos.durationMs.value)
    val timeColor = if (onDark) Sp.shade(0xFF8FB2D6) else Dk.Muted
    if (inline) Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(elapsed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (onDark) Sp.shade(0xFFA0E9FF) else Sp.Accent,
            textAlign = TextAlign.End, modifier = Modifier.width(40.dp).padding(end = 8.dp))
        SmoothSeekBar(pos.positionMs, pos.durationMs.value, activeColor, inactive, { player.seekTo(it) }, { preview = it }, Modifier.weight(1f))
        Text(total, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = timeColor, modifier = Modifier.width(40.dp).padding(start = 8.dp))
    } else Column(modifier.fillMaxWidth()) {
        SmoothSeekBar(pos.positionMs, pos.durationMs.value, activeColor, inactive, { player.seekTo(it) }, { preview = it })
        Row(Modifier.fillMaxWidth()) {
            Text(elapsed, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Sp.Accent)
            Spacer(Modifier.weight(1f))
            Text(total, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = timeColor)
        }
    }
}

/** Shuffle, previous, play/pause, next, repeat. */
@Composable
fun Controls(ui: PlayerUi, player: PlayerController, big: Boolean, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val fg = if (onDark) Color.White else Sp.Text
    val dim = if (onDark) Sp.shade(0xFFB8CCE2) else Dk.Dim
    val playSize: Dp = if (big) 72.dp else 58.dp
    Row(modifier.fillMaxWidth(), horizontalArrangement = if (big) Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally) else Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        DkIconButton(Icons.Default.Shuffle, tr("Acak", "Shuffle"), player::toggleShuffle, tint = if (ui.shuffle) Sp.Accent else dim, size = 40.dp)
        DkIconButton(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), player::previous, tint = fg, size = 44.dp, iconSize = if (big) 30.dp else 26.dp)
        Box(
            Modifier.size(playSize).clip(RoundedCornerShape(if (big) 24.dp else 20.dp))
                .then(if (onDark) Modifier.background(Color.White) else Modifier.background(Dk.Primary))
                .clickable(onClick = player::togglePlay).handCursor(),
            contentAlignment = Alignment.Center,
        ) {
            val iconTint = if (onDark) Sp.shade(0xFF06101F) else Dk.OnPrimary
            if (ui.isBuffering) CircularProgressIndicator(Modifier.size(24.dp), color = iconTint, strokeWidth = 2.dp)
            else Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                if (ui.isPlaying) tr("Jeda", "Pause") else tr("Putar", "Play"), tint = iconTint, modifier = Modifier.size(if (big) 34.dp else 28.dp))
        }
        DkIconButton(Icons.Default.SkipNext, tr("Berikutnya", "Next"), player::next, tint = fg, size = 44.dp, iconSize = if (big) 30.dp else 26.dp)
        DkIconButton(
            if (ui.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
            tr("Ulangi", "Repeat"), player::cycleRepeat,
            tint = if (ui.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) Sp.Accent else dim, size = 40.dp,
        )
    }
}

@Composable
fun VolumeRow(player: PlayerController, modifier: Modifier = Modifier, onDark: Boolean = false, width: Dp? = null) {
    val volume by player.volume.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf(1f) }
    val tint = if (onDark) Sp.shade(0xFFB8CCE2) else Dk.Dim
    Row(modifier.then(if (width == null) Modifier.fillMaxWidth() else Modifier), verticalAlignment = Alignment.CenterVertically) {
        DkIconButton(
            if (volume > 0f) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff, tr("Volume", "Volume"),
            { if (volume > 0f) { last = volume; player.setVolume(0f) } else player.setVolume(last.coerceAtLeast(0.1f)) },
            tint = tint, size = 32.dp, iconSize = 18.dp,
        )
        ThinSlider(
            value = volume, onChange = player::setVolume,
            active = if (onDark) Color.White else Dk.Dim,
            inactive = if (onDark) Color.White.copy(alpha = 0.15f) else Dk.Soft,
            modifier = if (width == null) Modifier.weight(1f) else Modifier.width(width),
        )
    }
}

/** Lyrics of the playing song: the current line bright, the rest dimmed; click a line to jump there. */
@Composable
fun LyricsView(track: Track, player: PlayerController, small: Boolean, modifier: Modifier = Modifier, center: Boolean = false) {
    val c = LocalContext.current.container
    val settings = c.store.state.collectAsStateWithLifecycle().value.settings
    val lyrics by produceState<Lyrics?>(null, track.id) { value = runCatching { c.lyrics.lyrics(track) }.getOrNull() }
    val roman by produceState(emptyList<String?>(), lyrics, settings.romanizeLyrics) {
        val l = lyrics
        value = if (settings.romanizeLyrics && l != null) runCatching {
            c.romanizedLyrics(track.id, if (l.isSynced) l.synced.map { it.text } else l.plain.orEmpty().lines())
        }.getOrDefault(emptyList()) else emptyList()
    }
    val l = lyrics
    val align = if (center) TextAlign.Center else TextAlign.Start
    if (l == null) {
        Text(tr("Lirik belum tersedia untuk lagu ini.", "No lyrics for this song yet."), color = Dk.Muted, fontSize = 13.sp,
            textAlign = align, modifier = modifier.padding(top = 8.dp))
        return
    }
    val bright = if (small) Sp.Text else Color.White
    val pastC = if (small) Dk.Muted.copy(alpha = 0.6f) else Sp.shade(0xFFB8CCE2).copy(alpha = 0.4f)
    val nextC = if (small) Dk.Muted else Sp.shade(0xFFB8CCE2).copy(alpha = 0.6f)
    val listState = rememberLazyListState()
    if (l.isSynced) {
        val pos by player.position.collectAsStateWithLifecycle()
        val lines = l.synced
        val active = lines.indexOfLast { it.timeMs <= pos.positionMs }.coerceAtLeast(0)
        LaunchedEffect(active) { listState.animateScrollToItem((active - 2).coerceAtLeast(0)) }
        SmoothLazyColumn(modifier, state = listState, contentPadding = PaddingValues(bottom = if (small) 120.dp else 240.dp)) {
            itemsIndexed(lines) { i, line ->
                LyricLine(
                    line.text, roman.getOrNull(i), align,
                    color = when { i == active -> bright; i < active -> pastC; else -> nextC },
                    size = if (small) (if (i == active) 19.sp else 16.sp) else (if (i == active) 40.sp else 30.sp),
                    serif = !small,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .then(if (settings.tapLyricsToSeek) Modifier.clickable { player.seekTo(line.timeMs) } else Modifier)
                        .padding(vertical = if (small) 5.dp else 10.dp),
                )
            }
        }
    } else {
        val lines = l.plain.orEmpty().lines()
        SmoothLazyColumn(modifier, state = listState) {
            itemsIndexed(lines) { i, line ->
                LyricLine(line, roman.getOrNull(i), align, color = bright, size = if (small) 15.sp else 26.sp, serif = !small,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun LyricLine(text: String, roman: String?, align: TextAlign, color: Color, size: TextUnit, serif: Boolean, modifier: Modifier) {
    Column(modifier) {
        Text(
            text.ifBlank { "♪" }, color = color, fontSize = size, lineHeight = size * 1.25f, textAlign = align,
            fontWeight = FontWeight.SemiBold, fontFamily = if (serif) InterFont else null, modifier = Modifier.fillMaxWidth(),
        )
        if (!roman.isNullOrBlank()) Text(
            roman, color = color.copy(alpha = color.alpha * 0.7f), fontSize = size * 0.6f, textAlign = align,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        )
    }
}

/** What plays next: your queue first, then Autoplay's picks. Songs move by dragging their "≡" handle. */
@Composable
fun QueueView(ui: PlayerUi, player: PlayerController, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val auto = { e: QueueEntry -> ui.queueAuto.getOrElse(e.place) { false } }
    val order = rememberDragOrder(remember(ui.upcoming, ui.queue) { queueEntries(ui.upcoming, ui.queue) })
    val listState = rememberLazyListState()
    val drag = rememberReorderableLazyListState(listState) { from, to ->
        order.move(from, to, keyOf = { it.key }, canMove = { a, b -> auto(a) == auto(b) })
    }
    val mine = order.items.filterNot(auto)
    val recommended = order.items.filter(auto)
    val head = if (onDark) Sp.shade(0xFF8FB2D6) else Dk.Muted
    SmoothLazyColumn(modifier, state = listState) {
        fun section(key: String, title: String, entries: List<QueueEntry>, top: Dp) {
            if (entries.isEmpty()) return
            item(key = key) { Text(title, color = head, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 6.dp, top = top, bottom = 6.dp)) }
            items(entries, key = { it.key }) { e ->
                val i = e.place
                ReorderableItem(drag, key = e.key) { dragging ->
                    QueueItem(ui.queue[i], onDark, dragging, { player.skipToIndex(i) }, { player.removeAt(i) }) {
                        DragHandle(order, onDrop = { now -> player.moveUpcoming(now.map { it.place }) }, tint = head, size = 18.dp)
                    }
                }
            }
        }
        section("h-mine", tr("Antrean kamu · ${mine.size} lagu", "Your queue · ${mine.size} songs"), mine, 0.dp)
        section("h-auto", tr("Berikutnya dari rekomendasi", "Next from recommendations"), recommended, if (mine.isEmpty()) 0.dp else 10.dp)
        if (order.items.isEmpty()) item(key = "finding") {
            Text(tr("Mencari lagu yang mirip…", "Finding similar songs…"), color = head, fontSize = 13.sp, modifier = Modifier.padding(6.dp))
        }
    }
}

@Composable
private fun QueueItem(t: Track, onDark: Boolean, dragging: Boolean, onClick: () -> Unit, onRemove: () -> Unit, handle: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (dragging) Modifier.clip(RoundedCornerShape(12.dp)).background(if (onDark) Sp.shade(0xFF1B3350) else Sp.CardHigh) else Modifier)
            .hoverBg(RoundedCornerShape(12.dp), if (onDark) Color.White.copy(alpha = 0.05f) else null)
            .clickable(onClick = onClick).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(t.artworkUrl, 40.dp, shape = RoundedCornerShape(10.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (onDark) Color.White else Sp.Text)
            Text(t.artistLine, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (onDark) Sp.shade(0xFF8FB2D6) else Dk.Muted)
        }
        if (t.durationMs > 0) Text(formatTime(t.durationMs), fontSize = 12.sp, color = if (onDark) Sp.shade(0xFF8FB2D6) else Dk.Muted)
        DkIconButton(Icons.Default.Close, tr("Hapus dari antrean", "Remove from queue"), onRemove, size = 28.dp, iconSize = 14.dp)
        handle()
    }
}
