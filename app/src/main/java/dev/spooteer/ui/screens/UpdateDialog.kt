package dev.spooteer.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.BuildConfig
import dev.spooteer.container
import dev.spooteer.data.update.AppUpdater
import dev.spooteer.data.update.UpdateState
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp

/**
 * "Nocturne x.y tersedia": shown when the app finds a new GitHub release (or after a manual
 * check in Settings). Downloads inside the app with progress, then opens Android's installer.
 */
@Composable
fun UpdateDialogHost() {
    val updater = LocalContext.current.container.updater
    val open by updater.dialogOpen.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    // Back from "Allow from this source": continue the install.
    LifecycleResumeEffect(updater) {
        updater.onResume()
        onPauseOrDispose { }
    }
    if (!open) return
    val close = { updater.dialogOpen.value = false }

    when (val s = state) {
        is UpdateState.Available -> UpdateAlert(
            title = tr("Nocturne ${s.release.version} tersedia", "Nocturne ${s.release.version} is available"),
            notes = s.release.notes,
            onDismiss = close,
            confirm = tr("Update", "Update") to { updater.download(s.release) },
            dismiss = tr("Nanti", "Later") to close,
        )
        is UpdateState.Downloading -> UpdateAlert(
            title = tr("Mengunduh Nocturne ${s.release.version}…", "Downloading Nocturne ${s.release.version}…"),
            notes = null,
            onDismiss = {}, // keep it open while downloading
            confirm = null,
            dismiss = tr("Batal", "Cancel") to { updater.cancelDownload() },
            progress = s.progress,
        )
        is UpdateState.Ready -> UpdateAlert(
            title = tr("Siap dipasang", "Ready to install"),
            message = tr(
                "Ketuk Pasang, lalu Install di layar Android. Playlist, lagu yang disukai, dan unduhanmu tetap aman.",
                "Tap Install, then Install on Android's screen. Your playlists, likes and downloads stay.",
            ),
            notes = null,
            onDismiss = close,
            confirm = tr("Pasang", "Install") to { updater.install(s.file) },
            dismiss = tr("Nanti", "Later") to close,
        )
        is UpdateState.Failed -> UpdateAlert(
            title = tr("Update gagal", "Update failed"),
            message = when (s.reason) {
                UpdateState.Reason.NETWORK -> tr(
                    "Tidak bisa terhubung ke server update. Periksa koneksi internet, lalu coba lagi.",
                    "Couldn't reach the update server. Check your connection and try again.",
                )
                UpdateState.Reason.INVALID_FILE -> tr(
                    "File update tidak cocok dengan aplikasi ini, jadi tidak dipasang.",
                    "The update file doesn't match this app, so it wasn't installed.",
                )
            },
            notes = null,
            onDismiss = close,
            confirm = s.release?.let { r -> tr("Coba lagi", "Try again") to { updater.download(r) } },
            dismiss = tr("Tutup", "Close") to close,
        )
        UpdateState.UpToDate -> UpdateAlert(
            title = tr("Sudah versi terbaru", "You're up to date"),
            message = tr("Nocturne ${BuildConfig.VERSION_NAME} adalah versi terbaru.", "Nocturne ${BuildConfig.VERSION_NAME} is the latest version."),
            notes = null,
            onDismiss = close,
            confirm = tr("OK", "OK") to close,
            dismiss = null,
        )
        UpdateState.Checking, UpdateState.Idle -> Unit
    }
}

@Composable
private fun UpdateAlert(
    title: String,
    notes: String?,
    onDismiss: () -> Unit,
    confirm: Pair<String, () -> Unit>?,
    dismiss: Pair<String, () -> Unit>?,
    message: String? = null,
    progress: Float? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Sp.CardHigh,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                message?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim) }
                if (!notes.isNullOrBlank()) {
                    val plain = remember(notes) { AppUpdater.plainNotes(notes) }
                    Text(
                        plain, style = MaterialTheme.typography.bodyMedium, color = Sp.TextDim,
                        modifier = Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                    )
                }
                if (progress != null) {
                    Spacer(Modifier.height(8.dp))
                    if (progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { progress }, color = Sp.Accent, trackColor = Sp.Card,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(color = Sp.Accent, trackColor = Sp.Card, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            confirm?.let { (label, action) ->
                Button(
                    onClick = action,
                    colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                ) { Text(label) }
            }
        },
        dismissButton = { dismiss?.let { (label, action) -> TextButton(onClick = action) { Text(label, color = Sp.TextDim) } } },
    )
}
