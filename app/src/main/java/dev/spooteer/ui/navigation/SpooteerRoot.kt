package dev.spooteer.ui.navigation

import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.outlined.LibraryBooks
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import dev.spooteer.container
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.screens.CollectionScreen
import dev.spooteer.ui.screens.HomeScreen
import dev.spooteer.ui.screens.ImportScreen
import dev.spooteer.ui.screens.LibraryScreen
import dev.spooteer.ui.screens.MiniPlayer
import dev.spooteer.ui.screens.NowPlayingScreen
import dev.spooteer.ui.screens.SearchScreen
import dev.spooteer.ui.screens.SettingsScreen
import dev.spooteer.ui.screens.goToTab
import dev.spooteer.ui.theme.ForceDarkColors
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import dev.spooteer.ui.theme.rememberArtworkColor
import kotlinx.serialization.json.Json

private val navJson = Json { ignoreUnknownKeys = true }

fun NavHostController.openCollection(ref: CollectionRef) {
    val encoded = Base64.encodeToString(
        navJson.encodeToString(CollectionRef.serializer(), ref).toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP,
    )
    navigate("collection/$encoded")
}

private fun decodeRef(s: String): CollectionRef =
    navJson.decodeFromString(CollectionRef.serializer(), String(Base64.decode(s, Base64.URL_SAFE)))

private enum class Tab(val route: String) {
    HOME("home"), SEARCH("search"), RECOGNIZE("recognize"), LIBRARY("library");

    val label: String get() = when (this) {
        HOME -> dev.spooteer.i18n.tr("Beranda", "Home")
        SEARCH -> dev.spooteer.i18n.tr("Cari", "Search")
        RECOGNIZE -> dev.spooteer.i18n.tr("Kenali musik", "Identify music")
        LIBRARY -> dev.spooteer.i18n.tr("Koleksi", "Library")
    }

    /** Short text under the icon in the tab bar (one word each, so all four fit on small phones). */
    val shortLabel: String get() = when (this) {
        RECOGNIZE -> dev.spooteer.i18n.tr("Kenali", "Identify")
        else -> label
    }
}

private val tabRoutes = Tab.entries.map { it.route }.toSet()

// ---- Transitions: fades + a small slide, GPU-only (no relayout) -----------------
// "Emphasized" curves (quick start, long soft landing) feel smoother than linear-ish easing;
// the new screen fades in slightly after the old one starts fading out, so they don't fight.
private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
private const val IN_MS = 300
private const val OUT_MS = 160

private fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch() =
    initialState.destination.route in tabRoutes && targetState.destination.route in tabRoutes

/** +1 when moving to a tab on the right, -1 to the left (tab switches slide that way). */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.tabDirection(): Int {
    val from = Tab.entries.indexOfFirst { it.route == initialState.destination.route }
    val to = Tab.entries.indexOfFirst { it.route == targetState.destination.route }
    return if (to >= from) 1 else -1
}

private val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    if (isTabSwitch()) {
        // Tab change: a quick crossfade with only a hint of sideways movement (toward the new tab).
        val dir = tabDirection()
        fadeIn(tween(160, easing = LinearOutSlowInEasing)) +
            slideInHorizontally(tween(200, easing = Emphasized)) { it * dir / 24 }
    } else fadeIn(tween(220, delayMillis = 50, easing = LinearOutSlowInEasing)) +
        slideInHorizontally(tween(IN_MS, easing = Emphasized)) { it / 10 }
}
private val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    if (isTabSwitch()) fadeOut(tween(100, easing = FastOutLinearInEasing))
    else fadeOut(tween(OUT_MS, easing = FastOutLinearInEasing))
}

private val popEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
    fadeIn(tween(220, delayMillis = 50, easing = LinearOutSlowInEasing)) +
        slideInHorizontally(tween(IN_MS, easing = Emphasized)) { -it / 16 }
}
private val popExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    fadeOut(tween(OUT_MS, easing = FastOutLinearInEasing)) + slideOutHorizontally(tween(200, easing = EmphasizedAccelerate)) { it / 10 }
}

@Composable
fun SpooteerRoot(player: PlayerController) {
    val nav = rememberNavController()
    val ui by player.ui.collectAsStateWithLifecycle()
    // Music on the laptop ("Putar di …", or while nothing plays here): shown and controlled instead.
    val remote = dev.spooteer.ui.components.rememberRemotePeer(ui.isPlaying)
    var nowPlayingOpen by rememberSaveable { mutableStateOf(false) }

    // Progress ticker: only while playing; only the progress UI reads player.position.
    LaunchedEffect(ui.isPlaying) {
        while (ui.isPlaying) { player.tick(); delay(500) }
    }

    val scope = rememberCoroutineScope()
    // Now Playing as a sheet: 1 = hidden below the screen, 0 = fully open. Follows your finger
    // (swipe up on the mini player, swipe down on the player); tap opens it too.
    val sheet = remember { Animatable(if (nowPlayingOpen) 0f else 1f) }
    var heightPx by remember { mutableFloatStateOf(1f) }
    // Settles with a spring that starts at your finger's speed: no jump when you let go,
    // no bounce at the end (critically damped).
    fun setOpen(open: Boolean, velocityPx: Float = 0f) {
        nowPlayingOpen = open
        scope.launch {
            sheet.animateTo(
                if (open) 0f else 1f,
                spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f),
                initialVelocity = velocityPx / heightPx,
            )
        }
    }
    val pendingTab = androidx.compose.ui.platform.LocalContext.current.container.pendingTab
    val asked by pendingTab.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        val route = asked?.takeIf { it in tabRoutes } ?: return@LaunchedEffect
        pendingTab.value = null
        setOpen(false)
        nav.goToTab(route)
    }
    fun dragSheet(deltaPx: Float) { scope.launch { sheet.snapTo((sheet.value + deltaPx / heightPx).coerceIn(0f, 1f)) } }
    fun releaseSheet(velocityPx: Float) {
        // Fling or past ~a quarter of the way: go where you were heading; otherwise back.
        val open = when {
            velocityPx < -900f -> true
            velocityPx > 900f -> false
            else -> sheet.value < 0.25f || (!nowPlayingOpen && sheet.value < 0.75f)
        }
        setOpen(open, velocityPx)
    }
    val sheetVisible by remember { derivedStateOf { sheet.value < 1f } }
    // The mini player's place on screen: the full player grows out of it (and back into it).
    var miniBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    // The full player is built ~1 s after start (while you aren't looking), so opening it
    // later doesn't stall on its first frame.
    var prewarm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1200); prewarm = true }

    // Background: palette gradient at the top of every screen; the playing song's colour at the bottom.
    val bg = Sp.Bg
    val glow = Sp.Glow
    val dark = Sp.isDark
    val music = ui.track != null
    // Song colour and glow are read only while drawing: changing songs animates the
    // background without recomposing the screens above it.
    val artColorState = rememberArtworkColor(ui.track?.artworkUrl, Sp.Accent)
    val musicAlphaState = animateFloatAsState(if (music) (if (dark) 0.24f else 0.16f) else 0f, tween(600), label = "musicGlow")

    // Everything under the full player: not drawn while the player covers the whole screen
    // (it's hidden anyway), so an open player costs the GPU one screen per frame, not two.
    val underSheet = Modifier.drawWithContent { if (sheet.value > 0f) drawContent() }

    // Liked / in-a-playlist marks for every song row, rebuilt only when those lists change.
    val store = androidx.compose.ui.platform.LocalContext.current.container.store
    // Built off the main thread, and only when likes/playlists/matches change (not on every
    // store write such as play history), so the root never recomposes for it.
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

    // "Latar belakang": your own picture behind every tab and Search, dimmed for readability.
    val rootContainer = androidx.compose.ui.platform.LocalContext.current.container
    val bgPrefs by remember(store) {
        store.state.map { Triple(it.settings.customBackground, it.settings.backgroundDim, it.settings.liteMode) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(store.state.value.settings.let { Triple(it.customBackground, it.backgroundDim, it.liteMode) })
    val pictureState = dev.spooteer.ui.theme.CustomBackground.remember(bgPrefs.first, remember(bgPrefs) { rootContainer.isLiteMode() })
    val hasPicture = pictureState.value != null
    val dimState = rememberUpdatedState(bgPrefs.second)

    CompositionLocalProvider(
        dev.spooteer.ui.components.LocalTrackMarks provides marks,
        dev.spooteer.ui.screens.LocalBottomChromeHeight provides chromeHeight,
    ) {
    BoxWithConstraints(Modifier.fillMaxSize().background(bg)) {
        heightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        Box(
            Modifier.fillMaxSize().then(underSheet).drawBehind {
                val picture = pictureState.value
                if (picture != null) {
                    // Fill the screen like a wallpaper (center crop), then a dark (light theme: white)
                    // veil so text stays readable on any photo.
                    val scale = maxOf(size.width / picture.width, size.height / picture.height)
                    val w = (picture.width * scale).toInt(); val h = (picture.height * scale).toInt()
                    drawImage(
                        picture,
                        dstOffset = IntOffset(((size.width - w) / 2).toInt(), ((size.height - h) / 2).toInt()),
                        dstSize = IntSize(w, h),
                    )
                    drawRect((if (dark) Color.Black else Color.White).copy(alpha = dimState.value))
                } else {
                    drawRect(Brush.verticalGradient(glow, startY = 0f, endY = size.height * 0.5f))
                }
                // While music plays, a little of the cover's colour rises from the bottom.
                val musicAlpha = musicAlphaState.value
                if (musicAlpha > 0f) {
                    drawRect(Brush.verticalGradient(
                        listOf(Color.Transparent, artColorState.value.copy(alpha = musicAlpha)),
                        startY = size.height * 0.5f, endY = size.height,
                    ))
                }
            },
        )
        NavHost(
            nav, startDestination = Tab.HOME.route,
            modifier = Modifier.fillMaxSize().then(underSheet),
            enterTransition = enter, exitTransition = exit, popEnterTransition = popEnter, popExitTransition = popExit,
        ) {
            composable(Tab.HOME.route) { HomeScreen(player, nav) }
            composable(Tab.SEARCH.route) { SearchScreen(player, nav) }
            composable(Tab.RECOGNIZE.route) { dev.spooteer.ui.screens.RecognizeScreen(player, nav) }
            composable(Tab.LIBRARY.route) { LibraryScreen(nav) }
            composable("history") { dev.spooteer.ui.screens.HistoryScreen(player, nav) }
            composable("together") { dev.spooteer.ui.screens.ListenTogetherScreen(player, nav) }
            composable("link-scan") { dev.spooteer.ui.screens.LinkScanScreen(nav) }
            composable("settings") { SettingsScreen(nav) }
            composable("appearance") { dev.spooteer.ui.screens.AppearanceScreen(nav) }
            composable("log") { dev.spooteer.ui.screens.LogScreen(nav) }
            composable("import") { ImportScreen(nav) }
            composable(
                "collection/{ref}",
                arguments = listOf(navArgument("ref") { type = NavType.StringType }),
            ) { entry -> CollectionScreen(decodeRef(entry.arguments!!.getString("ref")!!), player, nav) }
        }

        // Status bar scrim: scrolled content never collides with the clock/icons.
        Box(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().then(underSheet)
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(
                    if (hasPicture) bg.copy(alpha = 0.6f)
                    else glow.first().compositeOver(bg).copy(alpha = 0.97f),
                ),
        )

        // Bottom chrome: fade (tinted by the playing song) + floating mini player + floating tab bar.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(underSheet)
                .onSizeChanged { chromeHeight.intValue = it.height }
                .drawBehind {
                    val chrome = if (music) lerp(bg, artColorState.value, if (dark) 0.22f else 0.14f) else bg
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, chrome.copy(alpha = 0.88f), chrome)))
                }
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            val drag = rememberDraggableState { delta -> dragSheet(delta) }
            AnimatedVisibility(
                ui.track != null || remote != null,
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 380f)) { it } + fadeIn(tween(220)),
                exit = slideOutVertically(tween(200, easing = FastOutLinearInEasing)) { it / 2 } + fadeOut(tween(160)),
            ) {
                ForceDarkColors {
                    // Music playing on the laptop: its mini player instead (tap for its full player).
                    if (remote != null) dev.spooteer.ui.screens.RemoteMiniPlayer(remote, onOpen = { dev.spooteer.ui.screens.LinkSheets.remote = true })
                    else MiniPlayer(
                        ui, player, onOpen = { setOpen(true) },
                        // Swipe up on the mini player to open the full player (no handle needed).
                        // Its place on screen is where the full player grows from.
                        modifier = Modifier.onGloballyPositioned { miniBounds = it.boundsInRoot() }.draggable(
                            drag, Orientation.Vertical,
                            onDragStopped = { velocity -> releaseSheet(velocity) },
                        ),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            BottomBar(nav)
        }

        // Registered before Now Playing, so Now Playing's own back handlers (full-screen lyrics) win.
        BackHandler(enabled = nowPlayingOpen) { setOpen(false) }
        if ((sheetVisible || prewarm) && ui.track != null) {
            // The mini player's colour (dark end of its gradient): what the pill looks like at first.
            val pillColor = Sp.shade(0xFF1A1D23)
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        // The player grows out of the mini player: a pill at the mini player's place
                        // and size that widens and rises to the full screen while its corners
                        // straighten (and shrinks back into it when closed or swiped down).
                        // Hidden = drawn nowhere, not touchable.
                        val open = 1f - sheet.value
                        val r = playerBounds(miniBounds, size.width, size.height, open)
                        // Closed: below the screen, so it never catches taps or swipes meant for the
                        // mini player (it would sit invisibly right on top of it).
                        translationY = if (sheet.value >= 1f) size.height else r.top
                        val pill = (miniBounds.height.takeIf { it > 0f } ?: 66.dp.toPx()) / 2f
                        shape = PillAt(r.left, r.right, r.height, lerpFloat(pill, 0f, open))
                        clip = sheet.value > 0f
                    }
                    // Hidden (pre-built) player: kept ready but not drawn at all, so it costs the GPU nothing.
                    .drawWithContent {
                        if (sheet.value >= 1f) return@drawWithContent
                        // At first the pill looks like the mini player, then the player fades in over it.
                        val open = 1f - sheet.value
                        if (open < 1f) drawRect(pillColor.copy(alpha = (open / 0.12f).coerceIn(0f, 1f)))
                        drawContent()
                    }
                    // Open player: taps on its empty areas must not reach the screen underneath.
                    .then(if (sheetVisible) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)
                    .then(if (sheetVisible) Modifier else Modifier.clearAndSetSemantics { }),
            ) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((1f - sheet.value - 0.04f) / 0.3f).coerceIn(0f, 1f) }) {
                ForceDarkColors {
                    NowPlayingScreen(
                        ui, player,
                        active = sheetVisible,
                        sheetOffset = { sheet.value * heightPx },
                        onSheetDrag = ::dragSheet,
                        onSheetRelease = ::releaseSheet,
                        onClose = { setOpen(false) },
                        onOpen = { ref ->
                            // Close Now Playing, then show the artist/album page.
                            setOpen(false)
                            nav.openCollection(ref)
                        },
                    )
                }
                }
            }
        }

        // "Hubungkan ke perangkat" and the laptop's player.
        dev.spooteer.ui.screens.LinkSheetsHost(player, remote, nav)

        // "Pilih sumber audio", opened from any song's ⋮ menu (also inside Now Playing).
        val appContainer = androidx.compose.ui.platform.LocalContext.current.container
        val picking by appContainer.matchPicker.collectAsStateWithLifecycle()
        picking?.let { t -> dev.spooteer.ui.screens.MatchPickerDialog(t) { appContainer.matchPicker.value = null } }
        // "Tambahkan ke playlist", from any song's ⋮ menu.
        val adding by appContainer.playlistPicker.collectAsStateWithLifecycle()
        adding?.let { t -> dev.spooteer.ui.screens.PlaylistPickerDialog(t) { appContainer.playlistPicker.value = null } }
        // New version on GitHub: "Nocturne x.y tersedia" with in-app download and install.
        dev.spooteer.ui.screens.UpdateDialogHost()
        LaunchedEffect(Unit) {
            delay(4000) // after startup work, so the check never slows the first screen
            appContainer.updater.checkIfDue()
        }
    }
    }
}

/**
 * Which tab the visible screen belongs to = the nearest tab root below it in the
 * back stack (a playlist opened from Search keeps "Cari" highlighted).
 */
@Composable
private fun currentTab(nav: NavHostController): Tab {
    val stack by nav.currentBackStack.collectAsStateWithLifecycle()
    val route = stack.lastOrNull { it.destination.route in tabRoutes }?.destination?.route
    return Tab.entries.firstOrNull { it.route == route } ?: Tab.HOME
}

private fun NavHostController.selectTab(tab: Tab, current: Tab) {
    if (tab == current) {
        // Tapping the active tab always returns to its first screen.
        if (!popBackStack(tab.route, inclusive = false)) navigate(tab.route) { launchSingleTop = true }
        return
    }
    navigate(tab.route) {
        popUpTo(Tab.HOME.route) { saveState = true }
        launchSingleTop = true
        // Bug fix: restoring state for Home (the start screen) brought back the page you
        // had just left. Home always opens at its root; other tabs keep their history.
        restoreState = tab != Tab.HOME
    }
}

/** Top of the blue capsule (and of each tab's icon) inside the 70 dp bar. */
private val PillTop = 10.dp

@Composable
private fun BottomBar(nav: NavHostController) {
    val current = currentTab(nav)
    val currentNow by rememberUpdatedState(current)
    val tabs = Tab.entries
    // One blue capsule for the whole bar, at a position measured in tabs (0..3); it simply
    // glides to the open tab (short, no bounce). Drawn, not laid out: one redraw per frame.
    val pos = remember { Animatable(current.ordinal.toFloat()) }
    var tabWidthPx by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(current) {
        pos.animateTo(current.ordinal.toFloat(), tween(200, easing = FastOutSlowInEasing))
    }
    val accent = Sp.Accent
    Row(
        Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(70.dp).clip(RoundedCornerShape(35.dp))
            .background(Sp.Elevated.copy(alpha = 0.97f)).padding(horizontal = 6.dp)
            .onSizeChanged { tabWidthPx = (it.width / tabs.size.toFloat()).coerceAtLeast(1f) }
            .drawBehind {
                val h = 30.dp.toPx()
                val w = 56.dp.toPx()
                val cx = (pos.value + 0.5f) * tabWidthPx
                drawRoundRect(accent, topLeft = Offset(cx - w / 2, PillTop.toPx()), size = Size(w, h), cornerRadius = CornerRadius(h / 2))
            }
            // Swipe on the bar like turning a page: swipe right = the tab on the left,
            // swipe left = the tab on the right, one tab per swipe.
            .pointerInput(Unit) {
                val minDistance = 24.dp.toPx()
                var dx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dx = 0f },
                    onDragEnd = {
                        val step = when {
                            dx > minDistance -> -1
                            dx < -minDistance -> 1
                            else -> 0
                        }
                        tabs.getOrNull(currentNow.ordinal + step)?.takeIf { step != 0 }?.let { nav.selectTab(it, currentNow) }
                    },
                ) { change, amount ->
                    change.consume()
                    dx += amount
                }
            },
        verticalAlignment = Alignment.Top,
    ) {
        tabs.forEach { tab ->
            val selected = tab == current
            val tint by animateColorAsState(if (selected) Sp.OnAccent else Sp.TextMuted, tween(140), label = "tint")
            val labelColor = animateColorAsState(if (selected) Sp.Text else Sp.TextMuted, tween(140), label = "label")
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                ) { nav.selectTab(tab, current) }.padding(top = PillTop),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(width = 56.dp, height = 30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val icon = when (tab) {
                        Tab.HOME -> if (selected) Icons.Filled.Home else Icons.Outlined.Home
                        Tab.SEARCH -> if (selected) Icons.Filled.Search else Icons.Outlined.Search
                        Tab.RECOGNIZE -> if (selected) dev.spooteer.ui.components.WaveIcons.RecognizeFilled else dev.spooteer.ui.components.WaveIcons.Recognize
                        Tab.LIBRARY -> if (selected) dev.spooteer.ui.components.WaveIcons.LibraryFilled else dev.spooteer.ui.components.WaveIcons.Library
                    }
                    Icon(icon, null, tint = tint, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.height(4.dp))
                // Colour is read while drawing, so switching tabs doesn't recompose the text.
                BasicText(
                    tab.shortLabel, maxLines = 1,
                    style = TextStyle(fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                    color = { labelColor.value },
                )
            }
        }
    }
}

// ---- Full player growing out of the mini player -------------------------------------------

private fun lerpFloat(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * Where the full player is drawn when it's [open] (0 = closed, 1 = open), in screen pixels:
 * from the mini player's bounds to the whole screen. Without a mini player on screen it comes
 * up from below the screen, as before.
 */
private fun playerBounds(mini: androidx.compose.ui.geometry.Rect, w: Float, h: Float, open: Float): androidx.compose.ui.geometry.Rect {
    val from = if (mini.width > 0f && mini.height > 0f) mini else androidx.compose.ui.geometry.Rect(0f, h, w, h * 1.1f)
    return androidx.compose.ui.geometry.Rect(
        lerpFloat(from.left, 0f, open), lerpFloat(from.top, 0f, open),
        lerpFloat(from.right, w, open), lerpFloat(from.bottom, h, open),
    )
}

/**
 * A rounded rectangle from [left] to [right], [height] tall, at the top of the layer (the
 * layer itself is moved down to the rectangle's top).
 */
private class PillAt(val left: Float, val right: Float, val height: Float, val corner: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ) = androidx.compose.ui.graphics.Outline.Rounded(
        androidx.compose.ui.geometry.RoundRect(left, 0f, right, height, androidx.compose.ui.geometry.CornerRadius(corner)),
    )

    override fun equals(other: Any?) = other is PillAt && other.left == left && other.right == right && other.height == height && other.corner == corner
    override fun hashCode() = ((left.hashCode() * 31 + right.hashCode()) * 31 + height.hashCode()) * 31 + corner.hashCode()
}
