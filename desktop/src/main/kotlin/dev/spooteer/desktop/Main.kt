package dev.spooteer.desktop

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dev.spooteer.AppContainer
import dev.spooteer.DesktopApp
import dev.spooteer.playback.AudioEngine
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.desktop.LocalWindowChrome
import dev.spooteer.ui.desktop.inInter
import dev.spooteer.ui.desktop.WindowChrome
import dev.spooteer.ui.navigation.DesktopNav
import dev.spooteer.ui.navigation.DesktopRoot
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import dev.spooteer.ui.theme.isDark
import dev.spooteer.ui.theme.mode
import dev.spooteer.ui.theme.paletteId
import dev.spooteer.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toOkioPath
import java.awt.Dimension
import kotlin.system.exitProcess

fun main() {
    // One Nocturne at a time: a second copy would write the same data files.
    val lock = runCatching {
        java.io.RandomAccessFile(java.io.File(AppDirs.files, ".lock"), "rw").channel.tryLock()
    }.getOrNull()
    if (lock == null) {
        javax.swing.JOptionPane.showMessageDialog(null, "Nocturne sudah terbuka.\nNocturne is already open.", "Nocturne", javax.swing.JOptionPane.INFORMATION_MESSAGE)
        exitProcess(0)
    }
    val log = dev.spooteer.data.log.AppLog
    log.open(AppDirs.files.resolve("log"))
    log.catchCrashes { tr("Nocturne tertutup karena error", "Nocturne closed because of an error") }
    AudioEngine.startRuntime()
    val context = Context(AppDirs.files, AppDirs.cache)
    val container = AppContainer(context)
    DesktopApp.container = container

    // One shared image loader: covers come through the app's HTTP client, 250 MB on disk.
    SingletonImageLoader.setSafe { platform ->
        ImageLoader.Builder(platform)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { container.http })) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(platform, 0.2).build() }
            .diskCache { DiskCache.Builder().directory(AppDirs.cache.resolve("images").toOkioPath()).maxSizeBytes(250L * 1024 * 1024).build() }
            .crossfade(200)
            .build()
    }

    // Warm up while the window opens: saved data, language, the YouTube extractor.
    Thread({
        runCatching {
            dev.spooteer.i18n.Lang.apply(container.store.state.value.settings.language)
            container.youtubeMusic
            container.audio
        }
        log.info(dev.spooteer.data.log.LogArea.APP, tr("Nocturne dibuka, versi ", "Nocturne opened, version ") + dev.spooteer.BuildConfig.VERSION_NAME)
        runCatching { dev.spooteer.data.log.LogWatch.start(container, CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
        runCatching { container.downloads.recheckSpotifyDownloads() }
        // Nocturne account: playlists and liked songs stay in sync with the phone while open.
        runCatching { container.sync.start(); container.sync.setForeground(true) }
    }, "Nocturne-warmup").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }.start()

    val icon = Thread.currentThread().contextClassLoader.getResourceAsStream("nocturne.png")?.use { BitmapPainter(loadImageBitmap(it)) }

    application {
        val player = remember { PlayerController(context).also { container.link.attach(it) } }
        val keys = remember { PlayerKeys(player) }
        val desktopNav = remember { DesktopNav() }
        val windowState = rememberWindowState(size = DpSize(1360.dp, 860.dp), position = WindowPosition.Aligned(androidx.compose.ui.Alignment.Center))
        val mini by desktopNav.miniPlayer
        var pinned by remember { mutableStateOf(true) }
        // "Perkecil": the even smaller mini player, remembered for next time.
        val miniPrefs = remember { dev.spooteer.data.local.PropertiesFile(java.io.File(context.filesDir, "mini_player.properties")) }
        var miniSmall by remember { mutableStateOf(miniPrefs.get("small") == "true") }
        // Mini player: a small window instead of the main one (the main window keeps its place).
        if (mini) {
            val miniState = rememberWindowState(
                size = if (miniSmall) dev.spooteer.ui.desktop.MiniPlayerSize.Small else dev.spooteer.ui.desktop.MiniPlayerSize.Normal,
                position = WindowPosition.Aligned(androidx.compose.ui.Alignment.BottomEnd),
            )
            fun toggleSize() {
                miniSmall = !miniSmall
                miniPrefs.put("small", miniSmall.toString())
                val old = miniState.size
                val new = if (miniSmall) dev.spooteer.ui.desktop.MiniPlayerSize.Small else dev.spooteer.ui.desktop.MiniPlayerSize.Normal
                // Keep the window's bottom-right corner where it is (it sits in the screen's corner).
                (miniState.position as? WindowPosition.Absolute)?.let { p ->
                    miniState.position = WindowPosition.Absolute(p.x + old.width - new.width, p.y + old.height - new.height)
                }
                miniState.size = new
            }
        Window(
            onCloseRequest = { desktopNav.miniPlayer.value = false },
            state = miniState,
            title = "Nocturne",
            icon = icon,
            resizable = false,
            alwaysOnTop = pinned,
            onPreviewKeyEvent = { e ->
                if (keys.onKey(e)) return@Window true
                if (e.key != Key.Spacebar) return@Window false
                if (e.type == KeyEventType.KeyDown) player.togglePlay()
                true
            },
        ) {
            LaunchedEffect(Unit) { TitleBar.apply(window, true, 0x0F1E33, 0xC4D2E0) }
            CompositionLocalProvider(LocalContext provides context) {
                val state by container.store.state.collectAsState()
                SpooteerTheme(if (state.settings.mode == ThemeMode.MONO) ThemeMode.MONO else ThemeMode.DARK, state.settings.paletteId) {
                    androidx.compose.material3.MaterialTheme(typography = androidx.compose.material3.MaterialTheme.typography.inInter()) {
                        dev.spooteer.ui.desktop.MiniPlayer(
                            player, pinned, onPin = { pinned = !pinned }, onExpand = { desktopNav.miniPlayer.value = false },
                            small = miniSmall, onToggleSize = ::toggleSize,
                        )
                    }
                }
            }
        }
        }
        Window(
            visible = !mini,
            onCloseRequest = {
                container.together.closing()
                container.link.detach(player)
                player.release()
                runCatching { javafx.application.Platform.exit() }
                exitApplication()
                exitProcess(0)
            },
            state = windowState,
            title = "Nocturne",
            icon = icon,
            // Space plays/pauses everywhere except while typing. Handled before the focused
            // element sees it, otherwise it would "press" the last clicked button again.
            onPreviewKeyEvent = { e ->
                if (keys.onKey(e)) return@Window true
                if (e.key != Key.Spacebar || dev.spooteer.ui.screens.Typing.active) return@Window false
                if (e.type == KeyEventType.KeyDown) player.togglePlay()
                true
            },
            onKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                if (e.isCtrlPressed && e.key == Key.K) { desktopNav.focusSearch?.invoke(); return@Window true }
                when (e.key) {
                    Key.Escape -> { desktopNav.back(); true }
                    Key.MediaPlayPause -> { player.togglePlay(); true }
                    Key.MediaNext -> { player.next(); true }
                    Key.MediaPrevious -> { player.previous(); true }
                    else -> false
                }
            },
        ) {
            LaunchedEffect(Unit) { window.minimumSize = Dimension(1100, 700) }
            CompositionLocalProvider(LocalContext provides context) {
                val state by container.store.state.collectAsState()
                val mode = runCatching { ThemeMode.valueOf(state.settings.themeMode) }.getOrDefault(ThemeMode.SYSTEM)
                LaunchedEffect(state.settings.language) { container.applyLanguage(state.settings.language) }
                // The navigation bar is the title bar (Windows keeps its own buttons on the right).
                // Without the JetBrains Runtime: the normal title bar in the app's colours.
                val dark = mode.isDark()
                val appBar = remember { AppTitleBar.create() }
                var buttonsWidth by remember { mutableStateOf(0f) }
                LaunchedEffect(dark, mini) {
                    if (appBar != null) buttonsWidth = AppTitleBar.attach(window, appBar, dark)
                    else if (dark) TitleBar.apply(window, true, 0x040508, 0xC4D2E0) else TitleBar.apply(window, false, 0xE2EBF4, 0x0D1B2E)
                }
                CompositionLocalProvider(LocalWindowChrome provides WindowChrome(appBar, buttonsWidth.dp)) {
                    SpooteerTheme(state.settings) {
                        // All text in Inter on Windows.
                        androidx.compose.material3.MaterialTheme(typography = androidx.compose.material3.MaterialTheme.typography.inInter()) {
                            DesktopRoot(player, desktopNav)
                        }
                    }
                }
            }
        }
    }
}
