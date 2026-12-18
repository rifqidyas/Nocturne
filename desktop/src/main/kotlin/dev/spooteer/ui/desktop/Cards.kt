package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.ui.screens.DownloadsGradient
import dev.spooteer.ui.screens.LikedGradient
import dev.spooteer.ui.theme.Sp

/** Cover of a collection: its picture, or the soft gradient + icon for Liked / Downloads. */
@Composable
fun RefArt(ref: CollectionRef, size: Dp?, modifier: Modifier = Modifier, radius: Dp = 18.dp) {
    val shape = if (ref.kind == CollectionType.ARTIST) CircleShape else RoundedCornerShape(radius)
    val m = (if (size != null) modifier.size(size) else modifier.fillMaxWidth().aspectRatio(1f)).clip(shape)
    when (ref.kind) {
        CollectionType.LIKED -> Box(m.background(Brush.linearGradient(LikedGradient)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.fillMaxSize(0.38f))
        }
        CollectionType.DOWNLOADS -> Box(m.background(Brush.linearGradient(DownloadsGradient)), contentAlignment = Alignment.Center) {
            Icon(Icons.Default.FileDownload, null, tint = Color.White, modifier = Modifier.fillMaxSize(0.38f))
        }
        else -> Box(m.background(tintBrush(ref.id))) {
            if (ref.artworkUrl != null) AsyncImage(ref.artworkUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Behind a cover (and while it loads): a soft gradient of the collection's blue tint. */
@Composable
fun tintBrush(id: String): Brush = Sp.tintFor(id).let { Brush.linearGradient(listOf(it, it.copy(alpha = 0.75f))) }

/** Grid / row card: cover with title and subtitle under it. */
@Composable
fun RefCard(ref: CollectionRef, onClick: () -> Unit, modifier: Modifier = Modifier, badge: String? = null) {
    Column(
        modifier.hoverBg(RoundedCornerShape(20.dp)).clickable(onClick = onClick).handCursor().padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box {
            RefArt(ref, null)
            if (badge != null) Text(
                badge, color = Sp.shade(0xFFA0E9FF), fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(8.dp))
                    .background(Sp.shade(0xBF04182E)).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        Column {
            Text(ref.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ref.subtitle.isNotBlank()) Text(ref.subtitle, fontSize = 12.sp, color = Dk.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A titled horizontal row of [RefCard]s. */
@Composable
fun CardRow(title: String, items: List<CollectionRef>, onOpen: (CollectionRef) -> Unit, cardWidth: Dp = 176.dp) {
    if (items.isEmpty()) return
    Column {
        SectionHead(title)
        Spacer(Modifier.height(8.dp))
        LazyRow(contentPadding = PaddingValues(horizontal = 0.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // Each card once (a feed can list the same page twice; the same key twice crashes the list).
            items(items.distinctBy { it.id }, key = { it.id }) { ref -> RefCard(ref, { onOpen(ref) }, Modifier.width(cardWidth)) }
        }
    }
}

/** Tall card with the picture filling it and the title on a dark fade at the bottom. */
@Composable
fun TallCard(ref: CollectionRef, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.width(184.dp).height(244.dp).clip(RoundedCornerShape(16.dp)).background(tintBrush(ref.id)).clickable(onClick = onClick).handCursor(),
    ) {
        if (ref.artworkUrl != null) AsyncImage(ref.artworkUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Sp.shade(0xE6050A12))))
        Column(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
            Text(ref.title, style = display(20.sp), color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (ref.subtitle.isNotBlank()) Text(ref.subtitle, color = Color.White.copy(alpha = 0.78f), fontSize = 12.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Wide row: cover, name, a line under it and an optional thin bar (offline share). */
@Composable
fun RefRow(ref: CollectionRef, onClick: () -> Unit, meta: String = ref.subtitle, progress: Float? = null, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(Dk.Panel)
            .hoverBg(RoundedCornerShape(16.dp)).clickable(onClick = onClick).handCursor().padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RefArt(ref, 60.dp, radius = 16.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(ref.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (progress != null) ThinBar(progress, Modifier.fillMaxWidth(), height = 3.dp)
        }
    }
}
