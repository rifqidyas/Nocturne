package dev.spooteer.ui.screens

import android.content.Context
import android.content.Intent
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.spooteer.playback.PlayerController

// Android-only pieces of shared screens. The Windows version has its own copy of this file.

/** The video track is only decoded while this surface is on screen. */
@Composable
fun VideoSurface(player: PlayerController) {
    val context = LocalContext.current
    val view = remember { SurfaceView(context) }
    DisposableEffect(view) {
        player.attachVideo(view)
        onDispose { player.detachVideo(view) }
    }
    AndroidView(
        factory = { view },
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color.Black),
    )
}

/**
 * While full-screen lyrics are open: the screen stays on and, with [hideStatusBar], the
 * clock and battery hide (a swipe from the top shows them for a moment).
 */
@Composable
fun LyricsScreenMode(hideStatusBar: Boolean) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(hideStatusBar) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        if (hideStatusBar && controller != null) {
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        }
        onDispose { controller?.show(androidx.core.view.WindowInsetsCompat.Type.statusBars()) }
    }
}

/** Marks a text field. Nothing to do on Android (on Windows, Space then types instead of play/pause). */
fun Modifier.textEntry(): Modifier = this

/** "Bagikan kode": Android's share sheet. */
fun shareText(context: Context, text: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}

/** "Bagikan log": as a text file through Android's share sheet. */
fun shareLog(context: Context, book: dev.spooteer.data.log.LogBook) {
    val about = "Nocturne ${dev.spooteer.BuildConfig.VERSION_NAME}, Android ${android.os.Build.VERSION.RELEASE}, ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
    runCatching {
        val file = context.cacheDir.resolve("shared-log").apply { mkdirs() }.resolve("nocturne-log.txt").apply { writeText(book.asText(about)) }
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri("nocturne-log.txt", uri)
        context.startActivity(Intent.createChooser(send, null))
    }.onFailure { android.widget.Toast.makeText(context, dev.spooteer.i18n.tr("Log tidak bisa dibagikan", "Couldn't share the log"), android.widget.Toast.LENGTH_SHORT).show() }
}
