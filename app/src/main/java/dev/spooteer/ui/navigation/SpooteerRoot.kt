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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.mutableIntStateOf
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
        // Tabs slide in from the side you swiped (or tapped) toward.
        val dir = tabDirection()
        fadeIn(tween(220, delayMillis = 40, easing = LinearOutSlowInEasing)) +
            slideInHorizontally(tween(IN_MS, easing = Emphasized)) { it * dir / 5 }
    } else fadeIn(tween(220, delayMillis = 50, easing = LinearOutSlowInEasing)) +
        slideInHorizontally(tween(IN_MS, easing = Emphasized)) { it / 10 }
}
private val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
    if (isTabSwitch()) {
        val dir = tabDirection()
        fadeOut(tween(OUT_MS, easing = FastOutLinearInEasing)) +
            slideOutHorizontally(tween(220, easing = EmphasizedAccelerate)) { -it * dir / 6 }
    } else fadeOut(tween(OUT_MS, easing = FastOutLinearInEasing))
}

/**
 * Swipe left/right anywhere on a tab's main screen to go to the next/previous tab.
 * Watches touches last (after the screen): if a row, pager, slider or list used the swipe,
 * nothing happens, so carousels and scrolling keep working as before.
 */
private fun Modifier.tabSwipe(enabled: () -> Boolean, onSwipe: (Int) -> Unit): Modifier = pointerInput(Unit) {
    val minDistance = 72.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
        if (!enabled()) return@awaitEachGesture
        val velocity = VelocityTracker()
        velocity.addPosition(down.uptimeMillis, down.position)
        var dx = 0f
        var dy = 0f
        var usedByChild = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Final)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.isConsumed) usedByChild = true
            if (!change.pressed) break
            dx += change.position.x - change.previousPosition.x
            dy += change.position.y - change.previousPosition.y
            velocity.addPosition(change.uptimeMillis, change.position)
            if (event.changes.size > 1) usedByChild = true // pinch etc.
        }
        if (usedByChild) return@awaitEachGesture
        val vx = velocity.calculateVelocity().x
        val horizontal = kotlin.math.abs(dx) > kotlin.math.abs(dy) * 2f
        if (horizontal && (kotlin.math.abs(dx) > minDistance || (kotlin.math.abs(vx) > 1200f && kotlin.math.abs(dx) > minDistance / 3))) {
            onSwipe(if (dx < 0) 1 else -1)
        }
    }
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
    val musicAlphaState = animateFloatAsState(if (music) (if (dark) 0.45f else 0.32f) else 0f, tween(600), label = "musicGlow")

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
            modifier = Modifier.fillMaxSize().then(underSheet).tabSwipe(
                enabled = { !nowPlayingOpen && nav.currentDestination?.route in tabRoutes },
            ) { dir ->
                val current = Tab.entries.firstOrNull { it.route == nav.currentDestination?.route } ?: return@tabSwipe
                Tab.entries.getOrNull(current.ordinal + dir)?.let { nav.selectTab(it, current) }
            },
            enterTransition = enter, exitTransition = exit, popEnterTransition = popEnter, popExitTransition = popExit,
        ) {
            composable(Tab.HOME.route) { HomeScreen(player, nav) }
            composable(Tab.SEARCH.route) { SearchScreen(player, nav) }
            composable(Tab.RECOGNIZE.route) { dev.spooteer.ui.screens.RecognizeScreen(player, nav) }
            composable(Tab.LIBRARY.route) { LibraryScreen(nav) }
            composable("history") { dev.spooteer.ui.screens.HistoryScreen(player, nav) }
            composable("together") { dev.spooteer.ui.screens.ListenTogetherScreen(player, nav) }
            composable("settings") { SettingsScreen(nav) }
            composable("import") { ImportScreen(nav) }
            composable(
                "ytm-login?email={email}",
                arguments = listOf(navArgument("email") { type = NavType.StringType; defaultValue = "" }),
            ) { entry ->
                dev.spooteer.ui.screens.YtmLoginScreen(nav, entry.arguments?.getString("email")?.takeIf { it.isNotBlank() })
            }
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
                ui.track != null,
                enter = slideInVertically(spring(dampingRatio = 0.85f, stiffness = 380f)) { it } + fadeIn(tween(220)),
                exit = slideOutVertically(tween(200, easing = FastOutLinearInEasing)) { it / 2 } + fadeOut(tween(160)),
            ) {
                ForceDarkColors {
                    MiniPlayer(
                        ui, player, onOpen = { setOpen(true) },
                        // Swipe up on the mini player to open the full player (no handle needed).
                        modifier = Modifier.draggable(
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
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        // Hidden = fully below the screen (drawn nowhere, not touchable).
                        translationY = sheet.value * heightPx
                        // Rounded top edge while it's partly pulled, like a sheet.
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
                        clip = sheet.value > 0f
                    }
                    // Hidden (pre-built) player: kept ready but not drawn at all, so it costs the GPU nothing.
                    .drawWithContent { if (sheet.value < 1f) drawContent() }
                    // Open player: taps on its empty areas must not reach the screen underneath.
                    .then(if (sheetVisible) Modifier.pointerInput(Unit) { detectTapGestures { } } else Modifier)
                    .then(if (sheetVisible) Modifier else Modifier.clearAndSetSemantics { }),
            ) {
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

@Composable
private fun BottomBar(nav: NavHostController) {
    val current = currentTab(nav)
    // Floating dark pill; each tab = icon with its name underneath. The active icon sits in an
    // accent capsule that grows in sideways (drawn, so it never re-lays out the bar).
    Row(
        Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(70.dp).clip(RoundedCornerShape(35.dp))
            .background(Sp.Elevated.copy(alpha = 0.97f)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tab.entries.forEach { tab ->
            val selected = tab == current
            // Colours fade; the capsule grows in with a soft spring. All read while drawing (no relayout).
            val pill = animateColorAsState(if (selected) Sp.Accent else Color.Transparent, tween(260, easing = LinearOutSlowInEasing), label = "pill")
            val tint by animateColorAsState(if (selected) Sp.OnAccent else Sp.TextMuted, tween(260, easing = LinearOutSlowInEasing), label = "tint")
            val labelColor = animateColorAsState(if (selected) Sp.Text else Sp.TextMuted, tween(260, easing = LinearOutSlowInEasing), label = "label")
            val grow = animateFloatAsState(if (selected) 1f else 0.45f, spring(dampingRatio = 0.7f, stiffness = 520f), label = "grow")
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                ) { nav.selectTab(tab, current) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier.size(width = 56.dp, height = 30.dp).drawBehind {
                        val w = size.width * grow.value
                        drawRoundRect(
                            pill.value, topLeft = Offset((size.width - w) / 2, 0f), size = Size(w, size.height),
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                    },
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
                    style = TextStyle(fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
                    color = { labelColor.value },
                )
            }
        }
    }
}
