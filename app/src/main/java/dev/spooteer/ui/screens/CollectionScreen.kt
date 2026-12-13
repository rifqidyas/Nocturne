package dev.spooteer.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.filled.Add
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.data.model.CollectionDetail
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.data.model.Track
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlaylistOrder
import dev.spooteer.ui.components.DragHandle
import dev.spooteer.ui.components.rememberDragOrder
import dev.spooteer.ui.components.trackKeys
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import dev.spooteer.i18n.tr
import androidx.compose.material.icons.filled.Edit
import dev.spooteer.download.DlState
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.components.Carousel
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.Dim
import dev.spooteer.ui.components.ErrorBox
import dev.spooteer.ui.components.LoadingBox
import dev.spooteer.ui.components.TrackRow
import dev.spooteer.ui.navigation.openCollection
import dev.spooteer.ui.theme.Sp

@Composable
fun CollectionScreen(ref: CollectionRef, player: PlayerController, nav: NavHostController) {
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val ui by player.ui.collectAsStateWithLifecycle()

    val isLocalList = ref.kind == CollectionType.LIKED || ref.kind == CollectionType.DOWNLOADS ||
        ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST)

    // Everything that isn't stored on the phone comes from YouTube Music.
    val (remote, retry) = rememberLoad("collection", ref.id) {
        when {
            isLocalList -> null
            // Old saved Spotify albums (from the removed Spotify login) can't be opened any more.
            ref.id.startsWith(Track.SP) -> error(tr("Album Spotify lama ini tidak didukung lagi. Impor ulang lewat link.",
                "This old Spotify album isn't supported any more. Import it again by link."))
            else -> c.youtubeMusic.collection(ref)
        }
    }
    // Unduhan: one list per downloaded playlist, under its name, in download order.
    val downloadSections = if (ref.kind != CollectionType.DOWNLOADS) null
    else remember(local.downloaded, local.downloadGroups, local.playlists, local.liked) { downloadSectionsOf(local) }
    val detail: Load<CollectionDetail> = when {
        ref.kind == CollectionType.LIKED -> Load.Ok(CollectionDetail(ref, "", local.liked))
        downloadSections != null -> Load.Ok(CollectionDetail(ref, "", downloadSections.flatMap { it.tracks }.distinctBy { it.id }))
        ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST) -> {
            val p = local.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == ref.id }
            if (p == null) Load.Err(tr("Playlist sudah dihapus", "Playlist was deleted"))
            else Load.Ok(CollectionDetail(p.ref(), if (p.source == LocalStore.SOURCE_WAVE) tr("Playlist buatanmu", "Your playlist")
                else tr("Diimpor dari ${p.source}", "Imported from ${p.source}"), p.tracks))
        }
        else -> when (val r = remote.value) {
            is Load.Ok -> r.data?.let { Load.Ok(it) } ?: Load.Loading
            is Load.Err -> r
            Load.Loading -> Load.Loading
        }
    }
    // Playlists imported from a Spotify link arrive without song covers: fetch them once, in the background.
    val localPlaylist = local.playlists.firstOrNull { CollectionRef.LOCAL_PLAYLIST + it.id == ref.id }
    LaunchedEffect(ref.id) {
        val p = localPlaylist ?: return@LaunchedEffect
        if (p.tracks.any { it.artworkUrl == null && it.id.startsWith(Track.SP) }) {
            c.appScope.launch { c.spotifyLinkImporter.fillArtwork(p.id) }
        }
        // Match every song to the same recording on YouTube Music (also re-checks old matches).
        c.appScope.launch {
            runCatching { c.trackMatcher.matchPlaylist(p.id) }
            c.downloads.recheckSpotifyDownloads() // downloads follow the confirmed recordings
        }
    }
    val progressMap by c.trackMatcher.progress.collectAsStateWithLifecycle()
    val matchProgress = localPlaylist?.let { progressMap[it.id] }
    var refreshing by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // "Tambah lagu" sheet (playlists stored here: made in Nocturne or imported).
    var adding by remember { mutableStateOf(false) }
    val ownPlaylist = localPlaylist?.source == LocalStore.SOURCE_WAVE
    val tint = Sp.tintFor(ref.id)
    val tracks = (detail as? Load.Ok)?.data?.tracks.orEmpty()
    // Playlists and Liked songs can be ordered by title, artist, date added or length (remembered per list).
    val sortChoices = when {
        ref.kind == CollectionType.LIKED -> SortChoices.Liked
        localPlaylist != null -> SortChoices.LocalPlaylist
        ref.kind == CollectionType.PLAYLIST && !isLocalList -> SortChoices.RemotePlaylist
        else -> null
    }
    val sort = sortChoices?.let { ch -> TrackSort.decode(local.trackSorts[ref.id], ch.default).takeIf { it.by in ch.options } ?: ch.default }
    val sorted = remember(tracks, sort, localPlaylist?.addOrder) {
        if (sort == null) tracks.withIndex().toList()
        else sortTracks(tracks, sort, newestFirst = ref.kind == CollectionType.LIKED, addOrder = localPlaylist?.addOrder)
    }
    // Songs move by their "≡" handle in your own order ("Urutan kustom"): playlists stored here,
    // and your own YouTube Music playlists (the new order is saved on YouTube).
    val editIds = (detail as? Load.Ok)?.data?.editIds?.takeIf { it.size == tracks.size }
    val canMove = sort?.by == SortBy.CUSTOM && downloadSections == null && tracks.size > 1 && (localPlaylist != null || editIds != null)
    val dragOrder = rememberDragOrder(sorted)
    val ordered = if (canMove) dragOrder.items else sorted
    val inOrder = remember(ordered) { ordered.map { it.value } }
    val rowKeys = remember(tracks) { trackKeys(tracks) }
    val onDrop: (List<IndexedValue<Track>>) -> Unit = { now ->
        if (localPlaylist != null) c.store.movePlaylistTracks(localPlaylist.id, now.map { it.index }, now.map { it.value.id })
        else if (editIds != null) {
            val (moved, at) = PlaylistOrder.movedOne(sorted, now) ?: (null to 0)
            if (moved != null) c.appScope.launch {
                runCatching {
                    c.youtubeMusic.moveInPlaylist(ref, editIds[moved.index],
                        before = now.getOrNull(at + 1)?.let { editIds[it.index] }, after = now.getOrNull(at - 1)?.let { editIds[it.index] })
                }.onFailure {
                    Toast.makeText(context, tr("Urutan tidak tersimpan di YouTube Music", "The order wasn't saved on YouTube Music"), Toast.LENGTH_LONG).show()
                    dragOrder.reset()
                }
            }
        }
    }
    var sorting by remember { mutableStateOf(false) }
    val settle = rememberSortSettle(sort ?: TrackSort(SortBy.CUSTOM))
    val listState = rememberLazyListState()
    val drag = rememberReorderableLazyListState(listState) { from, to -> dragOrder.move(from, to, keyOf = { rowKeys[it.index] }) }
    val scope = rememberCoroutineScope()
    // This list is what's in the player (even while buffering or paused): the big button then
    // pauses/resumes instead of restarting the list from song 1.
    val thisListActive = ui.track != null && tracks.any { it.id == ui.track?.id }
    val playingThis = thisListActive && (ui.isPlaying || ui.isBuffering)

    // Transparent: the app's background gradients (palette on top, playing song at the bottom) show through.
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = BottomChromePadding)) {
        item(key = "header") {
            Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(tint.copy(alpha = 0.85f), tint.copy(alpha = 0.25f), Color.Transparent)))) {
                IconButton(onClick = { nav.popBackStack() }, modifier = Modifier.statusBarsPadding().padding(start = 4.dp)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back"))
                }
                Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
                    val art = Modifier.shadow(12.dp, if (ref.kind == CollectionType.ARTIST) CircleShape else RoundedCornerShape(18.dp))
                    when {
                        ref.kind == CollectionType.LIKED -> GradientArt(art, LikedGradient[0], LikedGradient[1])
                        ref.kind == CollectionType.DOWNLOADS -> GradientArt(art, DownloadsGradient[0], DownloadsGradient[1])
                        else -> CoverArt(
                            ref.artworkUrl ?: (detail as? Load.Ok)?.data?.ref?.artworkUrl, 208.dp, art,
                            shape = if (ref.kind == CollectionType.ARTIST) CircleShape else RoundedCornerShape(18.dp),
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
                // Your own playlist shows its current name (it can be renamed).
                Text(localPlaylist?.name ?: ref.title, style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Dim.ScreenPad))
                val sub = (detail as? Load.Ok)?.data?.description?.takeIf { it.isNotBlank() } ?: ref.subtitle
                Text(
                    listOfNotNull(sub.takeIf { it.isNotBlank() }, tr("${tracks.size} lagu", "${tracks.size} songs")).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    modifier = Modifier.padding(horizontal = Dim.ScreenPad, vertical = 6.dp),
                )

                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = Dim.ScreenPad, top = 2.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        ref.id.startsWith(CollectionRef.LOCAL_PLAYLIST) -> {
                            IconButton(onClick = { confirmDelete = true }) {
                                Icon(Icons.Default.DeleteOutline, tr("Hapus playlist", "Delete playlist"), tint = Sp.TextDim)
                            }
                            if (ownPlaylist) IconButton(onClick = { renaming = true }) {
                                Icon(Icons.Default.Edit, tr("Ganti nama", "Rename"), tint = Sp.TextDim)
                            }
                            // Imported by link: fetch it again so songs and order match Spotify today.
                            val byLink = localPlaylist?.id?.let { it.startsWith("spotify-playlist-") || it.startsWith("spotify-album-") } == true
                            if (byLink && localPlaylist != null) IconButton(enabled = !refreshing, onClick = {
                                refreshing = true
                                c.appScope.launch {
                                    runCatching { c.spotifyLinkImporter.refresh(localPlaylist.id) }
                                        .onSuccess { p ->
                                            Toast.makeText(context, tr("Diperbarui dari Spotify: ${p.tracks.size} lagu", "Updated from Spotify: ${p.tracks.size} songs"), Toast.LENGTH_SHORT).show()
                                            launch { runCatching { c.spotifyLinkImporter.fillArtwork(p.id) } }
                                            launch { runCatching { c.trackMatcher.matchPlaylist(p.id) } }
                                        }
                                        .onFailure { Toast.makeText(context, it.message ?: tr("Gagal memperbarui", "Update failed"), Toast.LENGTH_LONG).show() }
                                    refreshing = false
                                }
                            }) {
                                if (refreshing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Sp.Accent)
                                else Icon(Icons.Default.Sync, tr("Perbarui dari Spotify", "Update from Spotify"), tint = Sp.TextDim)
                            }
                            if (localPlaylist != null) AddPill { adding = true }
                        }
                        !isLocalList -> {
                            val saved = local.saved.any { it.id == ref.id }
                            IconButton(onClick = { c.store.toggleSaved(ref) }) {
                                Icon(if (saved) Icons.Default.CheckCircle else Icons.Default.AddCircleOutline,
                                    if (saved) tr("Tersimpan", "Saved") else tr("Simpan", "Save"), tint = if (saved) Sp.Accent else Sp.TextDim)
                            }
                        }
                    }
                    if (ref.kind != CollectionType.DOWNLOADS) {
                        val allDone = tracks.isNotEmpty() && tracks.all { dl[it.id] == DlState.DONE }
                        IconButton(onClick = {
                            if (tracks.isEmpty()) return@IconButton
                            // Remembered by playlist: Unduhan lists these songs under its name.
                            val title = localPlaylist?.name ?: (detail as? Load.Ok)?.data?.ref?.title ?: ref.title
                            c.downloads.download(tracks, ref.copy(title = title))
                            Toast.makeText(context, tr("Mengunduh ${tracks.size} lagu ke dalam aplikasi", "Downloading ${tracks.size} songs into the app"), Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(if (allDone) Icons.Default.DownloadForOffline else Icons.Outlined.DownloadForOffline,
                                tr("Unduh semua", "Download all"), tint = if (allDone) Sp.Accent else Sp.TextDim)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { player.play(inOrder, inOrder.indices.randomOrNull() ?: 0, shuffle = true) }) {
                        Icon(Icons.Default.Shuffle, tr("Acak", "Shuffle"), tint = Sp.TextDim)
                    }
                    FilledIconButton(
                        onClick = { if (thisListActive) player.togglePlay() else player.play(inOrder) },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(if (playingThis) Icons.Default.Pause else Icons.Default.PlayArrow, tr("Putar", "Play"), modifier = Modifier.size(30.dp))
                    }
                }
            }
        }

        // Imported playlists: how accurately they match YouTube Music, in plain words.
        if (localPlaylist != null && localPlaylist.source == "Spotify") item(key = "match-status") {
            MatchStatus(localPlaylist, matchProgress, local.verifiedMatches, local.unavailable)
        }

        if (sort != null && sortChoices != null && tracks.size > 1) item(key = "sort") {
            SortBar(sort, isDefault = sort == sortChoices.default, onClick = { sorting = true })
        }

        when (detail) {
            Load.Loading -> item(key = "loading") { LoadingBox() }
            is Load.Err -> item(key = "error") { ErrorBox(detail.message, retry) }
            is Load.Ok -> {
                if (tracks.isEmpty()) item(key = "empty") {
                    ErrorBox(when {
                        ref.kind == CollectionType.LIKED -> tr("Lagu yang kamu sukai akan muncul di sini.", "Songs you like will show up here.")
                        ref.kind == CollectionType.DOWNLOADS -> tr("Lagu yang diunduh akan muncul di sini dan bisa diputar tanpa internet.",
                            "Downloaded songs show up here and play without internet.")
                        ownPlaylist -> tr("Playlist masih kosong. Ketuk + Tambah di atas untuk mencari lagu atau memilih dari saran.",
                            "This playlist is empty. Tap + Add above to search for songs or pick from suggestions.")
                        else -> tr("Tidak ada lagu.", "No songs.")
                    })
                }
                val isAlbum = ref.kind == CollectionType.ALBUM
                if (downloadSections != null) {
                    downloadSections.forEachIndexed { n, sec ->
                        item(key = "sec-${sec.id}", contentType = "section") { DownloadSectionHeader(sec.title, sec.tracks.size, first = n == 0) }
                        itemsIndexed(sec.tracks, key = { i, t -> "${sec.id}-$i-${t.id}" }, contentType = { _, _ -> "track" }) { _, t ->
                            // Plays all downloads in the order shown, starting at this song.
                            TrackRow(t, ui.track?.id == t.id, dl[t.id], onClick = { player.play(tracks, tracks.indexOfFirst { it.id == t.id }.coerceAtLeast(0)) },
                                actions = trackActions(context, player, t, dl[t.id], place = TrackPlace.Downloads) { nav.openCollection(it) },
                                unavailable = t.id in local.unavailable)
                        }
                    }
                } else
                // Keys follow the song, so it keeps its row when the order changes (sorting or moving it).
                itemsIndexed(ordered, key = { _, iv -> rowKeys[iv.index] }, contentType = { _, _ -> "track" }) { pos, iv ->
                    val (i, t) = iv
                    ReorderableItem(drag, key = rowKeys[i], enabled = canMove, animateItemModifier = if (canMove) Modifier.animateItem() else Modifier) { dragging ->
                    Box(Modifier.sortSettle(settle).then(if (dragging) Modifier.background(Sp.CardHigh) else Modifier)) {
                    TrackRow(t, ui.track?.id == t.id, dl[t.id], onClick = { player.play(inOrder, pos) },
                        actions = trackActions(
                            context, player, t, dl[t.id],
                            // "Remove" matches where the song is: this playlist, Liked, Downloads, your YouTube Music likes.
                            place = when {
                                ref.kind == CollectionType.LIKED -> TrackPlace.Liked
                                ref.kind == CollectionType.DOWNLOADS -> TrackPlace.Downloads
                                localPlaylist != null -> TrackPlace.Playlist(localPlaylist.id, i)
                                ref.id == dev.spooteer.data.ytmusic.YtMusicProvider.LIKED_MUSIC.id -> TrackPlace.YtmLiked(onRemoved = retry)
                                else -> TrackPlace.Anywhere
                            },
                        ) { nav.openCollection(it) },
                        showArt = !isAlbum, index = if (isAlbum) i + 1 else null,
                        unavailable = t.id in local.unavailable,
                        // Inside one of your playlists every song would be ticked: no need.
                        markInPlaylist = localPlaylist == null,
                        trailing = if (canMove) ({ DragHandle(dragOrder, onDrop, tint = Sp.TextDim) }) else null)
                    }
                    }
                }
                if (detail.data.related.isNotEmpty()) item(key = "related") {
                    Carousel(if (ref.kind == CollectionType.ARTIST) tr("Diskografi", "Discography") else tr("Lainnya", "More"), detail.data.related) { nav.openCollection(it) }
                }
            }
        }
    }

    if (sorting && sort != null && sortChoices != null) SortSheet(
        sortChoices, sort,
        onPick = { next ->
            c.store.setTrackSort(ref.id, if (next == sortChoices.default) null else next.encode())
            // Scrolled down the list: start again at its first song in the new order.
            val firstSong = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "sort" }?.index
                ?: if (localPlaylist?.source == "Spotify") 2 else 1
            if (listState.firstVisibleItemIndex > firstSong) scope.launch { listState.scrollToItem(firstSong) }
        },
        onDismiss = { sorting = false },
    )

    if (adding && localPlaylist != null) AddSongsSheet(localPlaylist.id, player) { adding = false }

    if (renaming && localPlaylist != null) PlaylistNameDialog(
        tr("Ganti nama playlist", "Rename playlist"), tr("Simpan", "Save"), initial = localPlaylist.name,
        onDismiss = { renaming = false },
    ) { name -> c.store.renamePlaylist(localPlaylist.id, name); renaming = false }

    if (confirmDelete && localPlaylist != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Hapus \"${localPlaylist.name}\"?", "Delete \"${localPlaylist.name}\"?")) },
        text = { Text(tr("Playlist ini dihapus dari HP. Lagu yang diunduh tetap ada.", "The playlist is removed from this phone. Downloaded songs stay.")) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = {
                confirmDelete = false
                c.store.deletePlaylist(localPlaylist.id)
                nav.popBackStack()
            }) { Text(tr("Hapus", "Delete"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

/** "+ Tambah" on a playlist stored here: opens the "Tambah lagu" sheet. */
@Composable
private fun AddPill(onClick: () -> Unit) {
    Row(
        Modifier.padding(start = 4.dp).clip(RoundedCornerShape(50)).background(Sp.CardHigh)
            .clickable(onClick = onClick).padding(start = 10.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.Add, null, tint = Sp.Text, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(tr("Tambah", "Add"), style = MaterialTheme.typography.labelLarge, color = Sp.Text)
    }
}

/** Phone: "Tambah lagu" in a tall sheet over the playlist. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AddSongsSheet(playlistId: String, player: PlayerController, onDismiss: () -> Unit) {
    val state = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, containerColor = Sp.CardHigh) {
        AddSongsPanel(
            playlistId, player,
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f).navigationBarsPadding().imePadding(),
            onClose = { scope.launch { state.hide(); onDismiss() } },
        )
    }
}

@Composable
private fun MatchStatus(
    p: dev.spooteer.data.model.LocalPlaylist,
    progress: dev.spooteer.data.match.TrackMatcher.Progress?,
    verified: Set<String>,
    unavailable: Set<String>,
) {
    val ids = p.tracks.map { it.id }.distinct()
    val found = ids.count { it in verified }
    val missing = ids.count { it in unavailable }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Dim.ScreenPad, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp)).background(Sp.Card).padding(14.dp),
    ) {
        when {
            progress?.running == true -> {
                Text(tr("Mencocokkan dengan YouTube Music… ", "Matching with YouTube Music… ") + "${progress.done}/${progress.total}",
                    style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { if (progress.total == 0) 0f else progress.done.toFloat() / progress.total },
                    color = Sp.Accent, trackColor = Sp.CardHigh, modifier = Modifier.fillMaxWidth(),
                )
            }
            missing > 0 -> Text(
                tr(
                    "$found lagu cocok dengan rekaman yang sama di YouTube Music. $missing lagu tidak ada di YouTube Music " +
                        "(abu-abu): tidak diputar agar tidak tertukar lagu lain. Pilih sumbernya sendiri lewat ⋮ → Pilih sumber audio.",
                    "$found songs match the same recording on YouTube Music. $missing aren't on YouTube Music " +
                        "(greyed out): they're skipped so no other song plays instead. Pick a source yourself with ⋮ → Choose audio source.",
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            found == ids.size -> Text(tr("Semua ${ids.size} lagu cocok dengan rekaman yang sama di YouTube Music.",
                "All ${ids.size} songs match the same recording on YouTube Music."), style = MaterialTheme.typography.bodySmall)
            else -> Text(tr("Lagu dicocokkan dengan YouTube Music saat playlist dibuka atau diputar.",
                "Songs are matched with YouTube Music when the playlist is opened or played."), style = MaterialTheme.typography.bodySmall)
        }
        if (p.truncated) {
            Spacer(Modifier.height(8.dp))
            Text(
                tr(
                    "Link Spotify hanya memberi 100 lagu pertama, jadi playlist ini mungkin lebih panjang di Spotify.",
                    "A Spotify link only gives the first 100 songs, so this playlist may be longer on Spotify.",
                ),
                style = MaterialTheme.typography.bodySmall, color = Sp.TextDim,
            )
        }
    }
}

/** Unduhan grouped by playlist (also used by the play button on Home). */
fun downloadSectionsOf(s: dev.spooteer.data.local.LocalState) =
    dev.spooteer.data.local.Taste.downloadSections(s, LikedRef.id, LikedRef.title, tr("Lagu lainnya", "Other songs"))

/** Name of a downloaded playlist above its songs in Unduhan. */
@Composable
private fun DownloadSectionHeader(title: String, count: Int, first: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(start = Dim.ScreenPad, end = Dim.ScreenPad, top = if (first) 8.dp else 22.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(width = 4.dp, height = 18.dp).clip(RoundedCornerShape(2.dp)).background(Sp.Accent))
        Spacer(Modifier.width(10.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Text(tr("$count lagu", "$count songs"), style = MaterialTheme.typography.bodySmall, color = Sp.TextDim)
    }
}

@Composable
private fun GradientArt(modifier: Modifier, a: Color, b: Color) {
    Box(modifier.size(208.dp).clip(RoundedCornerShape(18.dp)).background(Brush.linearGradient(listOf(a, b))), contentAlignment = Alignment.Center) {
        Icon(Icons.Default.Favorite, null, tint = Color.White, modifier = Modifier.size(72.dp))
    }
}
