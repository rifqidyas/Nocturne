package dev.spooteer.data.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** One GitHub release that carries an APK. */
data class ReleaseInfo(
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
    val pageUrl: String,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState
    data class Available(val release: ReleaseInfo) : UpdateState
    /** [progress] 0..1, or -1 when the size is unknown. */
    data class Downloading(val release: ReleaseInfo, val progress: Float) : UpdateState
    data class Ready(val release: ReleaseInfo, val file: File) : UpdateState
    data class Failed(val release: ReleaseInfo?, val reason: Reason) : UpdateState

    enum class Reason { NETWORK, INVALID_FILE }
}

/**
 * In-app updates from the project's GitHub Releases: checks the latest release when the
 * app opens (at most every [CHECK_EVERY_MS]), downloads its APK inside the app, then hands
 * it to Android's installer. Android always asks the user to confirm, and only accepts the
 * file when it's signed with the same key as the installed app.
 */
class AppUpdater(
    private val context: Context,
    private val http: OkHttpClient,
    private val currentVersion: String,
    private val repo: String,
) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val dir = File(context.cacheDir, "updates")
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** The update dialog is open (it opens by itself when a check finds a new version). */
    val dialogOpen = MutableStateFlow(false)

    /** Waiting for "Allow from this source" in Android settings, then installs on return. */
    var installAfterPermission = false
        private set

    /** On app start: quiet check, only if the last one is old enough. */
    fun checkIfDue() {
        val last = prefs.getLong(KEY_LAST_CHECK, 0)
        if (System.currentTimeMillis() - last < CHECK_EVERY_MS) return
        check(manual = false)
    }

    /** [manual]: from Settings, so "up to date" and errors are shown too. */
    fun check(manual: Boolean) {
        if (_state.value is UpdateState.Downloading || _state.value is UpdateState.Checking) return
        _state.value = UpdateState.Checking
        job = scope.launch {
            val release = withContext(Dispatchers.IO) { runCatching { fetchLatest() } }
            release.onFailure {
                _state.value = if (manual) UpdateState.Failed(null, UpdateState.Reason.NETWORK) else UpdateState.Idle
                if (manual) dialogOpen.value = true
                return@launch
            }
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            val r = release.getOrNull()
            if (r != null && isNewer(r.version, currentVersion)) {
                _state.value = UpdateState.Available(r)
                dialogOpen.value = true
            } else {
                _state.value = UpdateState.UpToDate
                if (manual) dialogOpen.value = true
                withContext(Dispatchers.IO) { dir.deleteRecursively() } // old downloads are no longer needed
            }
        }
    }

    fun download(release: ReleaseInfo) {
        if (_state.value is UpdateState.Downloading) return
        job = scope.launch {
            _state.value = UpdateState.Downloading(release, 0f)
            val file = withContext(Dispatchers.IO) {
                runCatching { downloadApk(release) { p -> _state.value = UpdateState.Downloading(release, p) } }
            }.getOrNull()
            _state.value = when {
                file == null -> UpdateState.Failed(release, UpdateState.Reason.NETWORK)
                !isValidUpdate(file) -> { file.delete(); UpdateState.Failed(release, UpdateState.Reason.INVALID_FILE) }
                else -> UpdateState.Ready(release, file)
            }
            (_state.value as? UpdateState.Ready)?.let { install(it.file) }
        }
    }

    fun cancelDownload() {
        val s = _state.value as? UpdateState.Downloading ?: return
        job?.cancel()
        _state.value = UpdateState.Available(s.release)
    }

    /** Opens Android's installer (or first the "allow from this source" setting). */
    fun install(file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            installAfterPermission = true
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        installAfterPermission = false
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Back from the permission screen: install if it was granted. */
    fun onResume() {
        if (!installAfterPermission) return
        val ready = _state.value as? UpdateState.Ready ?: return
        if (Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()) install(ready.file)
        else installAfterPermission = false
    }

    private fun fetchLatest(): ReleaseInfo? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Nocturne-Android")
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null // no release yet
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parseRelease(resp.body!!.string())
        }
    }

    private suspend fun downloadApk(release: ReleaseInfo, onProgress: (Float) -> Unit): File {
        dir.mkdirs()
        val target = File(dir, "Nocturne-${release.version}.apk")
        if (target.exists() && release.apkSize > 0 && target.length() == release.apkSize) return target
        val part = File(dir, target.name + ".part")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "Nocturne-Android").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: release.apkSize
            var read = 0L
            var lastStep = -1
            body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive() // "Batal" stops here
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val step = (read * 100 / total).toInt()
                            if (step != lastStep) { lastStep = step; onProgress(step / 100f) }
                        } else onProgress(-1f)
                    }
                }
            }
            if (total > 0 && read != total) error("incomplete download")
        }
        target.delete()
        if (!part.renameTo(target)) error("rename failed")
        return target
    }

    /** Same app and a newer build; Android itself also checks the signature on install. */
    @Suppress("DEPRECATION")
    private fun isValidUpdate(file: File): Boolean {
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0) ?: return false
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        val newCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val oldCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else installed.versionCode.toLong()
        return info.packageName == context.packageName && newCode > oldCode
    }

    companion object {
        const val CHECK_EVERY_MS = 12L * 60 * 60 * 1000
        private const val KEY_LAST_CHECK = "last_check"
        private val json = Json { ignoreUnknownKeys = true }

        /** GitHub "latest release" JSON -> release with its first APK asset (null if it has none). */
        fun parseRelease(body: String): ReleaseInfo? {
            val o = json.parseToJsonElement(body).jsonObject
            val tag = o.str("tag_name") ?: return null
            val apk = o["assets"]?.jsonArray?.map { it.jsonObject }
                ?.firstOrNull { it.str("name")?.endsWith(".apk", ignoreCase = true) == true } ?: return null
            return ReleaseInfo(
                version = tag.removePrefix("v").removePrefix("V"),
                notes = o.str("body").orEmpty(),
                apkUrl = apk.str("browser_download_url") ?: return null,
                apkSize = apk["size"]?.jsonPrimitive?.longOrNull ?: 0,
                pageUrl = o.str("html_url").orEmpty(),
            )
        }

        /** "1.10.0" > "1.9.2"; a pre-release suffix ("1.2.0-beta") counts as the same numbers. */
        fun isNewer(remote: String, current: String): Boolean {
            fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(remote); val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        /** Release notes are Markdown; the dialog shows them as plain text. */
        fun plainNotes(md: String): String = md.lines()
            .map { it.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^>\\s?"), "").replace("**", "").replace("`", "") }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

        private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    }
}
