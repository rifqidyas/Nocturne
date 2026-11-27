package dev.spooteer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp

/**
 * What every song row needs to know about your library: liked or not, and whether it
 * is already in one of your playlists (made here or imported from Spotify).
 * Built once per change at the root, so rows only look things up in sets.
 */
@Immutable
class TrackMarks(
    private val liked: Set<String>,
    /** Track ids and their YouTube video ids, so a search result matches an imported Spotify song. */
    private val inPlaylists: Set<String>,
    private val matches: Map<String, String>,
) {
    fun isLiked(t: Track) = t.id in liked
    fun inPlaylist(t: Track): Boolean =
        t.id in inPlaylists || (if (t.isYouTube) t.sourceId else matches[t.id])?.let { it in inPlaylists } == true

    companion object {
        val Empty = TrackMarks(emptySet(), emptySet(), emptyMap())

        fun of(liked: List<Track>, playlists: List<LocalPlaylist>, matches: Map<String, String>): TrackMarks {
            val ids = HashSet<String>()
            playlists.forEach { p ->
                p.tracks.forEach { t ->
                    ids += t.id
                    (if (t.isYouTube) t.sourceId else matches[t.id])?.let { ids += it }
                }
            }
            return TrackMarks(liked.mapTo(HashSet()) { it.id }, ids, matches)
        }
    }
}

/** Dynamic (not static): a like only recomposes the rows that read it, not the whole app. */
val LocalTrackMarks = compositionLocalOf { TrackMarks.Empty }

/** Small blue tick in a circle: "this song is already in one of your playlists". */
@Composable
fun InPlaylistBadge(size: Dp = 14.dp) {
    Box(
        Modifier.size(size).background(Sp.Accent, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Check, tr("Ada di playlist", "In a playlist"), tint = Sp.OnAccent, modifier = Modifier.size(size * 0.72f))
    }
}

/** Heart next to a song: tap to add to / remove from Liked Songs; blue when liked, with a little pop. */
@Composable
fun LikeButton(track: Track, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val liked = LocalTrackMarks.current.isLiked(track)
    val tint by animateColorAsState(if (liked) Sp.Accent else Sp.TextDim, tween(180), label = "heart")
    val pop = remember { Animatable(1f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(liked) {
        if (first[0]) { first[0] = false; return@LaunchedEffect }
        if (liked) {
            pop.snapTo(0.7f)
            pop.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 600f))
        }
    }
    IconButton(onClick = { dev.spooteer.ui.screens.toggleLike(context, track) }, modifier = modifier) {
        Icon(
            if (liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            if (liked) tr("Hapus dari Disukai", "Remove from Liked") else tr("Tambahkan ke Disukai", "Add to Liked"),
            tint = tint,
            modifier = Modifier.size(22.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
        )
    }
}
