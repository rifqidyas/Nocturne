package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Lyrics
import dev.spooteer.data.model.Mood
import dev.spooteer.data.model.Track
import dev.spooteer.i18n.Lang
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.screens.Load
import dev.spooteer.ui.screens.openArtistOf
import dev.spooteer.ui.screens.rememberRefreshableLoad
import dev.spooteer.ui.theme.Sp
import dev.spooteer.ui.theme.rememberArtworkColor
import java.util.Calendar

/** Below this height the column scrolls instead of squeezing its slots. */
private val MinColumn = 780.dp

/**
 * The right column of the glass sheet. The same five slots whether or not a song plays, so
 * nothing jumps when playback starts or stops; only the first and last change what they show:
 *  1. Continue (last song) → the playing song's lyrics; about a third of the column
 *  2. This week: listening time and a bar per day
 *  3. Favourite artists (three round photos)
 *  4. Quick moods
 *  5. Recommended songs → up next in the queue; fills the rest, as many songs as fit
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RightColumn(
    ui: PlayerUi,
    player: PlayerController,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onMood: (Mood) -> Unit,
    onOpen: (CollectionRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val track = ui.track

    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxHeight()) {
    val height = if (maxHeight > MinColumn) maxHeight else MinColumn
    val topSlot = (height * 0.34f).coerceIn(210.dp, 340.dp)
    Column(
        Modifier.fillMaxSize().smoothVerticalScroll().height(height)
            .padding(start = 14.dp, end = 16.dp, top = 18.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 1
        androidx.compose.animation.Crossfade(track, animationSpec = androidx.compose.animation.core.tween(260), label = "slot1") { t ->
            if (t != null) LyricsCard(t, player, onLyrics, topSlot)
            else ContinueCard(local.recent.filterNot { it.video }, player, topSlot)
        }

        // 2
        WeekCard(local.playHistory)

        // 3
        val artists = local.plays.values.groupBy { it.track.artists.firstOrNull().orEmpty() }
            .filterKeys { it.isNotBlank() }
            .map { (artist, stats) -> Triple(artist, stats.sumOf { it.count }, stats.maxBy { it.count }.track) }
            .sortedByDescending { it.second }.take(3)
        Column {
            Heading(tr("Artis favoritmu", "Your favourite artists"))
            if (artists.isEmpty()) Muted(tr("Muncul setelah kamu memutar beberapa lagu.", "Shows up after you play a few songs."))
            else Row(Modifier.fillMaxWidth()) {
                artists.forEach { (artist, count, t) ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { openArtistOf(context, t, onOpen) }.handCursor().padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CoverArt(t.artworkUrl, 60.dp, shape = CircleShape)
                        Spacer(Modifier.height(6.dp))
                        Text(artist, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 4.dp))
                        Text(tr("$count kali", "$count plays"), fontSize = 10.5.sp, color = Dk.Muted)
                    }
                }
                repeat(3 - artists.size) { Spacer(Modifier.weight(1f)) }
            }
        }

        // 4
        val (home, _, _) = rememberRefreshableLoad("home", Lang.youtubeCode, false, fresh = { c.youtubeMusic.homeFeed(fresh = true) }) { c.youtubeMusic.homeFeed() }
        val moods = (home.value as? Load.Ok)?.data?.moods.orEmpty().take(6)
        if (moods.isNotEmpty()) Column {
            Heading(tr("Mood cepat", "Quick moods"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                moods.forEach { m ->
                    Text(
                        m.title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Sp.tintFor(m.title)).hoverBg(RoundedCornerShape(10.dp), Color.White.copy(alpha = 0.12f))
                            .clickable { onMood(m) }.handCursor().padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // 5
        androidx.compose.animation.Crossfade(
            track != null, Modifier.weight(1f).fillMaxWidth(),
            animationSpec = androidx.compose.animation.core.tween(260), label = "slot5",
        ) { on ->
            if (on) UpNext(ui, player, onQueue) else Recommended(ui, player)
        }
    }
    }
}

/** How many [SongRow]s (50dp each) fit under a heading in the space this slot got. */
@Composable
private fun RowsThatFit(content: @Composable (Int) -> Unit) =
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        content(((maxHeight - 30.dp) / 50.dp).toInt().coerceAtLeast(1))
    }

@Composable
private fun Heading(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp, start = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun Muted(text: String) = Text(text, fontSize = 12.sp, color = Dk.Muted, lineHeight = 17.sp, modifier = Modifier.padding(start = 2.dp))

/** Slot 1 with nothing playing: the last song, to pick up where you left off, and the ones before it. */
@Composable
private fun ContinueCard(recent: List<Track>, player: PlayerController, height: androidx.compose.ui.unit.Dp) {
    val last = recent.firstOrNull()
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().height(height).clip(shape)
            .background(Brush.linearGradient(listOf(Sp.Accent.copy(alpha = 0.18f), Dk.Panel)))
            .border(1.dp, Dk.Edge, shape).padding(16.dp),
    ) {
        Text(if (last != null) tr("Lanjutkan", "Continue") else tr("Mulai dengarkan", "Start listening"),
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text)
        Spacer(Modifier.height(12.dp))
        if (last == null) Muted(tr("Cari lagu di kolom Cari, atau impor playlist Spotify-mu.", "Search for a song, or import your Spotify playlist."))
        else if (recent.size < 2) {
            // Only one song so far: show its cover big instead of an empty list.
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CoverArt(last.artworkUrl, if (maxHeight < maxWidth) maxHeight else maxWidth, shape = RoundedCornerShape(14.dp))
            }
            Spacer(Modifier.height(12.dp))
            ContinueRow(last, recent, player, cover = false)
        } else {
            // Earlier songs, as many as fit above the main row.
            Column(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                recent.drop(1).take(4).forEachIndexed { i, t ->
                    Row(
                        Modifier.fillMaxWidth().hoverBg(RoundedCornerShape(10.dp)).clickable { player.play(recent, i + 1) }.handCursor()
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverArt(t.artworkUrl, 32.dp, shape = RoundedCornerShape(7.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(t.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text.copy(alpha = 0.85f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            ContinueRow(last, recent, player)
        }
    }
}

@Composable
private fun ContinueRow(last: Track, recent: List<Track>, player: PlayerController, cover: Boolean = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (cover) {
                CoverArt(last.artworkUrl, 58.dp, shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(last.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(last.artistLine, fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(Dk.Primary).clickable { player.play(recent, 0) }.handCursor(),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Default.PlayArrow, tr("Putar", "Play"), tint = Dk.OnPrimary, modifier = Modifier.size(24.dp)) }
        }
}

/**
 * Slot 1 while a song plays: the line before, the line being sung and as many following lines as
 * fit, on the cover's colour; the last visible line fades out at the bottom.
 */
@Composable
private fun LyricsCard(track: Track, player: PlayerController, onOpen: () -> Unit, height: androidx.compose.ui.unit.Dp) {
    val c = LocalContext.current.container
    val lyrics by produceState<Lyrics?>(null, track.id) { value = runCatching { c.lyrics.lyrics(track) }.getOrNull() }
    val tint by rememberArtworkColor(track.artworkUrl, Sp.Accent)
    // Night ink with a third of the cover's colour: the song colours the panel, quietly.
    val bg = androidx.compose.ui.graphics.lerp(Sp.shade(0xFF141821), tint, 0.32f)
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier.fillMaxWidth().height(height).clip(shape).background(bg).border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .clickable(onClick = onOpen).handCursor().padding(start = 16.dp, end = 8.dp, top = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Lirik", "Lyrics"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, modifier = Modifier.weight(1f))
            DkIconButton(Icons.Default.OpenInFull, tr("Perbesar lirik", "Expand lyrics"), onOpen, tint = Color.White, size = 30.dp, iconSize = 15.dp)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Column(Modifier.fillMaxWidth().padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val l = lyrics
                when {
                    l == null -> Text(tr("Lirik belum tersedia untuk lagu ini.", "No lyrics for this song yet."), fontSize = 13.sp, color = Color.White.copy(alpha = 0.75f))
                    l.isSynced -> {
                        val pos by player.position.collectAsStateWithLifecycle()
                        val active = l.synced.indexOfLast { it.timeMs <= pos.positionMs }
                        val from = (active - 1).coerceAtLeast(0)
                        l.synced.drop(from).take(14).forEachIndexed { i, line ->
                            val current = from + i == active
                            Text(
                                line.text.ifBlank { "♪" },
                                fontSize = if (current) 18.sp else 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = if (current) 23.sp else 18.sp,
                                color = when {
                                    current -> Color.White
                                    from + i < active -> Color.White.copy(alpha = 0.42f)
                                    else -> Color.White.copy(alpha = 0.62f)
                                },
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    else -> Text(l.plain.orEmpty().lines().filter { it.isNotBlank() }.take(16).joinToString("\n"), fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold, color = Color.White, lineHeight = 20.sp)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(36.dp)
                .background(Brush.verticalGradient(listOf(bg.copy(alpha = 0f), bg))))
        }
    }
}

/** Slot 2: listening time over the last seven days, with a bar per day (today highlighted). */
@Composable
private fun WeekCard(history: List<dev.spooteer.data.local.HistoryEntry>) {
    val day = 24L * 60 * 60 * 1000
    val start = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, -6)
    }.timeInMillis
    val perDay = LongArray(7)
    var songs = 0
    history.forEach { e ->
        val d = ((e.playedAt - start) / day).toInt()
        if (d in 0..6) { perDay[d] += e.track.durationMs.coerceAtLeast(0); songs++ }
    }
    val totalMin = perDay.sum() / 60_000
    val max = perDay.maxOrNull()?.coerceAtLeast(1) ?: 1
    // Day initials, Sunday first (Calendar.SUNDAY = 1).
    val initials = if (Lang.english) "SMTWTFS" else "MSSRKJS"
    val firstDay = Calendar.getInstance().apply { timeInMillis = start }.get(Calendar.DAY_OF_WEEK) - 1
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Dk.Panel).padding(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(if (totalMin >= 60) "${totalMin / 60}j ${totalMin % 60}m".let { if (Lang.english) it.replace("j", "h") else it } else "${totalMin}m",
                fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text)
            Spacer(Modifier.width(8.dp))
            Text(tr("minggu ini · $songs lagu", "this week · $songs songs"), fontSize = 11.5.sp, color = Dk.Muted,
                modifier = Modifier.padding(bottom = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(56.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            perDay.forEachIndexed { i, ms ->
                val f = (ms.toFloat() / max).coerceIn(0.06f, 1f)
                Box(Modifier.weight(1f).fillMaxHeight(f).clip(RoundedCornerShape(4.dp))
                    .background(if (i == 6) Sp.Accent else Sp.Accent.copy(alpha = 0.3f)))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(7) { i ->
                Text(initials[(firstDay + i) % 7].toString(), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
                    color = if (i == 6) Sp.Text else Dk.Muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** Slot 5 with nothing playing: a few songs to start with (recommendations, else recent ones). */
@Composable
private fun Recommended(ui: PlayerUi, player: PlayerController) {
    val c = LocalContext.current.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val (forYou, _, _) = rememberRefreshableLoad(
        "for-you", Lang.youtubeCode, fresh = { c.recommender.forYou(Lang.youtubeCode, fresh = true) },
    ) { c.recommender.forYou(Lang.youtubeCode) }
    val picks = (forYou.value as? Load.Ok)?.data?.sections.orEmpty().firstOrNull { it.tracks.isNotEmpty() }?.tracks.orEmpty()
        .ifEmpty { local.playHistory.map { it.track }.distinctBy { it.id } }
        .filterNot { it.video || it.id == ui.track?.id }
    RowsThatFit { fit -> Column {
        Heading(tr("Rekomendasi", "Recommended"))
        if (picks.isEmpty()) Muted(tr("Putar beberapa lagu dulu, nanti rekomendasinya muncul di sini.", "Play a few songs and recommendations show up here."))
        picks.take(fit).forEachIndexed { i, t ->
            SongRow(t, onClick = { player.play(picks, i) }) {
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(Sp.Text).clickable { player.play(picks, i) }.handCursor(),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.PlayArrow, tr("Putar", "Play"), tint = Dk.Window, modifier = Modifier.size(18.dp)) }
            }
        }
    } }
}

/** Slot 5 while a song plays: the next songs in the queue, as many as fit. */
@Composable
private fun UpNext(ui: PlayerUi, player: PlayerController, onQueue: () -> Unit) = RowsThatFit { fit ->
    val next = ui.upcoming.take(fit)
    Column {
        Heading(tr("Berikutnya", "Up next")) {
            Text(tr("Buka antrean", "Open queue"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Dk.Muted,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onQueue).handCursor().padding(horizontal = 6.dp, vertical = 3.dp))
        }
        if (next.isEmpty()) Muted(tr("Antrean kosong setelah lagu ini.", "Nothing queued after this song."))
        next.forEach { i ->
            val t = ui.queue[i]
            SongRow(t, onClick = { player.skipToIndex(i) }) {
                Text(formatDuration(t.durationMs), fontSize = 11.sp, color = Dk.Muted)
            }
        }
    }
}

@Composable
private fun SongRow(t: Track, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().hoverBg(RoundedCornerShape(12.dp)).clickable(onClick = onClick).handCursor().padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(t.artworkUrl, 40.dp, shape = RoundedCornerShape(9.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t.artistLine, fontSize = 11.5.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        trailing()
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0) return ""
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
