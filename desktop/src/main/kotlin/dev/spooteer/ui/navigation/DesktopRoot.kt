package dev.spooteer.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.spooteer.container
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.model.CollectionType
import dev.spooteer.desktop.BackDispatcher
import dev.spooteer.desktop.Toasts
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.desktop.CollectionPage
import dev.spooteer.ui.desktop.PlayerCard
import dev.spooteer.ui.desktop.RemoteCard
import dev.spooteer.ui.desktop.RightColumn
import dev.spooteer.ui.desktop.Sidebar
import dev.spooteer.ui.desktop.TitleStrip
import dev.spooteer.ui.desktop.ResizeGap
import dev.spooteer.ui.desktop.ColumnLine
import dev.spooteer.ui.desktop.LibraryFilter
import dev.spooteer.ui.desktop.drawAppBackdrop
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import dev.spooteer.ui.desktop.Dk
import dev.spooteer.ui.desktop.DownloadsPage
import dev.spooteer.ui.desktop.HistoryPage
import dev.spooteer.ui.desktop.HomePage
import dev.spooteer.ui.desktop.ImportPage
import dev.spooteer.ui.desktop.LibraryPage
import dev.spooteer.ui.desktop.LocalSearch
import dev.spooteer.ui.desktop.NowPlayingFull
import dev.spooteer.data.model.SearchPick
import dev.spooteer.ui.desktop.SearchPage
import dev.spooteer.ui.desktop.SearchRow
import dev.spooteer.ui.desktop.SearchState
import dev.spooteer.ui.screens.SettingsScreen
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val navJson = Json { ignoreUnknownKeys = true }

fun NavHostController.openCollection(ref: CollectionRef) {
    // "Unduhan" has its own page on Windows.
    if (ref.kind == CollectionType.DOWNLOADS) { navigate("downloads") { launchSingleTop = true }; return }
    val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
        .encodeToString(navJson.encodeToString(CollectionRef.serializer(), ref).toByteArray())
    navigate("collection/$encoded")
}

private fun decodeRef(s: String): CollectionRef =
    navJson.decodeFromString(CollectionRef.serializer(), String(java.util.Base64.getUrlDecoder().decode(s)))

/** Shared with the window: Esc goes back, Ctrl K focuses search, the mini player swaps windows. */
class DesktopNav {
    var nav: NavHostController? = null
    var closeNowPlaying: (() -> Boolean)? = null
    var closeSearch: (() -> Boolean)? = null
    var focusSearch: (() -> Unit)? = null
    /** True while the small "mini player" window is shown instead of the main one. */
    val miniPlayer: MutableState<Boolean> = mutableStateOf(false)

    /** Pages left with "back", newest last, for the title bar's forward arrow. */
    val forward = androidx.compose.runtime.mutableStateListOf<String>()
    /** Set while [goForward] navigates, so that page doesn't clear [forward]. */
    var replaying = false

    fun back() {
        if (BackDispatcher.back()) return
        if (closeSearch?.invoke() == true) return
        if (closeNowPlaying?.invoke() == true) return
        nav?.let { n ->
            if (n.previousBackStackEntry == null) return
            n.currentBackStackEntry?.let { routeOf(it) }?.let { forward.add(it) }
            n.popBackStack()
        }
    }

    fun goForward() {
        val route = forward.removeLastOrNull() ?: return
        replaying = true
        nav?.navigate(route)
    }

    /** The entry's route with its argument filled in ("collection/{ref}" → "collection/…"). */
    private fun routeOf(entry: androidx.navigation.NavBackStackEntry): String? {
        val pattern = entry.destination.route ?: return null
        if (!pattern.contains("{ref}")) return pattern
        val ref = entry.savedStateHandle.get<String>("ref") ?: return null
        return pattern.replace("{ref}", ref)
    }
}

/**
 * Top-level pages (sidebar links): always open the page itself, on top of Home. No per-page
 * saved stacks like the phone's tabs: restoring them brought back whatever had been opened on
 * top of that page before (e.g. "Impor Spotify" reopening Liked songs).
 */
private fun NavHostController.goTop(route: String) {
    navigate(route) {
        popUpTo("home")
        launchSingleTop = true
    }
}

/**
 * The Windows layout: navigation along the top, the page in the middle and the player
 * ("deck") on the right. "Sedang diputar" fills the window when opened.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun DesktopRoot(player: PlayerController, desktopNav: DesktopNav) {
    val nav = rememberNavController()
    desktopNav.nav = nav
    val ui by player.ui.collectAsStateWithLifecycle()
    /** Full-screen "now playing": null = closed, 0 = lyrics, 1 = queue. */
    val nowPlaying = remember { mutableStateOf<Int?>(null) }
    desktopNav.closeNowPlaying = { if (nowPlaying.value != null) { nowPlaying.value = null; true } else false }
    if (ui.track == null && nowPlaying.value != null) nowPlaying.value = null
    val search = remember { SearchState() }
    desktopNav.closeSearch = { search.open.also { search.close() } }
    desktopNav.focusSearch = { nowPlaying.value = null; search.focusTick++ }

    LaunchedEffect(ui.isPlaying) {
        while (ui.isPlaying) { player.tick(); delay(500) }
    }

    val c = LocalContext.current.container
    val store = c.store
    val marksFlow = remember(store) {
        store.state
            .map { Triple(it.liked, it.playlists, it.matches) }
            .distinctUntilChanged { a, b -> a.first === b.first && a.second === b.second && a.third === b.third }
            .map { (l, p, m) -> dev.spooteer.ui.components.TrackMarks.of(l, p, m) }
            .flowOn(kotlinx.coroutines.Dispatchers.Default)
    }
    val marks by marksFlow.collectAsStateWithLifecycle(
        remember { store.state.value.let { dev.spooteer.ui.components.TrackMarks.of(it.liked, it.playlists, it.matches) } },
    )
    val chromeHeight = remember { mutableIntStateOf(0) }
    val bgPrefs by remember(store) {
        store.state.map { it.settings.customBackground to it.settings.backgroundDim }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(store.state.value.settings.let { it.customBackground to it.backgroundDim })
    val pictureState = dev.spooteer.ui.theme.CustomBackground.remember(bgPrefs.first, false)
    val dimState = androidx.compose.runtime.rememberUpdatedState(bgPrefs.second)
    val dark = dev.spooteer.ui.theme.Sp.isDark
    val glow = dev.spooteer.ui.theme.Sp.Glow
    val playing = ui.track != null
    // A phone playing (chosen with "Putar di …", or while nothing plays here): its card instead.
    val remote = dev.spooteer.ui.components.rememberRemotePeer(ui.isPlaying)
    dev.spooteer.ui.components.LinkProblemToasts()
    val artTarget by dev.spooteer.ui.theme.rememberArtworkColor(ui.track?.artworkUrl, dev.spooteer.ui.theme.Sp.Accent)
    val artColor = androidx.compose.animation.animateColorAsState(artTarget, androidx.compose.animation.core.tween(700), label = "art")

    val stack by nav.currentBackStack.collectAsStateWithLifecycle()
    val route = stack.lastOrNull()?.destination?.route
    val openRef: (CollectionRef) -> Unit = { nav.openCollection(it) }
    val pages = stack.count { it.destination !is androidx.navigation.NavGraph }
    // A newly opened page (not one brought back with "forward") ends the forward history.
    val lastPages = remember { intArrayOf(0) }
    LaunchedEffect(pages) {
        if (pages > lastPages[0] && lastPages[0] > 0) {
            if (desktopNav.replaying) desktopNav.replaying = false else desktopNav.forward.clear()
        }
        lastPages[0] = pages
    }
    /** The collection on screen, highlighted in the sidebar. */
    val currentId = stack.lastOrNull()?.takeIf { route == "collection/{ref}" }
        ?.let { e -> runCatching { decodeRef(e.savedStateHandle.get<String>("ref")!!).id }.getOrNull() }
    val prefs = dev.spooteer.ui.desktop.LayoutPrefs

    // The panel under the search field: earlier searches, or what fits the text so far.
    dev.spooteer.ui.desktop.SearchHintsLoader(search) { c.youtubeMusic.searchHints(it) }
    val searched by remember(store) {
        store.state.map { it.searchHistory to it.searchPicks }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(store.state.value.let { it.searchHistory to it.searchPicks })
    val searchRows = remember(search.query, search.hints, searched) {
        dev.spooteer.ui.desktop.searchRows(search.query, search.hints, searched.first, searched.second)
    }
    androidx.compose.runtime.SideEffect { search.rows = searchRows }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun pickSearch(row: SearchRow, play: Boolean) {
        search.close()
        focusManager.clearFocus()
        when (row) {
            is SearchRow.Word, is SearchRow.All -> {
                val q = if (row is SearchRow.Word) row.text else (row as SearchRow.All).query
                if (search.submit(q)) { store.addSearch(q); if (route != "search") nav.goTop("search") }
            }
            is SearchRow.Song -> { store.addSearchPick(SearchPick(track = row.track)); player.play(listOf(row.track), asVideo = row.track.video) }
            is SearchRow.Page -> {
                store.addSearchPick(SearchPick(ref = row.ref))
                if (play) dev.spooteer.ui.screens.playCollection(context, player, row.ref, scope) else openRef(row.ref)
            }
            SearchRow.Browse -> { search.mode = dev.spooteer.ui.desktop.SearchMode.BROWSE; if (route != "search") nav.goTop("search") }
        }
    }
    // The text goes with the results page (and what was opened from it); other pages start clean.
    LaunchedEffect(route) {
        if (route == null || search.focused || search.open) return@LaunchedEffect
        when {
            route == "search" && search.mode == dev.spooteer.ui.desktop.SearchMode.RESULTS -> search.set(search.submitted)
            route != "search" && !route.startsWith("collection/") -> search.set("")
        }
    }
    // Opening: the window, glass and sidebar are drawn first; the page and the right column
    // (the heavy parts) come one frame later and fade in, so the window shows up sooner.
    val contentReady = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; contentReady.value = true }
    val fadeInSlow = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(280))

    CompositionLocalProvider(
        dev.spooteer.ui.components.LocalTrackMarks provides marks,
        dev.spooteer.ui.screens.LocalBottomChromeHeight provides chromeHeight,
        LocalSearch provides search,
    ) {
        Box(
            Modifier.fillMaxSize().background(Dk.Window)
                .drawBehind {
                    val picture = pictureState.value
                    if (picture != null) {
                        // Your own background picture (Settings), dimmed so text stays readable.
                        val scale = maxOf(size.width / picture.width, size.height / picture.height)
                        val w = (picture.width * scale).toInt(); val h = (picture.height * scale).toInt()
                        drawImage(
                            picture,
                            dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                            dstSize = IntSize(w, h),
                        )
                        drawRect((if (dark) Color.Black else Color.White).copy(alpha = dimState.value))
                    }
                    drawAppBackdrop(if (picture == null) glow else listOf(Color.Transparent, Color.Transparent), if (playing) artColor.value else null, dark)
                }
                // The mouse's "back" side button works like Esc.
                .onPointerEvent(PointerEventType.Press) { if (it.buttons.isBackPressed) desktopNav.back() }
                // A click next to the search panel closes it, and still does what it was meant for.
                .onPointerEvent(PointerEventType.Press, androidx.compose.ui.input.pointer.PointerEventPass.Initial) { e ->
                    // Out of the field as well, so Space plays and pauses again.
                    if (e.changes.firstOrNull()?.let { search.pressedAt(it.position) } == true) focusManager.clearFocus()
                },
        ) {
            Column(Modifier.fillMaxSize()) {
                TitleStrip(
                    canBack = pages > 1,
                    canForward = desktopNav.forward.isNotEmpty(),
                    onBack = { desktopNav.back() },
                    onForward = { desktopNav.goForward() },
                )
                // One sheet of glass: sidebar | page + player | recommendations, artists, lyrics.
                val sheet = RoundedCornerShape(16.dp)
                Row(
                    Modifier.weight(1f).fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                        .clip(sheet).background(Dk.Glass).border(1.dp, Dk.Edge, sheet),
                ) {
                    Sidebar(
                        route = route,
                        currentId = currentId,
                        onHome = { nav.goTop("home") },
                        onSearchPick = ::pickSearch,
                        onHistory = { nav.goTop("history") },
                        onDownloads = { nav.goTop("downloads") },
                        onTogether = { nav.goTop("together") },
                        onImport = { nav.goTop("import") },
                        onSettings = { nav.goTop("settings") },
                        onShelf = { s -> LibraryFilter.shelf = s; nav.goTop("library") },
                        onOpen = openRef,
                        modifier = Modifier.width(232.dp),
                    )
                    ColumnLine()
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            NavHost(nav, startDestination = "home", modifier = Modifier.fillMaxSize(),
                                // Pages fade in with a small lift; the old one just fades out.
                                enterTransition = {
                                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 40)) +
                                        androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(260, delayMillis = 40)) { it / 40 }
                                },
                                exitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) },
                                popEnterTransition = { androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 40)) },
                                popExitTransition = { androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)) },
                            ) {
                                composable("home") {
                                    androidx.compose.animation.AnimatedVisibility(contentReady.value, enter = fadeInSlow) { HomePage(player, nav) }
                                }
                                composable("search") { SearchPage(player, nav) }
                                composable("library") { LibraryPage(nav) }
                                composable("history") { HistoryPage(player, nav) }
                                composable("downloads") { DownloadsPage(player, nav) }
                                composable("together") { dev.spooteer.ui.desktop.TogetherPage(player) }
                                composable("import") { ImportPage(nav) }
                                composable("settings") { Page { SettingsScreen(nav) } }
                                composable("log") { Page { dev.spooteer.ui.screens.LogScreen(nav) } }
                                composable("appearance") { Page { dev.spooteer.ui.screens.AppearanceScreen(nav) } }
                                composable(
                                    "collection/{ref}",
                                    arguments = listOf(navArgument("ref") { type = NavType.StringType }),
                                ) { entry -> CollectionPage(decodeRef(entry.savedStateHandle.get<String>("ref")!!), player, nav) }
                            }
                        }
                        // The player card rises in when a song starts.
                        androidx.compose.animation.AnimatedVisibility(
                            playing || remote != null,
                            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220)) +
                                androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(260)),
                            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)) +
                                androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(220)),
                        ) {
                            if (remote != null) RemoteCard(remote, player, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = 4.dp))
                            else PlayerCard(
                                ui, player,
                                onNowPlaying = { nowPlaying.value = 0 },
                                onQueue = { nowPlaying.value = 1 },
                                onMiniPlayer = { desktopNav.miniPlayer.value = true },
                                onOpen = openRef,
                                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp, top = 4.dp),
                            )
                        }
                    }
                    // Dragging the line left widens the right column.
                    ResizeGap(onDrag = { d -> prefs.setSide(prefs.sideWidth - d) }, onDone = { prefs.save() })
                    Box(Modifier.width(prefs.sideWidth.dp).fillMaxHeight()) {
                        androidx.compose.animation.AnimatedVisibility(contentReady.value, enter = fadeInSlow) {
                            RightColumn(
                                ui, player,
                                onLyrics = { nowPlaying.value = 0 },
                                onQueue = { nowPlaying.value = 1 },
                                onMood = { m ->
                                    dev.spooteer.ui.desktop.SearchRequests.mood = m
                                    search.mode = dev.spooteer.ui.desktop.SearchMode.BROWSE
                                    nav.goTop("search")
                                },
                                onOpen = openRef,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            if (search.open) dev.spooteer.ui.desktop.SearchPanel(
                search, ::pickSearch,
                onRemove = { row ->
                    when (row) {
                        is SearchRow.Word -> store.removeSearch(row.text)
                        is SearchRow.Song -> store.removeSearchPick(row.track.id)
                        is SearchRow.Page -> store.removeSearchPick(row.ref.id)
                        else -> Unit
                    }
                    runCatching { search.focus.requestFocus() } // the arrow keys keep working
                },
                onClear = { store.clearSearches(); runCatching { search.focus.requestFocus() } },
                modifier = Modifier.offset { search.fieldBounds.let { IntOffset(it.left.toInt(), it.bottom.toInt() + 6.dp.roundToPx()) } },
            )

            val tab = nowPlaying.value
            if (tab != null && ui.track != null) {
                NowPlayingFull(
                    ui, player,
                    onClose = { nowPlaying.value = null },
                    onMiniPlayer = { nowPlaying.value = null; desktopNav.miniPlayer.value = true },
                    onOpen = { ref -> nowPlaying.value = null; openRef(ref) },
                    startTab = tab,
                )
            }

            val picking by c.matchPicker.collectAsStateWithLifecycle()
            picking?.let { t -> dev.spooteer.ui.screens.MatchPickerDialog(t) { c.matchPicker.value = null } }
            val adding by c.playlistPicker.collectAsStateWithLifecycle()
            adding?.let { t -> dev.spooteer.ui.screens.PlaylistPickerDialog(t) { c.playlistPicker.value = null } }
            dev.spooteer.ui.screens.UpdateDialogHost()
            LaunchedEffect(Unit) {
                delay(4000)
                c.updater.checkIfDue()
            }

            ToastHost(Modifier.align(Alignment.BottomCenter).padding(bottom = if (playing) 130.dp else 36.dp))
        }
    }
}

/** Pages made for a phone (Settings): readable width with page padding. */
@Composable
private fun Page(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.TopStart) {
        Box(Modifier.widthIn(max = 900.dp).fillMaxSize()) { content() }
    }
}

@Composable
private fun ToastHost(modifier: Modifier) {
    val message by Toasts.current.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        delay(if (m.long) 3500 else 2000)
        Toasts.dismiss(m.id)
    }
    val m = message ?: return
    Text(
        m.text,
        color = Color.White,
        modifier = modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(12.dp)).background(Sp.shade(0xEE1E2B3D)).padding(horizontal = 18.dp, vertical = 12.dp),
    )
}
