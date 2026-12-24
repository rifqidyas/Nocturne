package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.SearchPick
import dev.spooteer.data.model.Track
import dev.spooteer.data.ytmusic.SearchHints
import dev.spooteer.data.ytmusic.YtmItem
import dev.spooteer.i18n.tr
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** One line of the panel under the search field. [recent]: from before, so it can be removed. */
sealed interface SearchRow {
    val key: String

    data class Word(val text: String, val recent: Boolean) : SearchRow { override val key get() = "w:" + text.lowercase() }
    data class Song(val track: Track, val recent: Boolean) : SearchRow { override val key get() = "i:" + track.id }
    data class Page(val ref: CollectionRef, val recent: Boolean) : SearchRow { override val key get() = "i:" + ref.id }
    /** The full search for what's typed. */
    data class All(val query: String) : SearchRow { override val key get() = "all" }
    data object Browse : SearchRow { override val key get() = "browse" }
}

/** What the panel lists: earlier picks and searches while nothing is typed, otherwise what fits. */
fun searchRows(query: String, hints: SearchHints?, words: List<String>, picks: List<SearchPick>): List<SearchRow> {
    val q = query.trim()
    if (q.isEmpty()) return picks.take(6).mapNotNull { p ->
        p.track?.let { SearchRow.Song(it, true) } ?: p.ref?.let { SearchRow.Page(it, true) }
    } + words.take(4).map { SearchRow.Word(it, true) } + SearchRow.Browse
    val past = words.filter { it.contains(q, ignoreCase = true) }.take(2).map { SearchRow.Word(it, true) }
    val offered = hints?.words.orEmpty().map { SearchRow.Word(it, false) }
    val (exact, others) = hints?.items.orEmpty().take(5).map {
        when (it) { is YtmItem.Song -> it.track.title to SearchRow.Song(it.track, false); is YtmItem.Page -> it.ref.title to SearchRow.Page(it.ref, false) }
    }.partition { it.first.equals(q, ignoreCase = true) }
    return buildList {
        // Typed its whole name: that song or artist comes first.
        addAll(exact.map { it.second })
        // The typed words themselves are already the last line.
        addAll((past + offered).filterNot { it.text.equals(q, ignoreCase = true) }.distinctBy { it.key }.take(3))
        addAll(others.map { it.second })
        add(SearchRow.All(q))
    }
}

/** Asks for suggestions a moment after the last key; what was already asked comes back at once. */
@Composable
fun SearchHintsLoader(search: SearchState, load: suspend (String) -> SearchHints) {
    val q = search.query.trim()
    LaunchedEffect(q, search.open) {
        if (q.isEmpty()) { search.hints = null; search.hintsFailed = false; return@LaunchedEffect }
        if (!search.open) return@LaunchedEffect
        val key = q.lowercase()
        search.asked[key]?.let { search.hints = it; search.hintsFailed = false; return@LaunchedEffect }
        delay(200)
        try {
            val found = load(q)
            search.asked[key] = found
            search.hints = found
            search.hintsFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            search.hints = null
            search.hintsFailed = true
        }
    }
}

/** The panel under the search field. It lies over the page, which stays as it is. */
@Composable
fun SearchPanel(
    search: SearchState,
    onPick: (SearchRow, Boolean) -> Unit,
    onRemove: (SearchRow) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = search.rows
    val typed = search.query.isNotBlank()
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier.width(440.dp).shadow(18.dp, shape).clip(shape).background(if (Sp.isDark) Sp.shade(0xFF141B25) else Color.White)
            .border(1.dp, Dk.Edge, shape)
            .onGloballyPositioned { search.panelBounds = it.boundsInRoot() }
            // Empty spots of the panel don't click the page behind it.
            .pointerInput(Unit) { },
    ) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(6.dp)) {
            val recents = rows.any { it is SearchRow.Song || it is SearchRow.Page || it is SearchRow.Word }
            if (!typed && recents) Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Terakhir dicari", "Recent"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, modifier = Modifier.weight(1f))
                Text(tr("Hapus semua", "Clear all"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Dk.Muted,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClear).handCursor().padding(horizontal = 8.dp, vertical = 4.dp))
            }
            rows.forEach { row ->
                androidx.compose.runtime.key(row.key) {
                    PanelLine(row, search.selected == row.key, { play -> onPick(row, play) }, { onRemove(row) })
                }
            }
            if (typed && search.hintsFailed) Text(
                tr("Saran tidak bisa dimuat. Periksa koneksi internetmu.", "Couldn't load suggestions. Check your internet connection."),
                fontSize = 12.sp, color = Dk.Muted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dk.Line))
        Text(
            tr("↑ ↓ pilih   ·   Enter buka   ·   Shift + Enter putar", "↑ ↓ choose   ·   Enter open   ·   Shift + Enter play"),
            fontSize = 11.sp, color = Dk.Muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}

@Composable
private fun PanelLine(row: SearchRow, selected: Boolean, onPick: (Boolean) -> Unit, onRemove: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) view.bringIntoView() }
    val art = row is SearchRow.Song || row is SearchRow.Page
    Row(
        Modifier.fillMaxWidth().height(if (art) 54.dp else 38.dp).bringIntoViewRequester(view)
            .hoverable(source).hoverBg(RoundedCornerShape(10.dp), selected = if (selected) Dk.Selected else null)
            .clickable { onPick(false) }.handCursor().semantics { this.selected = selected }
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (row) {
            is SearchRow.Song -> {
                CoverArt(row.track.artworkUrl, 42.dp, shape = RoundedCornerShape(8.dp))
                Names(row.track.title, listOf(if (row.track.video) "Video" else tr("Lagu", "Song"), row.track.artistLine), Modifier.weight(1f))
            }
            is SearchRow.Page -> {
                RefArt(row.ref, 42.dp, radius = 8.dp)
                Names(row.ref.title, listOf(pageLine(row.ref)), Modifier.weight(1f))
            }
            is SearchRow.Word -> Line(if (row.recent) Icons.Default.History else Icons.Default.Search, row.text, Modifier.weight(1f))
            is SearchRow.All -> Line(Icons.Default.Search, tr("Semua hasil untuk “${row.query}”", "All results for “${row.query}”"), Modifier.weight(1f), strong = true)
            SearchRow.Browse -> Line(Icons.Outlined.GridView, tr("Jelajahi suasana dan genre", "Browse moods and genres"), Modifier.weight(1f), strong = true)
        }
        // Only on the line you point at, so the list stays calm.
        if (hovered || selected) {
            if (row is SearchRow.Page) DkIconButton(Icons.Default.PlayArrow, tr("Putar ${row.ref.title}", "Play ${row.ref.title}"), { onPick(true) }, size = 32.dp, iconSize = 20.dp)
            val name = when (row) {
                is SearchRow.Song -> row.track.title.takeIf { row.recent }
                is SearchRow.Page -> row.ref.title.takeIf { row.recent }
                is SearchRow.Word -> row.text.takeIf { row.recent }
                else -> null
            }
            if (name != null) DkIconButton(Icons.Default.Close, tr("Hapus $name dari riwayat", "Remove $name from history"), onRemove, size = 28.dp, iconSize = 14.dp)
        }
    }
}

private fun pageLine(ref: CollectionRef): String = when (ref.kind) {
    CollectionType.ARTIST -> tr("Artis", "Artist")
    CollectionType.ALBUM -> ref.subtitle.ifBlank { "Album" }
    else -> ref.subtitle.ifBlank { "Playlist" }
}

@Composable
private fun Names(title: String, below: List<String>, modifier: Modifier) = Column(modifier) {
    Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(below.filter { it.isNotBlank() }.joinToString(" • "), fontSize = 12.sp, color = Dk.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Line(icon: ImageVector, text: String, modifier: Modifier, strong: Boolean = false) =
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Dk.Muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, fontSize = 14.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium, color = Sp.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
