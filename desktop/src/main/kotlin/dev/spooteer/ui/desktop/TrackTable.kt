package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.data.model.Track
import dev.spooteer.download.DlState
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.LikeButton
import dev.spooteer.ui.components.TrackMenuAction
import dev.spooteer.ui.components.formatTime
import dev.spooteer.ui.screens.SortBy
import dev.spooteer.ui.screens.TrackSort
import dev.spooteer.ui.theme.Sp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.rotate

/**
 * Column titles above a [TrackLine] list. With [onSort], JUDUL and DURASI can be clicked to
 * order the list by them (an arrow shows which one and which way), like on Spotify.
 */
@Composable
fun TrackHeader(
    showAlbum: Boolean = true, modifier: Modifier = Modifier, sort: TrackSort? = null, onSort: ((SortBy) -> Unit)? = null,
    /** The rows end with a "≡" handle ([DragHandleWidth]): keeps the columns lined up. */
    handles: Boolean = false,
) {
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val style = Modifier
        Text("#", color = Dk.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = style.width(34.dp))
        Spacer(Modifier.width(58.dp))
        Box(Modifier.weight(2.2f)) { HeaderCell(tr("JUDUL", "TITLE"), SortBy.TITLE, sort, onSort) }
        if (showAlbum) Text("ALBUM", color = Dk.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1.3f).padding(start = 14.dp))
        Spacer(Modifier.width(36.dp + 36.dp + 32.dp - 24.dp))
        Box(Modifier.width(52.dp + 24.dp), contentAlignment = Alignment.CenterEnd) { HeaderCell(tr("DURASI", "TIME"), SortBy.DURATION, sort, onSort, end = true) }
        if (handles) Spacer(Modifier.width(DragHandleWidth))
    }
}

/** Width of the "≡" handle at the end of a movable row (18 dp icon + 10 dp padding each side). */
val DragHandleWidth = 38.dp

@Composable
private fun HeaderCell(label: String, option: SortBy, sort: TrackSort?, onSort: ((SortBy) -> Unit)?, end: Boolean = false) {
    val active = sort?.by == option
    val color by animateColorAsState(if (active) Sp.Accent else Dk.Muted, tween(160), label = "headColor")
    val turn by animateFloatAsState(if (active && sort?.descending == true) 180f else 0f, tween(220, easing = FastOutSlowInEasing), label = "headArrow")
    Row(
        Modifier.clip(RoundedCornerShape(6.dp))
            .then(if (onSort != null) Modifier.clickable { onSort(option) }.handCursor() else Modifier)
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (end) HeaderArrow(active, turn)
        Text(label, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        if (!end) HeaderArrow(active, turn)
    }
}

@Composable
private fun HeaderArrow(active: Boolean, turn: Float) {
    AnimatedVisibility(active, enter = fadeIn(tween(140)) + expandHorizontally(tween(160)), exit = fadeOut(tween(120)) + shrinkHorizontally(tween(140))) {
        Icon(Icons.Default.ArrowUpward, null, tint = Sp.Accent, modifier = Modifier.padding(horizontal = 4.dp).size(13.dp).rotate(turn))
    }
}

/**
 * One song in a desktop list: number, cover, title/artist, album, offline dot, like, ⋯ and length.
 * Click plays, right click (or ⋯) opens the song's menu.
 */
@Composable
fun TrackLine(
    track: Track,
    number: Int?,
    isCurrent: Boolean,
    downloadState: DlState?,
    actions: List<TrackMenuAction>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showAlbum: Boolean = true,
    showArt: Boolean = true,
    unavailable: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    /** After the length, e.g. the "≡" handle to move the song. */
    trailing: (@Composable () -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth()
                .hoverBg(RoundedCornerShape(14.dp), selected = if (menu) Dk.Selected else null)
                .clickable(onClick = onClick)
                .onRightClick { menu = true }
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .then(if (unavailable) Modifier.alpha(0.45f) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) leading()
            else if (number != null) Text(
                if (isCurrent) "♪" else "$number",
                color = if (isCurrent) Sp.Accent else Dk.Muted, fontFamily = InterFont, fontSize = 15.sp,
                modifier = Modifier.width(34.dp),
            )
            if (showArt) {
                CoverArt(track.artworkUrl, 44.dp, shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(2.2f)) {
                Text(
                    track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                    color = if (isCurrent) Sp.Accent else Sp.Text,
                )
                Text(
                    when {
                        unavailable -> tr("Tidak ada di YouTube Music", "Not on YouTube Music") + " • ${track.artistLine}"
                        track.video -> "Video • ${track.artistLine}"
                        else -> track.artistLine
                    },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp, color = Dk.Muted,
                )
            }
            if (showAlbum) Text(
                track.album.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp, color = Dk.Muted,
                modifier = Modifier.weight(1.3f).padding(start = 14.dp),
            )
            Box(Modifier.width(36.dp), contentAlignment = Alignment.Center) { OfflineDot(downloadState) }
            LikeButton(track, Modifier.size(36.dp))
            MoreButtonFor(actions) { menu = it }
            Text(
                if (track.durationMs > 0) formatTime(track.durationMs) else "", fontSize = 13.sp, color = Dk.Muted,
                textAlign = TextAlign.End, modifier = Modifier.width(52.dp),
            )
            trailing?.invoke()
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 60.dp)) { TrackMenu(menu, actions) { menu = false } }
    }
}

@Composable
private fun MoreButtonFor(actions: List<TrackMenuAction>, onOpen: (Boolean) -> Unit) {
    if (actions.isEmpty()) { Spacer(Modifier.width(32.dp)); return }
    DkIconButton(
        androidx.compose.material.icons.Icons.Default.MoreHoriz, tr("Opsi lainnya", "More options"),
        { onOpen(true) }, size = 32.dp, iconSize = 18.dp,
    )
}

/** Blue dot = saved offline; spinner while downloading; empty ring otherwise. */
@Composable
fun OfflineDot(state: DlState?) {
    when (state) {
        DlState.DONE -> Box(Modifier.size(10.dp).clip(CircleShape).background(Sp.shade(0xFF00A9FF)))
        DlState.DOWNLOADING, DlState.QUEUED -> CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = Sp.Accent)
        else -> Spacer(Modifier.size(10.dp))
    }
}

@Composable
fun Gap(h: Int) = Spacer(Modifier.size(h.dp))

val RowGap = Arrangement.spacedBy(2.dp)
