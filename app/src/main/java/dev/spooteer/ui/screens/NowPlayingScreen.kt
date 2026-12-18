package dev.spooteer.ui.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.runtime.produceState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import dev.spooteer.ui.components.DragHandle
import dev.spooteer.ui.components.rememberDragOrder
import dev.spooteer.ui.components.QueueEntry
import dev.spooteer.ui.components.queueEntries
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DownloadForOffline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import coil3.compose.AsyncImage
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.Lyrics
import dev.spooteer.download.DlState
import dev.spooteer.playback.PlayerController
import dev.spooteer.playback.PlayerUi
import dev.spooteer.ui.components.CoverArt
import dev.spooteer.ui.components.formatTime
import dev.spooteer.ui.theme.Sp
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.rememberArtworkColor
import dev.spooteer.ui.components.SmoothSeekBar
import dev.spooteer.ui.components.rememberSmoothPosition
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.launch
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun MiniPlayer(ui: PlayerUi, player: PlayerController, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val track = ui.track ?: return
    val c = LocalContext.current.container
    // Colour of the playing song's cover; read only while drawing, so a colour change
    // animates without recomposing the mini player every frame.
    val tint = rememberArtworkColor(track.artworkUrl, Sp.tintFor(track.album ?: track.id))
    // Swipe left = next song, right = previous: cover and title follow the finger, slide out,
    // and the new song slides in from the other side (offset read only while drawing).
    val swipeOn by remember(c) {
        c.store.state.map { it.settings.miniPlayerSwipe }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(c.store.state.value.settings.miniPlayerSwipe)
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    val hDrag = rememberDraggableState { d -> scope.launch { slide.snapTo(slide.value + d) } }
    fun release(velocity: Float) = scope.launch {
        val goNext = slide.value < -widthPx * 0.28f || velocity < -1400f
        val goPrev = slide.value > widthPx * 0.28f || velocity > 1400f
        if (goNext || goPrev) {
            val out = if (goNext) -widthPx else widthPx
            slide.animateTo(out, tween(150, easing = FastOutLinearInEasing), initialVelocity = velocity)
            if (goNext) player.next() else player.previous()
            slide.snapTo(-out * 0.45f)
        }
        slide.animateTo(0f, spring(dampingRatio = 0.8f, stiffness = 420f))
    }
    val slideLayer = Modifier.graphicsLayer {
        translationX = slide.value
        alpha = 1f - (kotlin.math.abs(slide.value) / widthPx).coerceIn(0f, 1f) * 0.8f
    }
    val pillEnd = Sp.shade(0xFF1A1D23)
    // Pill-shaped mini player: round artwork wrapped in a progress ring, then prev / play / next.
    Row(
        modifier.fillMaxWidth().height(66.dp).shadow(8.dp, CircleShape).clip(CircleShape)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .drawBehind { drawRect(Brush.horizontalGradient(listOf(lerpDark(tint.value), pillEnd))) }
            .then(
                if (swipeOn) Modifier.draggable(hDrag, Orientation.Horizontal, onDragStopped = { v -> release(v) })
                else Modifier,
            )
            .clickable(onClick = onOpen)
            .padding(start = 7.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(slideLayer, contentAlignment = Alignment.Center) {
            // The ring glides with the music (drawn every frame, nothing recomposed).
            // A small, slow ring: ~8 updates a second look continuous and keep the GPU mostly idle.
            val pos = rememberSmoothPosition(player, ui.isPlaying, active = true, lite = c.isLiteMode(), minFrameMs = 125)
            CircularProgressIndicator(
                progress = { pos.fraction() }, modifier = Modifier.size(54.dp), strokeWidth = 3.dp,
                color = Sp.Aqua, trackColor = Color.White.copy(alpha = 0.15f), gapSize = 0.dp,
            )
            CoverArt(track.artworkUrl, 44.dp, shape = CircleShape)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).then(slideLayer)) {
            Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
            Text(track.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        IconButton(onClick = player::previous) { Icon(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous")) }
        Box(
            Modifier.size(46.dp).clip(CircleShape).background(Sp.Accent).clickable(onClick = player::togglePlay),
            contentAlignment = Alignment.Center,
        ) {
            if (ui.isBuffering) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Sp.OnAccent)
            else Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, tr("Putar/Jeda", "Play/Pause"), tint = Sp.OnAccent, modifier = Modifier.size(28.dp))
        }
        IconButton(onClick = player::next) { Icon(Icons.Default.SkipNext, tr("Berikutnya", "Next")) }
    }
}

private fun lerpDark(c: Color) = Color(c.red * 0.5f, c.green * 0.5f, c.blue * 0.5f)

/** Translucent round button used on top of the artwork background. */
@Composable
private fun GlassButton(icon: ImageVector, description: String, onClick: () -> Unit, tint: Color = Color.White) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = tint, modifier = Modifier.size(24.dp)) }
}

/**
 * Full player. It lives in a sheet owned by the root: [active] = the sheet is (partly)
 * on screen; [sheetOffset] = how far it's pulled down (px); [onSheetDrag] / [onSheetRelease]
 * move it with your finger and let it settle with your swipe's speed.
 */
@Composable
fun NowPlayingScreen(
    ui: PlayerUi,
    player: PlayerController,
    active: Boolean,
    sheetOffset: () -> Float,
    onSheetDrag: (Float) -> Unit,
    onSheetRelease: (Float) -> Unit,
    onClose: () -> Unit,
    onOpen: (CollectionRef) -> Unit,
) {
    val track = ui.track ?: return
    val context = LocalContext.current
    val c = context.container
    val local by c.store.state.collectAsStateWithLifecycle()
    val dl by c.downloads.states.collectAsStateWithLifecycle()
    val liked = local.liked.any { it.id == track.id }
    // Read only while drawing: a colour change at a new song doesn't recompose this screen per frame.
    val tintState = rememberArtworkColor(track.artworkUrl, Sp.tintFor(track.album ?: track.id))
    var showQueue by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()

    var lyrics by remember(track.id) { mutableStateOf<Lyrics?>(null) }
    LaunchedEffect(track.id) { lyrics = c.lyrics.lyrics(track) }
    // Latin-letter line under each lyric line (Korean / Japanese romaji / Chinese pinyin).
    val romanOn = local.settings.romanizeLyrics
    val roman by produceState(emptyList<String?>(), lyrics, romanOn) {
        val l = lyrics
        value = if (romanOn && l != null) c.romanizedLyrics(track.id, lyricLines(l)) else emptyList()
    }
    var fullscreenLyrics by remember { mutableStateOf(false) }

    // Lite mode (slower phones): no spinning cover and no artwork backdrop.
    val lite = c.isLiteMode(local.settings)

    // Cover turns slowly (one turn per 30 s) while the song plays, and stops where it is on pause.
    val spin = remember { Animatable(0f) }
    LaunchedEffect(ui.isPlaying, lite, active) {
        if (!ui.isPlaying || lite || !active) return@LaunchedEffect
        while (true) {
            spin.animateTo(spin.value + 360f, tween(30_000, easing = LinearEasing))
            spin.snapTo(spin.value % 360f)
        }
    }

    // ---- Swipe down to close -------------------------------------------------------
    // Dragging down while the page is scrolled to the top moves the whole sheet down
    // with your finger; letting go settles it (open or closed) with your swipe's speed.
    val swipe = remember(onSheetDrag, onSheetRelease) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (fullscreenLyrics) return Offset.Zero // full-screen lyrics scroll on their own
                val pulled = sheetOffset()
                if (available.y < 0 && pulled > 0) {
                    val used = maxOf(available.y, -pulled)
                    onSheetDrag(used)
                    return Offset(0f, used)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (fullscreenLyrics) return Offset.Zero
                if (available.y > 0 && source == NestedScrollSource.UserInput) {
                    onSheetDrag(available.y)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (sheetOffset() <= 0f) return Velocity.Zero
                onSheetRelease(available.y)
                return available
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Sp.Bg).nestedScroll(swipe)) {
        // Background: the artwork, soft and blurry, fading into the dark background. The blur comes
        // from loading a tiny 32 px copy and stretching it: looks the same as a real blur but costs
        // almost nothing (a GPU blur of a full-screen image is heavy on slower phones).
        if (!lite) Crossfade(track.artworkUrl, label = "bg") { url ->
            AsyncImage(
                coil3.request.ImageRequest.Builder(coil3.compose.LocalPlatformContext.current).data(url).size(32).build(), null,
                contentScale = ContentScale.Crop, filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.62f).graphicsLayer { alpha = 0.55f },
            )
        }
        val bg = Sp.Bg
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.64f).drawBehind {
                drawRect(Brush.verticalGradient(listOf(lerpDark(tintState.value).copy(alpha = 0.35f), bg.copy(alpha = 0.55f), bg)))
            },
        )

        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll)
                .statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 24.dp),
        ) {
            // Drag handle: a hint that the screen can be pulled down.
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 40.dp, height = 4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.3f)))
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassButton(Icons.Default.KeyboardArrowDown, tr("Tutup", "Close"), onClose)
                Text(
                    tr("Sedang Diputar", "Now Playing"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                GlassButton(
                    if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, if (liked) tr("Hapus dari Disukai", "Remove from Liked") else tr("Suka", "Like"),
                    onClick = { toggleLike(context, track) }, tint = if (liked) Sp.Accent else Color.White,
                )
            }

            // Official videos: "Lagu" (audio only) or "Video" (picture + audio).
            if (track.video) {
                Spacer(Modifier.height(6.dp))
                SongVideoToggle(ui.showingVideo, onSelect = { player.setVideoMode(it) }, modifier = Modifier.align(Alignment.CenterHorizontally))
            }

            Spacer(Modifier.height(22.dp))
            when {
                showQueue -> QueueList(ui, player)
                ui.showingVideo -> VideoSurface(player)
                else -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    // Round artwork with a soft glow and a thin ring.
                    Crossfade(track.artworkUrl, label = "art") { url ->
                        Box(
                            Modifier.fillMaxWidth(0.8f).aspectRatio(1f)
                                .shadow(if (lite) 0.dp else 16.dp, CircleShape)
                                .border(3.dp, Color.White.copy(alpha = 0.10f), CircleShape)
                                .padding(3.dp)
                                // The round crop stays still and only the picture inside turns: a fixed circle
                                // is cheap for the GPU, cropping a rotating shape every frame is not.
                                .clip(CircleShape),
                        ) {
                            // Rotation is applied at draw time only: no recomposition per frame.
                            CoverArt(url, 320.dp, Modifier.fillMaxSize().graphicsLayer { rotationZ = spin.value },
                                androidx.compose.ui.graphics.RectangleShape)
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))

            Text(
                track.title, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth(),
            )
            // Tap the artist name to open the artist page.
            Text(
                track.artistLine, style = MaterialTheme.typography.bodyLarge, color = Sp.TextDim, textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clickable { openArtistOf(context, track, onOpen) },
            )

            // Three lyric lines (previous, current, next); tap for the full lyrics below.
            LyricsPreview(lyrics, roman, player) { fullscreenLyrics = true }

            SeekBar(player, ui.isPlaying, active, lite)

            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = player::toggleShuffle) {
                    Icon(Icons.Default.Shuffle, tr("Acak", "Shuffle"), tint = if (ui.shuffle) Sp.Accent else Color.White.copy(alpha = 0.85f))
                }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)).clickable(onClick = player::previous),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), modifier = Modifier.size(30.dp)) }
                Box(
                    Modifier.size(76.dp).shadow(if (lite) 0.dp else 8.dp, CircleShape).clip(CircleShape)
                        .background(Sp.Accent).clickable(onClick = player::togglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    if (ui.isBuffering) CircularProgressIndicator(Modifier.size(30.dp), color = Sp.OnAccent, strokeWidth = 3.dp)
                    else Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, tr("Putar/Jeda", "Play/Pause"),
                        tint = Sp.OnAccent, modifier = Modifier.size(40.dp))
                }
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.10f)).clickable(onClick = player::next),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Default.SkipNext, tr("Berikutnya", "Next"), modifier = Modifier.size(30.dp)) }
                IconButton(onClick = player::cycleRepeat) {
                    Icon(if (ui.repeatMode == Player.REPEAT_MODE_ONE) Icons.Default.RepeatOne else Icons.Default.Repeat, tr("Ulangi", "Repeat"),
                        tint = if (ui.repeatMode != Player.REPEAT_MODE_OFF) Sp.Accent else Color.White.copy(alpha = 0.85f))
                }
            }

            // Secondary actions: download, queue, more.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val state = dl[track.id]
                IconButton(onClick = {
                    if (state == DlState.DONE) c.downloads.remove(track.id) else c.downloads.download(listOf(track))
                }) {
                    when (state) {
                        DlState.DOWNLOADING, DlState.QUEUED -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Sp.Accent)
                        DlState.DONE -> Icon(Icons.Default.DownloadForOffline, tr("Hapus unduhan", "Remove download"), tint = Sp.Accent)
                        else -> Icon(Icons.Outlined.DownloadForOffline, tr("Unduh", "Download"), tint = Sp.TextDim)
                    }
                }
                LinkDevicesButton(round = false)
                IconButton(onClick = { showQueue = !showQueue }) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, tr("Antrean", "Queue"), tint = if (showQueue) Sp.Accent else Sp.TextDim)
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, tr("Opsi", "Options"), tint = Sp.TextDim) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = Sp.CardHigh, shape = RoundedCornerShape(14.dp)) {
                        DropdownMenuItem(text = { Text(tr("Buka artis", "Go to artist")) }, onClick = { menu = false; openArtistOf(context, track, onOpen) })
                        if (!track.video) DropdownMenuItem(text = { Text(tr("Buka album", "Go to album")) }, onClick = { menu = false; openAlbumOf(context, track, onOpen) })
                        if (!track.isYouTube) DropdownMenuItem(text = { Text(tr("Pilih sumber audio", "Choose audio source")) }, onClick = { menu = false; c.matchPicker.value = track })
                    }
                }
            }

            ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            LyricsCard(lyrics, roman, player, tintState, visible = active, tapToSeek = local.settings.tapLyricsToSeek,
                onFullscreen = { fullscreenLyrics = true })
            Spacer(Modifier.height(32.dp))
        }

        // Full-screen lyrics on top of Now Playing.
        androidx.compose.animation.AnimatedVisibility(
            visible = fullscreenLyrics && lyrics != null,
            enter = androidx.compose.animation.fadeIn(tween(220)) +
                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(stiffness = 500f)) { it / 10 },
            exit = androidx.compose.animation.fadeOut(tween(160)) +
                androidx.compose.animation.slideOutVertically(tween(180)) { it / 14 },
        ) {
            lyrics?.let {
                FullscreenLyrics(track, it, roman, ui, player, tintState, local.settings, lite) { fullscreenLyrics = false }
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = fullscreenLyrics) { fullscreenLyrics = false }
}

private fun lyricLines(l: Lyrics): List<String> =
    if (l.isSynced) l.synced.map { it.text } else l.plain.orEmpty().lines()

/** Original line with its Latin-letter version underneath (when there is one). */
@Composable
private fun LyricLineWithRoman(
    text: String, roman: String?, color: Color, fontSize: androidx.compose.ui.unit.TextUnit,
    align: TextAlign = TextAlign.Start, weight: FontWeight = FontWeight.SemiBold, modifier: Modifier = Modifier,
) {
    Column(modifier) {
        Text(text.ifBlank { "♪" }, color = color, fontSize = fontSize, fontWeight = weight, textAlign = align,
            lineHeight = fontSize * 1.25f, modifier = Modifier.fillMaxWidth())
        if (!roman.isNullOrBlank()) {
            Text(roman, color = color.copy(alpha = color.alpha * 0.7f), fontSize = fontSize * 0.62f, fontWeight = FontWeight.Medium,
                textAlign = align, lineHeight = fontSize * 0.8f, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
        }
    }
}

/**
 * Full-screen lyrics: big lines, Latin version under each, the current line
 * highlighted and kept in view; tap a line to jump there. Screen stays on while open.
 */
@Composable
private fun FullscreenLyrics(
    track: dev.spooteer.data.model.Track, lyrics: Lyrics, roman: List<String?>,
    ui: PlayerUi, player: PlayerController, tint: androidx.compose.runtime.State<Color>,
    settings: dev.spooteer.data.local.AppSettings, lite: Boolean, onClose: () -> Unit,
) {
    // Screen stays on; "Sembunyikan status bar" hides the clock and battery meanwhile.
    LyricsScreenMode(hideStatusBar = settings.hideStatusBarInLyrics)
    val bg = Sp.Bg
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(listOf(lerpDark(tint.value), bg, bg))) }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (settings.lyricsCoverPlayPause) {
                    // Cover with a play/pause button on top: pause without leaving the lyrics.
                    Box(
                        Modifier.size(52.dp).clip(CircleShape).clickable(onClick = player::togglePlay),
                        contentAlignment = Alignment.Center,
                    ) {
                        CoverArt(track.artworkUrl, 52.dp, shape = CircleShape)
                        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.38f)))
                        Icon(
                            if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            tr("Putar/Jeda", "Play/Pause"), tint = Color.White, modifier = Modifier.size(26.dp),
                        )
                    }
                } else CoverArt(track.artworkUrl, 44.dp, shape = CircleShape)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artistLine, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                GlassButton(Icons.Default.FullscreenExit, tr("Tutup lirik layar penuh", "Close full-screen lyrics"), onClose)
            }

            val listState = rememberLazyListState()
            if (lyrics.isSynced) {
                val pos by player.position.collectAsStateWithLifecycle()
                val lines = lyrics.synced
                val active = lines.indexOfLast { it.timeMs <= pos.positionMs }.coerceAtLeast(0)
                // Keep the current line about a third from the top.
                LaunchedEffect(active) { listState.animateScrollToItem((active - 2).coerceAtLeast(0)) }
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 24.dp)) {
                    itemsIndexed(lines) { i, line ->
                        val color = when {
                            i == active -> Color.White
                            i < active -> Color.White.copy(alpha = 0.5f)
                            else -> Color.White.copy(alpha = 0.3f)
                        }
                        LyricLineWithRoman(
                            line.text, roman.getOrNull(i), color, 26.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .then(if (settings.tapLyricsToSeek) Modifier.clickable { player.seekTo(line.timeMs) } else Modifier)
                                .padding(vertical = 9.dp),
                        )
                    }
                }
            } else {
                val lines = lyricLines(lyrics)
                LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 24.dp)) {
                    itemsIndexed(lines) { i, line ->
                        LyricLineWithRoman(line, roman.getOrNull(i), Color.White, 22.sp, weight = FontWeight.SemiBold,
                            modifier = Modifier.padding(vertical = 6.dp))
                    }
                }
            }

            // Where the song is (drag to move), the same bar as in the player.
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                SeekBar(player, ui.isPlaying, active = true, lite = lite)
            }
            // Small controls so you don't have to leave the lyrics.
            Row(
                Modifier.fillMaxWidth().padding(start = 40.dp, end = 40.dp, top = 6.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = player::previous) { Icon(Icons.Default.SkipPrevious, tr("Sebelumnya", "Previous"), modifier = Modifier.size(30.dp)) }
                Box(
                    Modifier.size(62.dp).clip(CircleShape).background(Sp.Accent).clickable(onClick = player::togglePlay),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (ui.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, tr("Putar/Jeda", "Play/Pause"),
                        tint = Sp.OnAccent, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = player::next) { Icon(Icons.Default.SkipNext, tr("Berikutnya", "Next"), modifier = Modifier.size(30.dp)) }
            }
        }
    }
}

/** Previous, current and next lyric line, centered under the title (synced lyrics only). */
@Composable
private fun LyricsPreview(lyrics: Lyrics?, roman: List<String?>, player: PlayerController, onClick: () -> Unit) {
    if (lyrics == null || !lyrics.isSynced || lyrics.synced.isEmpty()) {
        Spacer(Modifier.height(18.dp))
        return
    }
    // Only this block (and the seek bar) reads the position ticks.
    val pos by player.position.collectAsStateWithLifecycle()
    val lines = lyrics.synced
    val active = lines.indexOfLast { it.timeMs <= pos.positionMs }
    Column(
        Modifier.fillMaxWidth().padding(vertical = 14.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        listOf(active - 1, active, active + 1).forEach { i ->
            val current = i == active
            Text(
                lines.getOrNull(i)?.text?.ifBlank { "♪" }.orEmpty(),
                color = if (current) Color.White else Color.White.copy(alpha = 0.38f),
                fontSize = if (current) 17.sp else 14.sp,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
            )
            // Latin version right under the current line.
            if (current) roman.getOrNull(i)?.let {
                Text(it, color = Sp.Aqua.copy(alpha = 0.85f), fontSize = 13.sp, textAlign = TextAlign.Center,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth())
            }
        }
        Text(tr("Ketuk untuk lirik layar penuh", "Tap for full-screen lyrics"), color = Color.White.copy(alpha = 0.3f), fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun SongVideoToggle(video: Boolean, onSelect: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.12f)).padding(3.dp)) {
        listOf(false to tr("Lagu", "Song"), true to "Video").forEach { (isVideo, label) ->
            val selected = video == isVideo
            Box(
                Modifier.clip(CircleShape).background(if (selected) Color.White else Color.Transparent)
                    .clickable { if (!selected) onSelect(isVideo) }
                    .padding(horizontal = 22.dp, vertical = 7.dp),
            ) { Text(label, color = if (selected) Color.Black else Color.White, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

@Composable
private fun SeekBar(player: PlayerController, playing: Boolean, active: Boolean, lite: Boolean) {
    // The thumb glides every frame (drawn, not recomposed); the time labels change once a second.
    val pos = rememberSmoothPosition(player, playing, active, lite)
    var preview by remember { mutableStateOf<Long?>(null) }
    val duration = pos.durationMs.value
    SmoothSeekBar(
        positionMs = pos.positionMs, durationMs = duration,
        active = Sp.Accent, inactive = Color.White.copy(alpha = 0.18f),
        onSeek = { player.seekTo(it) }, onDragPreview = { preview = it },
        modifier = Modifier.padding(top = 6.dp),
    )
    val seconds by remember { derivedStateOf { (preview ?: pos.positionMs.value) / 1000 } }
    Row(Modifier.fillMaxWidth()) {
        Text(formatTime(seconds * 1000), style = MaterialTheme.typography.labelSmall, color = Sp.TextDim)
        Spacer(Modifier.weight(1f))
        // Time left, like the reference ("-2:15").
        Text("-" + formatTime((duration - seconds * 1000).coerceAtLeast(0)), style = MaterialTheme.typography.labelSmall, color = Sp.TextDim)
    }
}

@Composable
private fun LyricsCard(
    lyrics: Lyrics?, roman: List<String?>, player: PlayerController, tint: androidx.compose.runtime.State<Color>,
    visible: Boolean, tapToSeek: Boolean, onFullscreen: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = 24.dp).clip(RoundedCornerShape(22.dp))
            .drawBehind { drawRect(lerpDark(tint.value).copy(alpha = 0.55f)) }.padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Lirik", "Lyrics"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            // Full-screen lyrics.
            if (lyrics != null) GlassButton(Icons.Default.Fullscreen, tr("Lirik layar penuh", "Full-screen lyrics"), onFullscreen)
        }
        Spacer(Modifier.height(12.dp))
        when {
            lyrics == null -> Text(tr("Lirik belum tersedia untuk lagu ini.", "No lyrics for this song yet."), color = Sp.TextDim)
            lyrics.isSynced -> {
                val pos by player.position.collectAsStateWithLifecycle()
                val lines = lyrics.synced
                val active = lines.indexOfLast { it.timeMs <= pos.positionMs }.coerceAtLeast(0)
                val listState = rememberLazyListState()
                // Follows the song only while the player is on screen (no hidden scrolling work).
                LaunchedEffect(active, visible) {
                    if (visible) listState.animateScrollToItem((active - 2).coerceAtLeast(0))
                }
                LazyColumn(state = listState, modifier = Modifier.heightIn(max = 340.dp)) {
                    itemsIndexed(lines) { i, line ->
                        LyricLineWithRoman(
                            line.text, roman.getOrNull(i),
                            when { i == active -> Color.White; i < active -> Color.White.copy(alpha = 0.6f); else -> Color.White.copy(alpha = 0.32f) },
                            22.sp,
                            // "Ganti lirik dengan ketukan": tap a line to jump to it in the song.
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .then(if (tapToSeek) Modifier.clickable { player.seekTo(line.timeMs) } else Modifier)
                                .padding(vertical = 5.dp),
                        )
                    }
                }
            }
            else -> Column {
                lyricLines(lyrics).forEachIndexed { i, line ->
                    LyricLineWithRoman(line, roman.getOrNull(i), Color.White, 16.sp, weight = FontWeight.SemiBold,
                        modifier = Modifier.padding(vertical = 3.dp))
                }
            }
        }
    }
}

@Composable
private fun QueueList(ui: PlayerUi, player: PlayerController) {
    // Only what's coming up, in play order: your songs first, then the Autoplay recommendations.
    // Each song can be dragged by its "≡" handle within its own group.
    val auto = { e: QueueEntry -> ui.queueAuto.getOrElse(e.place) { false } }
    val order = rememberDragOrder(remember(ui.upcoming, ui.queue) { queueEntries(ui.upcoming, ui.queue) })
    val listState = rememberLazyListState()
    val drag = rememberReorderableLazyListState(listState) { from, to ->
        order.move(from, to, keyOf = { it.key }, canMove = { a, b -> auto(a) == auto(b) })
    }
    val mine = order.items.filterNot(auto)
    val recommended = order.items.filter(auto)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), state = listState) {
        item(key = "h-now") { QueueHeader(tr("Sedang diputar", "Now playing")) }
        ui.queue.getOrNull(ui.queueIndex)?.let { item(key = "now") { QueueRow(it, current = true, onClick = {}) } }
        fun section(key: String, title: String, entries: List<QueueEntry>) {
            if (entries.isEmpty()) return
            item(key = key) { QueueHeader(title) }
            items(entries, key = { it.key }) { e ->
                val i = e.place
                ReorderableItem(drag, key = e.key) { dragging ->
                    // In the queue, "remove" takes the song out of the queue.
                    QueueRow(
                        ui.queue[i], dragging = dragging, onClick = { player.skipToIndex(i) }, onRemove = { player.removeAt(i) },
                        handle = { DragHandle(order, onDrop = { now -> player.moveUpcoming(now.map { it.place }) }, tint = Sp.TextDim) },
                    )
                }
            }
        }
        section("h-mine", tr("Antrean kamu", "Your queue"), mine)
        section("h-auto", tr("Berikutnya dari Rekomendasi", "Next from recommendations"), recommended)
        if (order.items.isEmpty()) item(key = "finding") {
            Text(tr("Mencari lagu yang mirip…", "Finding similar songs…"), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
        }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun QueueHeader(title: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, color = Sp.TextDim, modifier = Modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
private fun QueueRow(
    t: dev.spooteer.data.model.Track,
    current: Boolean = false,
    dragging: Boolean = false,
    onClick: () -> Unit,
    onRemove: (() -> Unit)? = null,
    handle: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (dragging) Modifier.clip(RoundedCornerShape(10.dp)).background(Sp.CardHigh) else Modifier)
            .clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(t.artworkUrl, 44.dp, shape = RoundedCornerShape(8.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.title, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (current) Sp.Accent else Sp.Text)
            Text(t.artistLine, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
        }
        if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Default.Close, tr("Hapus dari antrean", "Remove from queue"), tint = Sp.TextDim) }
        handle?.invoke()
    }
}
