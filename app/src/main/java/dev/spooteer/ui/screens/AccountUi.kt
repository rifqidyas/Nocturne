package dev.spooteer.ui.screens

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import dev.spooteer.ui.components.PhotoEditor
import dev.spooteer.ui.components.PhotoDrawing
import dev.spooteer.data.account.PhotoSource
import dev.spooteer.data.account.PhotoCrop
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.spooteer.container
import dev.spooteer.data.account.AccountException
import dev.spooteer.data.account.AccountState
import dev.spooteer.data.account.GoogleSignIn
import dev.spooteer.data.account.LibrarySync
import dev.spooteer.data.account.NocturneAccount
import dev.spooteer.data.account.SyncStatus
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Akun Nocturne" in Settings (phone and Windows): sign in to keep your playlists and liked
 * songs the same on every device.
 */
@Composable
fun NocturneAccountCard(
    modifier: Modifier = Modifier,
    account: NocturneAccount = LocalContext.current.container.account,
    sync: LibrarySync = LocalContext.current.container.sync,
) {
    val state by account.state.collectAsStateWithLifecycle()
    val status by sync.status.collectAsStateWithLifecycle()
    val photo by sync.photo.collectAsStateWithLifecycle()
    var showLogin by remember { mutableStateOf(false) }
    var editProfile by remember { mutableStateOf(false) }
    var confirmSignOut by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // "2 menit lalu" stays current.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }

    val user = state as? AccountState.SignedIn
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Sp.Card).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfileAvatar(if (user != null) photo else null, user?.photoUrl, user?.name, 48.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    user?.name ?: tr("Akun Nocturne", "Nocturne account"),
                    style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    when {
                        state == AccountState.Unavailable -> tr("Belum tersedia di versi ini", "Not available in this build")
                        user == null -> tr("Sinkronkan playlist dan lagu disukai antara HP dan Windows, dan simpan pengaturanmu", "Sync playlists and liked songs between phone and Windows, and keep your settings")
                        else -> user.email.orEmpty()
                    },
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (user != null) Text(
                    statusText(status, now), style = MaterialTheme.typography.bodySmall,
                    color = if (status is SyncStatus.Failed) MaterialTheme.colorScheme.error else Sp.TextMuted,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (user != null) {
                Spacer(Modifier.width(10.dp))
                OutlinedButton(onClick = { editProfile = true }, shape = CircleShape) { Text(tr("Edit profil", "Edit profile"), color = Sp.Text) }
            }
            if (state == AccountState.SignedOut) {
                Spacer(Modifier.width(10.dp))
                Button(
                    onClick = { showLogin = true }, shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                ) { Text(tr("Masuk", "Sign in")) }
            }
        }
        if (user != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { sync.syncNow() }, enabled = status != SyncStatus.Syncing) { Text(tr("Sinkronkan sekarang", "Sync now"), color = Sp.Accent) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { confirmSignOut = true }) { Text(tr("Keluar", "Sign out"), color = Sp.Text) }
            TextButton(onClick = { confirmDelete = true }) { Text(tr("Hapus akun", "Delete account"), color = MaterialTheme.colorScheme.error) }
        }
    }

    if (showLogin) LoginDialog(account, onDone = { showLogin = false })
    if (editProfile && user != null) EditProfileDialog(user, photo, sync, onDone = { editProfile = false })

    if (confirmSignOut) {
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(tr("Keluar dari akun?", "Sign out?")) },
            text = { Text(tr(
                "Playlist, lagu disukai, dan pengaturan tetap tersimpan di perangkat ini, tapi tidak tersinkron lagi sampai Anda masuk kembali.",
                "Your playlists, liked songs and settings stay on this device, but stop syncing until you sign in again.",
            )) },
            confirmButton = { TextButton(onClick = { confirmSignOut = false; scope.launch { account.signOut() } }) { Text(tr("Keluar", "Sign out")) } },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text(tr("Batal", "Cancel")) } },
            containerColor = Sp.CardHigh,
        )
    }

    if (confirmDelete) DeleteAccountDialog(account, sync, onDone = { confirmDelete = false })
}

private fun statusText(status: SyncStatus, now: Long): String = when (status) {
    SyncStatus.Off -> tr("Sinkronisasi belum berjalan", "Sync hasn't started")
    SyncStatus.Syncing -> tr("Menyinkronkan…", "Syncing…")
    SyncStatus.Offline -> tr("Offline · perubahan dikirim saat tersambung", "Offline · changes are sent when you're back online")
    is SyncStatus.Failed -> status.message
    is SyncStatus.Synced -> {
        val mins = ((now - status.at) / 60_000).coerceAtLeast(0)
        when {
            mins < 1 -> tr("Tersinkron · baru saja", "Synced · just now")
            mins < 60 -> tr("Tersinkron · $mins menit lalu", "Synced · $mins min ago")
            mins < 24 * 60 -> tr("Tersinkron · ${mins / 60} jam lalu", "Synced · ${mins / 60} h ago")
            else -> tr("Tersinkron · ${mins / (24 * 60)} hari lalu", "Synced · ${mins / (24 * 60)} days ago")
        }
    }
}

@Composable
private fun LoginDialog(account: NocturneAccount, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var signUp by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun attempt(block: suspend () -> Boolean) {
        if (busy) return
        busy = true; error = null; info = null
        job = scope.launch {
            try {
                if (block()) onDone()
            } catch (e: AccountException) {
                error = e.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                error = tr("Gagal: ${e.message ?: e::class.simpleName}", "Failed: ${e.message ?: e::class.simpleName}")
            } finally {
                busy = false
            }
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sp.Accent, cursorColor = Sp.Accent, focusedLabelColor = Sp.Accent)
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(if (signUp) tr("Buat akun Nocturne", "Create a Nocturne account") else tr("Masuk ke Nocturne", "Sign in to Nocturne")) },
        text = {
            Column {
                if (signUp) {
                    val nameProblem = if (name.isBlank()) null else dev.spooteer.data.account.NameRules.problem(name)
                    OutlinedTextField(
                        name, { if (it.length <= NocturneAccount.NAME_MAX + 5 || it.length < name.length) name = it; error = null }, singleLine = true, enabled = !busy,
                        label = { Text(tr("Nama pengguna", "Name")) },
                        isError = nameProblem != null,
                        supportingText = { Text(nameProblem ?: tr("2–30 karakter: huruf, angka, spasi, . _ - '", "2–30 characters: letters, numbers, spaces, . _ - '")) },
                        colors = fieldColors, modifier = Modifier.fillMaxWidth().textEntry(),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                OutlinedTextField(
                    email, { email = it; error = null }, singleLine = true, enabled = !busy,
                    label = { Text("Email") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    colors = fieldColors, modifier = Modifier.fillMaxWidth().textEntry(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    password, { password = it; error = null }, singleLine = true, enabled = !busy,
                    label = { Text("Password") },
                    supportingText = if (signUp) ({ Text(tr("Minimal 6 karakter", "At least 6 characters")) }) else null,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                if (showPassword) tr("Sembunyikan password", "Hide password") else tr("Tampilkan password", "Show password"),
                            )
                        }
                    },
                    colors = fieldColors, modifier = Modifier.fillMaxWidth().textEntry(),
                )
                if (!signUp) TextButton(
                    onClick = {
                        if (email.isBlank()) { error = tr("Isi email dulu, lalu tekan Lupa password", "Enter your email first, then tap Forgot password"); return@TextButton }
                        attempt {
                            account.sendPasswordReset(email)
                            info = tr("Link untuk mengganti password sudah dikirim ke $email", "A link to reset your password was sent to $email")
                            false
                        }
                    },
                    enabled = !busy, modifier = Modifier.align(Alignment.End),
                ) { Text(tr("Lupa password?", "Forgot password?"), color = Sp.Accent) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
                info?.let { Text(it, color = Sp.Accent, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp)) }
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        attempt {
                            if (signUp) account.signUp(email, password, name) else account.signIn(email, password)
                            true
                        }
                    },
                    enabled = !busy && email.isNotBlank() && password.isNotEmpty() &&
                        (!signUp || (name.isNotBlank() && dev.spooteer.data.account.NameRules.problem(name) == null)),
                    shape = CircleShape, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Sp.OnAccent, strokeWidth = 2.dp)
                    else Text(if (signUp) tr("Daftar", "Sign up") else tr("Masuk", "Sign in"))
                }
                if (GoogleSignIn.available) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            attempt {
                                val token = GoogleSignIn.idToken(context) ?: return@attempt false
                                account.signInWithGoogle(token)
                                true
                            }
                        },
                        enabled = !busy, shape = CircleShape, modifier = Modifier.fillMaxWidth(),
                    ) { Text(tr("Lanjutkan dengan Google", "Continue with Google"), color = Sp.Text) }
                }
                TextButton(onClick = { signUp = !signUp; error = null; info = null }, enabled = !busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(
                        if (signUp) tr("Sudah punya akun? Masuk", "Have an account? Sign in") else tr("Belum punya akun? Daftar", "No account yet? Sign up"),
                        color = Sp.Accent,
                    )
                }
                Text(
                    tr(
                        "Playlist, lagu disukai, dan riwayat putar di perangkat ini digabung ke akun Anda. Tema, warna, dan pengaturan lainnya ikut disimpan, terpisah untuk HP dan Windows. Nama dan versi Nocturne perangkat ini juga dicatat, begitu pula jumlah lagu dan waktu mendengarkan per hari. Pengelola Nocturne bisa melihat data ini.",
                        "Playlists, liked songs and play history on this device are merged into your account. Theme, colours and other settings are kept too, separately for phone and Windows. This device's name and Nocturne version are noted too, and so are the number of songs and the listening time per day. Nocturne's maintainer can see this data.",
                    ),
                    style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted,
                )
            }
        },
        confirmButton = {},
        // Also while signing in (Google on Windows waits for the browser): stops waiting.
        dismissButton = { TextButton(onClick = { job?.cancel(); onDone() }) { Text(if (busy) tr("Batal", "Cancel") else tr("Tutup", "Close")) } },
        containerColor = Sp.CardHigh,
    )
}

@Composable
private fun DeleteAccountDialog(account: NocturneAccount, sync: LibrarySync, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(tr("Hapus akun Nocturne?", "Delete your Nocturne account?")) },
        text = {
            Column {
                Text(tr(
                    "Akun dan semua playlist, lagu disukai, serta pengaturan yang tersimpan di akun akan dihapus permanen dan tidak bisa dikembalikan. " +
                        "Playlist dan pengaturan di perangkat ini tidak ikut terhapus.",
                    "The account and all playlists, liked songs and settings stored in it are deleted permanently and can't be restored. " +
                        "Playlists and settings on this device stay.",
                ))
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            account.requireRecentSignIn()
                            sync.deleteRemote()
                            account.deleteAccount()
                            onDone()
                        } catch (e: Exception) {
                            error = e.message ?: tr("Gagal menghapus akun", "Couldn't delete the account")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else Text(tr("Hapus permanen", "Delete permanently"), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

/** Your photo (from Nocturne, else from Google), else your initial, else the cloud icon. */
@Composable
fun ProfileAvatar(photo: ByteArray?, photoUrl: String?, name: String?, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Brush.linearGradient(listOf(Sp.tile(0xFF1E4E8C), Sp.tile(0xFF2F86D0)))),
        contentAlignment = Alignment.Center,
    ) {
        when {
            photo != null -> coil3.compose.AsyncImage(photo, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            photoUrl != null -> coil3.compose.AsyncImage(photoUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            !name.isNullOrBlank() -> Text(
                name.trim().take(1).uppercase(), color = Color.White,
                style = if (size >= 64.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
            )
            else -> Icon(Icons.Default.CloudSync, null, tint = Color.White)
        }
    }
}

/** Your name and photo, the same on all your devices. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun EditProfileDialog(user: AccountState.SignedIn, photo: ByteArray?, sync: LibrarySync, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(user.name.orEmpty()) }
    // The name was really edited (not only spaces): only then the rules apply and it's saved. A name
    // from Google, or one set before the rules, stays as it is when you only change the photo.
    fun nameChanged() = name != user.name.orEmpty() && dev.spooteer.data.account.NameRules.clean(name) != user.name.orEmpty()
    // null = unchanged; Removed = remove it; else the new photo.
    var newPhoto by remember { mutableStateOf<PhotoChange?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // The picture being adjusted, and how it starts.
    var editing by remember { mutableStateOf<Pair<ImageBitmap, PhotoCrop>?>(null) }
    val pick = rememberProfilePhotoPicker(onPicked = { editing = it to PhotoCrop(); error = null }, onError = { error = it })
    val shown = when (val c = newPhoto) { null -> photo; else -> c.jpeg }
    val source = remember(shown) { newPhoto?.source ?: shown?.let(sync::photoSource) }
    val fieldColors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Sp.Accent, cursorColor = Sp.Accent, focusedLabelColor = Sp.Accent)

    editing?.let { (image, start) ->
        PhotoEditor(image, start, onDismiss = { editing = null }) { crop, fill ->
            editing = null
            busy = true
            scope.launch {
                val made = withContext(Dispatchers.Default) {
                    runCatching {
                        PhotoChange(
                            ProfilePhoto.encode(PhotoDrawing.render(image, crop, fill, ProfilePhoto.SIZE)),
                            PhotoSource(ProfilePhoto.encode(image, maxBytes = 1024 * 1024), crop),
                        )
                    }.getOrNull()
                }
                if (made != null) newPhoto = made else error = tr("Foto ini tidak bisa dipakai", "Couldn't use this photo")
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDone() },
        title = { Text(tr("Edit profil", "Edit profile")) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                ProfileAvatar(shown, if (newPhoto == null) user.photoUrl else null, name, 96.dp)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
                    TextButton(onClick = pick, enabled = !busy) { Text(if (shown == null) tr("Pilih foto", "Choose photo") else tr("Ganti foto", "Change photo"), color = Sp.Accent) }
                    if (source != null) TextButton(enabled = !busy, onClick = {
                        scope.launch {
                            val image = withContext(Dispatchers.IO) { ProfilePhoto.decode(source.jpeg) }
                            if (image != null) editing = image to source.crop
                        }
                    }) { Text(tr("Atur foto", "Adjust photo"), color = Sp.Accent) }
                    if (shown != null) TextButton(onClick = { newPhoto = PhotoChange(null) }, enabled = !busy) {
                        Text(tr("Hapus foto", "Remove photo"), color = MaterialTheme.colorScheme.error)
                    }
                }
                Spacer(Modifier.height(8.dp))
                // Only a changed name is checked: a name from Google or from before these rules stays as it is.
                val changed = nameChanged()
                val nameProblem = if (changed && name.isNotBlank()) dev.spooteer.data.account.NameRules.problem(name) else null
                OutlinedTextField(
                    name, { if (it.length <= NocturneAccount.NAME_MAX + 5 || it.length < name.length) name = it; error = null }, singleLine = true, enabled = !busy,
                    label = { Text(tr("Nama pengguna", "Name")) },
                    isError = nameProblem != null,
                    supportingText = if (changed) ({ Text(nameProblem ?: tr("2–30 karakter: huruf, angka, spasi, . _ - '", "2–30 characters: letters, numbers, spaces, . _ - '")) }) else null,
                    colors = fieldColors, modifier = Modifier.fillMaxWidth().textEntry(),
                )
                Text(
                    user.email.orEmpty(), style = MaterialTheme.typography.bodySmall, color = Sp.TextMuted,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        try {
                            if (nameChanged()) sync.setName(name)
                            newPhoto?.let { sync.setPhoto(it.jpeg, it.source) }
                            onDone()
                        } catch (e: AccountException) {
                            error = e.message
                        } catch (e: dev.spooteer.data.account.DatabaseException) {
                            // The server answered but refused (not a connection problem).
                            error = tr("Server menolak perubahan ini. Coba lagi sebentar lagi.", "The server refused this change. Try again in a moment.")
                        } catch (e: java.io.IOException) {
                            error = tr("Tidak ada koneksi internet. Coba lagi.", "No internet connection. Try again.")
                        } catch (e: Exception) {
                            error = tr("Gagal menyimpan: ${e.message ?: e::class.simpleName}", "Couldn't save: ${e.message ?: e::class.simpleName}")
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && name.isNotBlank() &&
                    (!nameChanged() || dev.spooteer.data.account.NameRules.problem(name) == null),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Sp.Accent, contentColor = Sp.OnAccent),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Sp.OnAccent, strokeWidth = 2.dp)
                else Text(tr("Simpan", "Save"))
            }
        },
        dismissButton = { TextButton(onClick = onDone, enabled = !busy) { Text(tr("Batal", "Cancel")) } },
        containerColor = Sp.CardHigh,
    )
}

/** A chosen photo ([jpeg]) and what it was cut from, or removing it (null). */
private class PhotoChange(val jpeg: ByteArray?, val source: PhotoSource? = null)
