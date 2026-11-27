package dev.spooteer.ui.screens

import android.accounts.AccountManager
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation.NavHostController
import dev.spooteer.container
import dev.spooteer.i18n.tr
import dev.spooteer.ui.theme.Sp
import kotlinx.coroutines.launch

/**
 * Google's login page for YouTube Music. With [email] (picked from the Google
 * accounts already on the phone) the account is filled in, so Google only asks to
 * confirm it (password, or "Yes, it's me" on the phone).
 */
private fun loginUrl(email: String?): String {
    val b = Uri.parse("https://accounts.google.com/ServiceLogin").buildUpon()
        .appendQueryParameter("service", "youtube")
        .appendQueryParameter("continue", "https://music.youtube.com")
    if (!email.isNullOrBlank()) b.appendQueryParameter("Email", email).appendQueryParameter("login_hint", email)
    return b.build().toString()
}

/** Wipes the WebView's own cookies/storage so the session only lives (encrypted) in Nocturne. */
private fun wipeWebView() {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
    WebStorage.getInstance().deleteAllData()
}

/**
 * Android's own account picker ("Choose an account"): lists the Google accounts
 * already signed in on the phone. No permission needed; Nocturne only gets the email you tap.
 */
@Composable
fun rememberGoogleAccountPicker(onPicked: (String?) -> Unit): ManagedActivityResultLauncher<android.content.Intent, ActivityResult> =
    rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        onPicked(if (r.resultCode == Activity.RESULT_OK) r.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME) else null)
    }

fun googleAccountPickerIntent(): android.content.Intent =
    AccountManager.newChooseAccountIntent(null, null, arrayOf("com.google"), null, null, null, null)

/**
 * Echo-style sign-in: Google's own login page in a WebView. Nocturne never sees the
 * password; once Google redirects back to music.youtube.com, Nocturne keeps only the
 * session cookies (encrypted) and clears the WebView.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtmLoginScreen(nav: NavHostController, email: String?) {
    val context = LocalContext.current
    val c = context.container
    var loading by remember { mutableStateOf(true) }
    var done by remember { mutableStateOf(false) }

    // Leaving the screen without finishing also clears whatever the WebView stored.
    DisposableEffect(Unit) { onDispose { if (!done) wipeWebView() } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Batal", "Cancel")) }
            Column {
                Text(tr("Login akun YouTube Music", "Sign in to YouTube Music"), style = MaterialTheme.typography.titleMedium)
                Text(
                    email ?: tr("Halaman login resmi Google • password tidak disimpan Nocturne", "Google's own sign-in page • Nocturne never stores your password"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Sp.Accent)
        Box(Modifier.weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    wipeWebView() // start clean: never reuse an old session
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true // Google's login page requires it
                        settings.domStorageEnabled = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { loading = true }

                            override fun onPageFinished(view: WebView, url: String) {
                                loading = false
                                if (done || !url.startsWith("https://music.youtube.com")) return
                                val raw = CookieManager.getInstance().getCookie("https://music.youtube.com").orEmpty()
                                if (!c.ytmAccount.completeLogin(raw)) return // not signed in yet
                                done = true
                                wipeWebView()
                                c.youtubeMusic.invalidatePersonalCache()
                                c.appScope.launch { c.youtubeMusic.refreshAccount() }
                                Toast.makeText(context, tr("Berhasil masuk ke YouTube Music", "Signed in to YouTube Music"), Toast.LENGTH_SHORT).show()
                                nav.popBackStack()
                            }
                        }
                        loadUrl(loginUrl(email))
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() },
            )
        }
    }
}
