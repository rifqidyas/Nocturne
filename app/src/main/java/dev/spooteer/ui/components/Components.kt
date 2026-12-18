package dev.spooteer.ui.components

import dev.spooteer.i18n.tr

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Explicit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.Track
import dev.spooteer.download.DlState
import dev.spooteer.ui.theme.Sp

/** Layout tokens: one place to keep spacing consistent (and less crowded). */
object Dim {
    val ScreenPad = 20.dp
    val SectionGap = 28.dp
    val CardRadius = 14.dp
    val CardSize = 148.dp
    val VideoCardWidth = 236.dp
    val RowArt = 52.dp
}

/** Cards shrink slightly while pressed: a cheap, GPU-only feedback (no relayout). */
fun Modifier.pressScale(onClick: () -> Unit): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.96f else 1f, spring(stiffness = 900f), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = source, indication = null, onClick = onClick)
}

@Composable
fun CoverArt(url: String?, size: Dp, modifier: Modifier = Modifier, shape: Shape = RoundedCornerShape(10.dp)) {
    Box(modifier.size(size).clip(shape).background(Sp.CardHigh), contentAlignment = Alignment.Center) {
        if (url == null) Icon(Icons.Default.MusicNote, null, tint = Sp.TextMuted, modifier = Modifier.size(size / 2.5f))
        else AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

@Composable
private fun VideoThumb(url: String?, modifier: Modifier, small: Boolean) {
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(if (small) 8.dp else Dim.CardRadius)).background(Sp.CardHigh)) {
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Default.PlayArrow, null, tint = Color.White, modifier = Modifier.size(if (small) 10.dp else 14.dp))
            if (!small) Text("VIDEO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

data class TrackMenuAction(val label: String, val onClick: () -> Unit)

@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    downloadState: DlState?,
    onClick: () -> Unit,
    actions: List<TrackMenuAction>,
    showArt: Boolean = true,
    index: Int? = null,
    /** Not on YouTube Music: shown greyed out, with the reason instead of the artist. */
    unavailable: Boolean = false,
    /** Blue tick when the song is in one of your playlists (off inside a playlist itself). */
    markInPlaylist: Boolean = true,
    /** After the ⋮ menu, e.g. the "≡" handle to move the song. */
    trailing: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val marks = LocalTrackMarks.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = Dim.ScreenPad, end = 8.dp, top = 7.dp, bottom = 7.dp)
            .then(if (unavailable) Modifier.alpha(0.45f) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (index != null && !showArt) {
            Text("$index", color = Sp.TextDim, modifier = Modifier.width(30.dp), style = MaterialTheme.typography.bodyMedium)
        }
        if (showArt) {
            if (track.video) VideoThumb(track.artworkUrl, Modifier.width(92.dp), small = true)
            else CoverArt(track.artworkUrl, Dim.RowArt, shape = RoundedCornerShape(8.dp))
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium,
                color = if (isCurrent) Sp.Accent else Sp.Text, style = MaterialTheme.typography.bodyLarge,
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (markInPlaylist && marks.inPlaylist(track)) {
                    InPlaylistBadge()
                    Spacer(Modifier.width(5.dp))
                }
                when (downloadState) {
                    DlState.DONE -> {
                        Icon(Icons.Default.DownloadForOffline, tr("Diunduh", "Downloaded"), tint = Sp.Accent, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    DlState.DOWNLOADING, DlState.QUEUED -> {
                        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = Sp.Accent)
                        Spacer(Modifier.width(4.dp))
                    }
                    else -> {}
                }
                if (track.explicit) {
                    Icon(Icons.Default.Explicit, tr("Eksplisit", "Explicit"), tint = Sp.TextDim, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    when {
                        unavailable -> tr("Tidak ada di YouTube Music", "Not on YouTube Music") + " • ${track.artistLine}"
                        track.video -> "Video • ${track.artistLine}"
                        else -> track.artistLine
                    },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        LikeButton(track)
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, tr("Opsi", "Options"), tint = Sp.TextDim) }
            DropdownMenu(
                expanded = menu, onDismissRequest = { menu = false },
                containerColor = Sp.CardHigh, shape = RoundedCornerShape(14.dp),
            ) {
                actions.forEach { a -> DropdownMenuItem(text = { Text(a.label) }, onClick = { menu = false; a.onClick() }) }
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun CollectionCard(ref: CollectionRef, onClick: () -> Unit, size: Dp = Dim.CardSize) {
    val round = ref.kind == CollectionType.ARTIST
    Column(Modifier.width(size).pressScale(onClick)) {
        CoverArt(ref.artworkUrl, size, shape = if (round) CircleShape else RoundedCornerShape(Dim.CardRadius))
        Spacer(Modifier.height(10.dp))
        Text(ref.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
            modifier = if (round) Modifier.fillMaxWidth() else Modifier)
        if (ref.subtitle.isNotBlank()) {
            Text(ref.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun VideoCard(track: Track, onClick: () -> Unit) {
    Column(Modifier.width(Dim.VideoCardWidth).pressScale(onClick)) {
        VideoThumb(track.artworkUrl, Modifier.fillMaxWidth(), small = false)
        Spacer(Modifier.height(10.dp))
        Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
        Text(track.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = modifier.padding(horizontal = Dim.ScreenPad))
}

@Composable
fun Carousel(title: String, items: List<CollectionRef>, onOpen: (CollectionRef) -> Unit) {
    Column(Modifier.padding(top = Dim.SectionGap)) {
        SectionTitle(title)
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Dim.ScreenPad), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(items.distinctBy { it.id }, key = { it.id }) { CollectionCard(it, onClick = { onOpen(it) }) }
        }
    }
}

@Composable
fun VideoCarousel(title: String, videos: List<Track>, onPlay: (Int) -> Unit) {
    Column(Modifier.padding(top = Dim.SectionGap)) {
        SectionTitle(title)
        Spacer(Modifier.height(14.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = Dim.ScreenPad), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            items(videos.size, key = { videos[it].id }) { i -> VideoCard(videos[i], onClick = { onPlay(i) }) }
        }
    }
}

/** Compact tile used in the Home "shortcuts" grid. */
@Composable
fun ShortcutTile(ref: CollectionRef, onClick: () -> Unit, modifier: Modifier = Modifier, art: @Composable (() -> Unit)? = null) {
    Row(
        modifier.height(58.dp).clip(RoundedCornerShape(12.dp)).background(Sp.Card).pressScale(onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        art?.invoke() ?: CoverArt(ref.artworkUrl, 58.dp, shape = RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp))
        Text(
            ref.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(CircleShape)
            .background(if (selected) Sp.Accent else Sp.Card)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) Sp.OnAccent else Sp.Text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun ChipRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Dim.ScreenPad, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(labels.size) { i -> Chip(labels[i], i == selected) { onSelect(i) } }
    }
}

@Composable
fun LoadingBox(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(56.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = Sp.Accent, strokeWidth = 3.dp, modifier = Modifier.size(30.dp))
    }
}

@Composable
fun ErrorBox(message: String, onRetry: (() -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(message, color = Sp.TextDim, style = MaterialTheme.typography.bodyMedium)
        if (onRetry != null) TextButton(onClick = onRetry) { Text(tr("Coba lagi", "Try again"), color = Sp.Accent) }
    }
}

fun formatTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
