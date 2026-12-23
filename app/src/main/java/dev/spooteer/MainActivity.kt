package dev.spooteer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.identify.IdentifyService
import dev.spooteer.playback.PlayerController
import dev.spooteer.ui.navigation.SpooteerRoot
import dev.spooteer.ui.theme.SpooteerTheme
import dev.spooteer.ui.theme.ThemeMode
import dev.spooteer.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private lateinit var player: PlayerController

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        player = PlayerController(this).also { it.connect() }
        container.link.attach(player)
        // Nocturne account: keeps playlists and liked songs in sync with Windows. Its saved
        // state is read on a background thread, not while the first screen is drawn.
        container.sync.start()
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (savedInstanceState == null) showAsked(intent)
        setContent {
            val state by container.store.state.collectAsStateWithLifecycle()
            val mode = runCatching { ThemeMode.valueOf(state.settings.themeMode) }.getOrDefault(ThemeMode.SYSTEM)
            val dark = mode.isDark()
            // Language setting (English / Indonesian / phone language): applied live.
            LaunchedEffect(state.settings.language) { container.applyLanguage(state.settings.language) }
            // Status/navigation bar icons: light icons on dark theme, dark icons on light theme.
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            SpooteerTheme(state.settings) { SpooteerRoot(player) }
        }
    }

    /** Opened from the identify icon or its notification: straight to "Kenali musik". */
    private fun showAsked(intent: Intent?) {
        intent?.getStringExtra(IdentifyService.EXTRA_OPEN)?.let { container.pendingTab.value = it }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        showAsked(intent)
    }

    override fun onStart() {
        super.onStart()
        container.link.setForeground(true)
        container.sync.setForeground(true)
    }

    override fun onStop() {
        container.link.setForeground(false)
        container.sync.setForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        // Rotating or switching to the dark theme builds a new screen right away: the laptop stays connected.
        if (!isChangingConfigurations) container.link.detach(player)
        player.release()
        super.onDestroy()
    }
}
