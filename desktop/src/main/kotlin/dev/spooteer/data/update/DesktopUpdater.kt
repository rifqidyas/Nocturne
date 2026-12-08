package dev.spooteer.data.update

import android.content.Context
import dev.spooteer.data.local.PropertiesFile
import dev.spooteer.data.local.replaceFile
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
import kotlin.coroutines.coroutineContext

/** One GitHub release that carries a Windows installer. */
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
    data class Downloading(val release: ReleaseInfo, val progress: Float) : UpdateState
    data class Ready(val release: ReleaseInfo, val file: File) : UpdateState
    data class Failed(val release: ReleaseInfo?, val reason: Reason) : UpdateState

    enum class Reason { NETWORK, INVALID_FILE }
}

/**
 * Updates from the project's GitHub Releases, like the Android app, but with the release's
 * Windows installer (Nocturne-x.y.z.exe): downloaded inside the app, then the installer
 * upgrades Nocturne in place (your data in %APPDATA% stays).
 */
class AppUpdater(
    context: Context,
    private val http: OkHttpClient,
    private val currentVersion: String,
    private val repo: String,
) {
    private val prefs = PropertiesFile(File(context.filesDir, "updates.properties"))
    private val dir = File(context.cacheDir, "updates")
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    val dialogOpen = MutableStateFlow(false)

    fun checkIfDue() {
        val last = prefs.get(KEY_LAST_CHECK)?.toLongOrNull() ?: 0
        if (System.currentTimeMillis() - last < CHECK_EVERY_MS) return
        check(manual = false)
    }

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
            prefs.put(KEY_LAST_CHECK, System.currentTimeMillis().toString())
            val r = release.getOrNull()
            if (r != null && isNewer(r.version, currentVersion)) {
                _state.value = UpdateState.Available(r)
                dialogOpen.value = true
            } else {
                _state.value = UpdateState.UpToDate
                if (manual) dialogOpen.value = true
                withContext(Dispatchers.IO) { dir.deleteRecursively() }
            }
        }
    }

    fun download(release: ReleaseInfo) {
        if (_state.value is UpdateState.Downloading) return
        job = scope.launch {
            _state.value = UpdateState.Downloading(release, 0f)
            val file = withContext(Dispatchers.IO) {
                runCatching { downloadInstaller(release) { p -> _state.value = UpdateState.Downloading(release, p) } }
            }.getOrNull()
            _state.value = when {
                file == null -> UpdateState.Failed(release, UpdateState.Reason.NETWORK)
                release.apkSize > 0 && file.length() != release.apkSize -> { file.delete(); UpdateState.Failed(release, UpdateState.Reason.INVALID_FILE) }
                else -> UpdateState.Ready(release, file)
            }
        }
    }

    fun cancelDownload() {
        val s = _state.value as? UpdateState.Downloading ?: return
        job?.cancel()
        _state.value = UpdateState.Available(s.release)
    }

    /**
     * Starts the installer and closes Nocturne, so the installer can replace its files.
     * The installer (Inno Setup) updates the folder Nocturne is in, on any drive, showing only
     * its progress, and opens Nocturne again when it's done.
     */
    fun install(file: File) {
        runCatching {
            if (file.name.endsWith(".msi", ignoreCase = true)) ProcessBuilder("msiexec", "/i", file.absolutePath).start()
            else ProcessBuilder(installerCommand(file.absolutePath)).start()
            Runtime.getRuntime().halt(0)
        }.onFailure { _state.value = UpdateState.Failed(null, UpdateState.Reason.INVALID_FILE) }
    }

    fun onResume() = Unit

    private fun fetchLatest(): ReleaseInfo? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$repo/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Nocturne-Windows")
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return parseRelease(resp.body!!.string())
        }
    }

    private suspend fun downloadInstaller(release: ReleaseInfo, onProgress: (Float) -> Unit): File {
        dir.mkdirs()
        val ext = if (release.apkUrl.endsWith(".msi", ignoreCase = true)) "msi" else "exe"
        val target = File(dir, "Nocturne-${release.version}.$ext")
        if (target.exists() && release.apkSize > 0 && target.length() == release.apkSize) return target
        val part = File(dir, target.name + ".part")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "Nocturne-Windows").build()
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
                        coroutineContext.ensureActive()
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
        replaceFile(part, target)
        return target
    }

    companion object {
        const val CHECK_EVERY_MS = 12L * 60 * 60 * 1000
        private const val KEY_LAST_CHECK = "last_check"
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * GitHub "latest release" JSON -> release with its Windows installer (null if it has none).
         * The installer is the .exe (an .msi is still understood, should a release carry one).
         */
        fun parseRelease(body: String): ReleaseInfo? {
            val o = json.parseToJsonElement(body).jsonObject
            val tag = o.str("tag_name") ?: return null
            val assets = o["assets"]?.jsonArray?.map { it.jsonObject }.orEmpty()
            fun named(ext: String) = assets.firstOrNull { it.str("name")?.endsWith(ext, ignoreCase = true) == true }
            val msi = named(".exe") ?: named(".msi") ?: return null
            return ReleaseInfo(
                version = tag.removePrefix("v").removePrefix("V"),
                notes = o.str("body").orEmpty(),
                apkUrl = msi.str("browser_download_url") ?: return null,
                apkSize = msi["size"]?.jsonPrimitive?.longOrNull ?: 0,
                pageUrl = o.str("html_url").orEmpty(),
            )
        }

        /** The update needs no questions: same folder, same choices as the first install. */
        fun installerCommand(path: String) = listOf(path, "/SILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/CLOSEAPPLICATIONS")

        fun isNewer(remote: String, current: String): Boolean {
            fun parts(v: String) = v.removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(remote); val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }

        fun plainNotes(md: String): String = md.lines()
            .map { it.replace(Regex("^#{1,6}\\s*"), "").replace(Regex("^>\\s?"), "").replace("**", "").replace("`", "") }
            .joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()

        private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull
    }
}
