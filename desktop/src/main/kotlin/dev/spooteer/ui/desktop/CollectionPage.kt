package dev.spooteer.ui.desktop

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.Track
import dev.spooteer.desktop.Toasts
import dev.spooteer.download.DlState
import dev.spooteer.i18n.tr
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.screens.AddSongsPanel
import dev.spooteer.ui.screens.Load
import dev.spooteer.ui.screens.PlaylistNameDialog
import dev.spooteer.ui.screens.TrackPlace
import dev.spooteer.ui.screens.rememberLoad
import dev.spooteer.ui.screens.SortBy
import dev.spooteer.ui.screens.SortChoices
import dev.spooteer.ui.screens.TrackSort
import dev.spooteer.ui.screens.rememberSortSettle
import dev.spooteer.ui.screens.sortSettle
import dev.spooteer.ui.screens.sortTracks
import dev.spooteer.ui.components.DragHandle
import dev.spooteer.ui.components.rememberDragOrder
import dev.spooteer.ui.components.trackKeys
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import dev.spooteer.ui.screens.textEntry
import dev.spooteer.ui.screens.trackActions
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.launch

/** A playlist, album or artist: the details on the left, the songs on the right. */
@Composable
fun CollectionPage(ref: CollectionRef, player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()

    val isLocal = ref.kind == CollectionType.LIKED || ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST)
    val (remote, retry) = rememberLoad("collection", ref.id) {
        when {
            isLocal -> null
            ref.id.startsWith(Track.SP) -> error(tr("Album Spotify lama ini tidak didukung lagi. Impor ulang lewat link.",
                "This old Spotify album isn't supported any more. Import it again by link."))
            else -> c.youtubeMusic.collection(ref)
        }
    }
    val localPlaylist = local.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == ref.id }
    val detail: Load<CollectionDetail> = when {
        ref.kind == CollectionType.LIKED -> Load.Ok(CollectionDetail(ref, tr("Lagu yang kamu sukai", "Songs you like"), local.liked))
        ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST) ->
            if (localPlaylist == null) Load.Err(tr("Playlist sudah dihapus", "Playlist was deleted"))
            else Load.Ok(CollectionDetail(localPlaylist.ref(),
                if (localPlaylist.source == LocalStore.SOURCE_WAVE) tr("Playlist buatanmu", "Your playlist") else tr("Diimpor dari ${localPlaylist.source}", "Imported from ${localPlaylist.source}"),
                localPlaylist.tracks))
        else -> when (val r = remote.value) {
            is Load.Ok -> r.data?.let { Load.Ok(it) } ?: Load.Loading
            is Load.Err -> r
            Load.Loading -> Load.Loading
        }
    }
    dev.spooteer.ui.components.FollowSpotify(localPlaylist?.id)
    val progressMap by c.trackMatcher.progress.collectAsStateWithLifecycle()
    val matchProgress = localPlaylist?.let { progressMap[it.id] }
    val tracks = (detail as? Load.Ok)?.data?.tracks.orEmpty()
    // Playlists and Liked songs can be ordered by title, artist, date added or length (remembered per list).
    val sortChoices = when {
        ref.kind == CollectionType.LIKED -> SortChoices.Liked
        localPlaylist != null -> SortChoices.LocalPlaylist
        ref.kind == CollectionType.PLAYLIST && !isLocal -> SortChoices.RemotePlaylist
        else -> null
    }
    val sort = sortChoices?.let { ch -> TrackSort.decode(local.trackSorts[ref.id], ch.default).takeIf { it.by in ch.options } ?: ch.default }
    val sorted = remember(tracks, sort, localPlaylist?.addOrder) {
        if (sort == null) tracks.withIndex().toList()
        else sortTracks(tracks, sort, newestFirst = ref.kind == CollectionType.LIKED, addOrder = localPlaylist?.addOrder)
    }
    var filter by remember(ref.id) { mutableStateOf("") }
    // Songs of a playlist stored here move by their "≡" handle, in your own order ("Urutan kustom")
    // and while the whole list is shown (not while searching in it).
    val canMove = localPlaylist != null && sort?.by == SortBy.CUSTOM && filter.isBlank() && tracks.size > 1
    val dragOrder = rememberDragOrder(sorted)
    val ordered = if (canMove) dragOrder.items else sorted
    val inOrder = remember(ordered) { ordered.map { it.value } }
    val rowKeys = remember(tracks) { trackKeys(tracks) }
    val settle = rememberSortSettle(sort ?: TrackSort(SortBy.CUSTOM))
    val listState = rememberLazyListState()
    val drag = rememberReorderableLazyListState(listState) { from, to -> dragOrder.move(from, to, keyOf = { rowKeys[it.index] }) }
    val scope = rememberCoroutineScope()
    fun applySort(next: TrackSort) {
        val ch = sortChoices ?: return
        c.store.setTrackSort(ref.id, if (next == ch.default) null else next.encode())
        if (listState.firstVisibleItemIndex > 0) scope.launch { listState.scrollToItem(0) }
    }
    /** Column title clicked: its natural direction, then the other way, then back to the list's own order. */
    fun headerSort(option: SortBy) {
        val ch = sortChoices ?: return
        val cur = sort ?: return
        if (option !in ch.options) return
        applySort(when {
            cur.by != option -> cur.pick(option)
            cur.descending == (option == SortBy.ADDED) -> cur.pick(option)
            else -> ch.default
        })
    }
    val thisActive = ui.track != null && tracks.any { it.id == ui.track?.id }
    val playingThis = thisActive && (ui.isPlaying || ui.isBuffering)
    val title = localPlaylist?.name ?: (detail as? Load.Ok)?.data?.ref?.title ?: ref.title
    val own = localPlaylist?.source == LocalStore.SOURCE_WAVE
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    // "Tambah lagu" panel on the right (playlists stored here: made in Nocturne or imported).
    var adding by remember(ref.id) { mutableStateOf(false) }
    val totalMs = tracks.sumOf { it.durationMs }
    val offline = tracks.count { dl[it.id] == DlState.DONE }

    // Next to the sidebar and the right column a normal window leaves little room: the song titles get it.
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
    val narrow = maxWidth < 900.dp
    Row(Modifier.fillMaxSize()) {
        // ---- Left: cover, name, actions ----------------------------------------------
        Column(
            Modifier.width(if (narrow) 248.dp else 320.dp).fillMaxHeight().smoothVerticalScroll()
                .padding(start = if (narrow) 20.dp else 32.dp, end = if (narrow) 12.dp else 20.dp, top = 20.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DkIconButton(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back"), { nav.popBackStack() })
            val artRef = ref.copy(artworkUrl = ref.artworkUrl ?: (detail as? Load.Ok)?.data?.ref?.artworkUrl)
            RefArt(artRef, if (narrow) 200.dp else 256.dp, radius = 28.dp)
            Text(
                when (ref.kind) {
                    CollectionType.ALBUM -> "Album"
                    CollectionType.ARTIST -> tr("Artis", "Artist")
                    else -> (detail as? Load.Ok)?.data?.description?.takeIf { it.isNotBlank() && it.length < 40 }?.let { "Playlist · $it" } ?: "Playlist"
                },
                color = if (Sp.isDark) Sp.shade(0xFFA0E9FF) else Sp.AccentDark, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(title, style = display(32.sp), color = Sp.Text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    tr("${tracks.size} lagu", "${tracks.size} songs"),
                    if (totalMs > 0) formatLong(totalMs) else null,
                ).joinToString(" · "),
                color = Dk.Dim, fontSize = 13.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DkButton(if (playingThis) tr("Jeda", "Pause") else tr("Putar", "Play"),
                    { if (thisActive) player.togglePlay() else if (inOrder.isNotEmpty()) player.play(inOrder) },
                    Modifier.weight(1f), icon = if (playingThis) Icons.Default.Pause else Icons.Default.PlayArrow, kind = BtnKind.PRIMARY, height = 44.dp)
                DkButton(tr("Acak", "Shuffle"), { if (inOrder.isNotEmpty()) player.play(inOrder, inOrder.indices.random(), shuffle = true) },
                    Modifier.weight(1f), icon = Icons.Default.Shuffle, height = 44.dp)
            }
            if (localPlaylist != null) DkButton(
                if (adding) tr("Tutup panel tambah", "Close add panel") else tr("Tambah lagu", "Add songs"),
                { adding = !adding }, Modifier.fillMaxWidth(),
                icon = if (adding) Icons.Default.Close else Icons.Default.Add, kind = if (adding) BtnKind.LINE else BtnKind.SOFT, height = 40.dp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (localPlaylist != null) {
                    val byLink = localPlaylist.id.startsWith("spotify-playlist-") || localPlaylist.id.startsWith("spotify-album-")
                    if (byLink) Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Dk.Soft), contentAlignment = Alignment.Center) {
                        if (refreshing) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Sp.Accent)
                        else DkIconButton(Icons.Default.Sync, tr("Perbarui dari Spotify", "Update from Spotify"), {
                            refreshing = true
                            c.appScope.launch {
                                runCatching { c.spotifyLinkImporter.refresh(localPlaylist.id) }
                                    .onSuccess { p ->
                                        Toasts.show(tr("Diperbarui dari Spotify: ${p.tracks.size} lagu", "Updated from Spotify: ${p.tracks.size} songs"))
                                        launch { runCatching { c.spotifyLinkImporter.fillArtwork(p.id) } }
                                        launch { runCatching { c.trackMatcher.matchPlaylist(p.id) } }
                                    }
                                    .onFailure { Toasts.show(it.message ?: tr("Gagal memperbarui", "Update failed")) }
                                refreshing = false
                            }
                        }, size = 40.dp, iconSize = 18.dp)
                    }
                    if (own) SoftIcon(Icons.Default.Edit, tr("Ganti nama", "Rename")) { renaming = true }
                    SoftIcon(Icons.Default.DeleteOutline, tr("Hapus playlist", "Delete playlist")) { confirmDelete = true }
                } else if (!isLocal) {
                    val saved = local.saved.any { it.id == ref.id }
                    SoftIcon(if (saved) Icons.Default.CheckCircle else Icons.Default.AddCircleOutline,
                        if (saved) tr("Tersimpan di pustaka", "Saved in library") else tr("Simpan ke pustaka", "Save to library"),
                        tint = if (saved) Sp.Accent else Dk.Dim) { c.store.toggleSaved(ref) }
                }
            }
            if (tracks.isNotEmpty()) Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Dk.Panel).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row {
                    Text("Offline", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Sp.Text, modifier = Modifier.weight(1f))
                    Text(tr("$offline dari ${tracks.size}", "$offline of ${tracks.size}"), fontSize = 13.sp, color = Dk.Dim)
                }
                ThinBar(offline.toFloat() / tracks.size, Modifier.fillMaxWidth(), height = 6.dp)
                if (offline < tracks.size) DkButton(
                    tr("Unduh ${tracks.size - offline} lagu", "Download ${tracks.size - offline} songs"),
                    {
                        c.downloads.download(tracks, ref.copy(title = title))
                        Toasts.show(tr("Mengunduh ${tracks.size - offline} lagu", "Downloading ${tracks.size - offline} songs"))
                    },
                    Modifier.fillMaxWidth(), icon = Icons.Default.FileDownload, height = 36.dp,
                )
            }
            if (localPlaylist != null && localPlaylist.source == "Spotify") {
                dev.spooteer.ui.components.SpotifyMissing(localPlaylist)
                val ids = localPlaylist.tracks.map { it.id }.distinct()
                val found = ids.count { it in local.verifiedMatches }
                val missing = ids.count { it in local.unavailable }
                Text(
                    when {
                        matchProgress?.running == true -> tr("Mencocokkan dengan YouTube Music… ${matchProgress.done}/${matchProgress.total}",
                            "Matching with YouTube Music… ${matchProgress.done}/${matchProgress.total}")
                        missing > 0 -> tr("$found lagu cocok. $missing lagu tidak ada di YouTube Music (abu-abu); pilih sumbernya lewat klik kanan → Pilih sumber audio.",
                            "$found songs matched. $missing aren't on YouTube Music (greyed out); pick a source with right click → Choose audio source.")
                        found == ids.size -> tr("Semua ${ids.size} lagu cocok dengan rekaman yang sama di YouTube Music.", "All ${ids.size} songs match the same recording on YouTube Music.")
                        else -> tr("Lagu dicocokkan dengan YouTube Music saat playlist dibuka atau diputar.", "Songs are matched with YouTube Music when the playlist is opened or played.")
                    } + if (localPlaylist.truncated) tr(" Link Spotify hanya memberi 100 lagu pertama.", " A Spotify link only gives the first 100 songs.") else "",
                    fontSize = 12.sp, color = Dk.Muted, lineHeight = 17.sp,
                )
                if (matchProgress?.running == true && matchProgress.total > 0) ThinBar(matchProgress.done.toFloat() / matchProgress.total, Modifier.fillMaxWidth())
            }
        }

        // ---- Right: songs --------------------------------------------------------------
        // Each entry: its place in the shown order (for # and play) and in the stored list.
        val numbered = ordered.withIndex().toList()
        val shown = if (filter.isBlank()) numbered
        else numbered.filter { (_, iv) -> val t = iv.value; t.title.contains(filter, true) || t.artistLine.contains(filter, true) || t.album.orEmpty().contains(filter, true) }
        val isAlbum = ref.kind == CollectionType.ALBUM
        // (Imports from Spotify don't say which album a song is on.)
        val showAlbum = !isAlbum && !narrow && tracks.any { it.album != null }
        SmoothLazyColumn(Modifier.weight(1f).fillMaxHeight(), state = listState, contentPadding = PaddingValues(start = 8.dp, end = if (narrow) 12.dp else 32.dp, top = 28.dp, bottom = 64.dp)) {
            item(key = "tools") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(13.dp)).background(Dk.Panel).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Search, null, tint = Dk.Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            if (filter.isEmpty()) Text(tr("Cari di daftar ini", "Find in this list"), color = Dk.Muted, fontSize = 13.sp)
                            BasicTextField(filter, { filter = it }, singleLine = true, textStyle = TextStyle(color = Sp.Text, fontSize = 13.sp),
                                cursorBrush = SolidColor(Sp.Accent), modifier = Modifier.fillMaxWidth().textEntry())
                        }
                    }
                    if (sortChoices != null && sort != null && tracks.size > 1) {
                        Spacer(Modifier.width(8.dp))
                        SortButton(sortChoices, sort, ::applySort)
                    }
                }
                Spacer(Modifier.height(10.dp))
                TrackHeader(showAlbum = showAlbum, sort = sort,
                    onSort = if (sortChoices != null && tracks.size > 1) ::headerSort else null, handles = canMove)
            }
            when (detail) {
                Load.Loading -> item { LoadingBox() }
                is Load.Err -> item { ErrorBox(detail.message, retry) }
                is Load.Ok -> {
                    if (tracks.isEmpty()) item {
                        ErrorBox(when {
                            ref.kind == CollectionType.LIKED -> tr("Lagu yang kamu sukai akan muncul di sini.", "Songs you like will show up here.")
                            own -> tr("Playlist masih kosong. Klik Tambah lagu di kiri untuk mencari lagu atau memilih dari saran.", "This playlist is empty. Click Add songs on the left to search for songs or pick from suggestions.")
                            else -> tr("Tidak ada lagu.", "No songs.")
                        })
                    }
                    // Keys follow the song, so it keeps its row when the order changes (sorting or moving it).
                    itemsIndexed(shown, key = { _, e -> rowKeys[e.value.index] }) { _, e ->
                        val pos = e.index
                        val (i, t) = e.value
                        ReorderableItem(drag, key = rowKeys[i], enabled = canMove, animateItemModifier = if (canMove) Modifier.animateItem() else Modifier) { dragging ->
                        TrackLine(
                            t, pos + 1, ui.track?.id == t.id, dl[t.id],
                            actions = trackActions(
                                context, player, t, dl[t.id],
                                place = when {
                                    ref.kind == CollectionType.LIKED -> TrackPlace.Liked
                                    localPlaylist != null -> TrackPlace.Playlist(localPlaylist.id, i)
                                    else -> TrackPlace.Anywhere
                                },
                            ) { nav.openCollection(it) },
                            onClick = { player.play(inOrder, pos) },
                            modifier = Modifier.sortSettle(settle)
                                .then(if (dragging) Modifier.clip(RoundedCornerShape(14.dp)).background(Sp.CardHigh) else Modifier),
                            showAlbum = showAlbum, showArt = !isAlbum,
                            unavailable = t.id in local.unavailable,
                            trailing = if (canMove && localPlaylist != null) ({
                                DragHandle(dragOrder, onDrop = { now -> c.store.movePlaylistTracks(localPlaylist.id, now.map { it.index }, now.map { it.value.id }) }, tint = Dk.Muted, size = 18.dp)
                            }) else null,
                        )
                        }
                    }
                    val related = detail.data.related
                    if (related.isNotEmpty()) item(key = "related") {
                        Column(Modifier.padding(top = 32.dp)) {
                            CardRow(if (ref.kind == CollectionType.ARTIST) tr("Diskografi", "Discography") else tr("Lainnya", "More"), related, { nav.openCollection(it) })
                        }
                    }
                }
            }
        }

        // ---- "Tambah lagu": search, suggestions, recently played, liked ----------------------
        if (adding && localPlaylist != null) AddSongsPanel(
            localPlaylist.id, player,
            modifier = Modifier.width(380.dp).fillMaxHeight().padding(top = 20.dp, end = 20.dp, bottom = 20.dp)
                .clip(RoundedCornerShape(20.dp)).background(Dk.Panel).padding(top = 8.dp),
            onClose = { adding = false },
        )
    }
    }

    if (renaming && localPlaylist != null) PlaylistNameDialog(
        tr("Ganti nama playlist", "Rename playlist"), tr("Simpan", "Save"), initial = localPlaylist.name, onDismiss = { renaming = false },
    ) { name -> c.store.renamePlaylist(localPlaylist.id, name); renaming = false }

    if (confirmDelete && localPlaylist != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Hapus \"${localPlaylist.name}\"?", "Delete \"${localPlaylist.name}\"?")) },
        text = { Text(tr("Playlist ini dihapus dari laptop. Lagu yang diunduh tetap ada.", "The playlist is removed from this PC. Downloaded songs stay.")) },
        confirmButton = {
            TextButton(onClick = { confirmDelete = false; c.store.deletePlaylist(localPlaylist.id); nav.popBackStack() }) {
                Text(tr("Hapus", "Delete"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

@Composable
private fun SoftIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, tint: androidx.compose.ui.graphics.Color = Dk.Dim, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Dk.Soft), contentAlignment = Alignment.Center) {
        DkIconButton(icon, desc, onClick, tint = tint, size = 40.dp, iconSize = 18.dp)
    }
}

private fun formatLong(ms: Long): String {
    val min = ms / 60_000
    return if (min >= 60) tr("${min / 60} jam ${min % 60} menit", "${min / 60} h ${min % 60} min") else tr("$min menit", "$min min")
}
