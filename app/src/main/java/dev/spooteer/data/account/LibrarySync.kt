package dev.spooteer.data.account

import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.CollectionRef
import dev.spooteer.data.local.PlainStore
import dev.spooteer.data.local.replaceFile
import dev.spooteer.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.UUID

/** What the account keeps about a device. */
data class DeviceInfo(val platform: String, val name: String, val version: String)

sealed interface SyncStatus {
    data object Off : SyncStatus
    data object Syncing : SyncStatus
    data class Synced(val at: Long) : SyncStatus
    /** No connection: changes are kept and sent later. */
    data object Offline : SyncStatus
    data class Failed(val message: String) : SyncStatus
}

/** This device's synced copy, kept between app starts. */
@Serializable
private data class SyncFile(
    val uid: String? = null,
    val lib: SyncLibrary = SyncLibrary(),
    /** Per database child: newest server upload time already fetched. */
    val since: Map<String, Long> = emptyMap(),
    /** Paths changed here that the account doesn't have yet. */
    val dirty: Set<String> = emptySet(),
    val lastSyncAt: Long = 0,
    /** This device's playlists were merged into the account once (first sign-in done). */
    val joined: Boolean = false,
    /** Server times of the name / photo this device has (profile/nameAt, profile/photoAt). */
    val seenNameAt: Long = 0,
    val seenPhotoAt: Long = 0,
    /** This device's settings as last recorded in (or first taken from) the account. */
    val settings: SyncSettings? = null,
    /** Last time everything was fetched (once a day, a safety net for the "since" queries). */
    val fullAt: Long = 0,
    /** Listening per day on this device (SyncDays), and which days the account doesn't have yet. */
    val days: Map<String, DayCount> = emptyMap(),
    val unsentDays: Set<String> = emptySet(),
    /** Under which key this device's days are kept: new with every fresh copy, so none is overwritten. */
    val counter: String? = null,
    /** The day old days were last deleted from the account. */
    val cleanedOn: String? = null,
)

/**
 * Keeps your playlists and liked songs the same on every device signed in to your Nocturne
 * account. Changes are recorded (with their time) as you make them, also offline, and sent
 * when there's a connection; changes from other devices arrive within seconds while the app
 * is open (a tiny "stamp" node is watched, then only what changed is fetched).
 */
@OptIn(FlowPreview::class)
class LibrarySync(
    filesDir: File,
    private val store: LocalStore,
    private val account: NocturneAccount,
    private val db: AccountDatabase,
    plain: PlainStore,
    /** This device as kept in the account: platform ("Android" / "Windows"), name, app version. */
    private val device: DeviceInfo = DeviceInfo("?", "?", "?"),
    /** Waits after 1, 2, 3… failures in a row (shorter in tests). */
    private val retryDelays: List<Long> = listOf(5_000L, 15_000L, 30_000L, 60_000L, 5 * 60_000L),
) {
    private val file = File(filesDir, "account_sync.json")
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = false }
    // Nothing here may close the app: an unexpected error is logged and syncing carries on.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> System.err.println("Nocturne sync: $e") },
    )
    private val mutex = Mutex()
    /** Read from disk when syncing starts (not on the thread that creates this). */
    @Volatile private var data = SyncFile()

    /** Which copy of the settings is this device's. */
    private val settingsKey = SyncKeys.of(device.platform.lowercase())

    private val deviceId: String by lazy { plain.get(K_DEVICE) ?: UUID.randomUUID().toString().also { plain.put(K_DEVICE, it) } }

    private val photoFile = File(filesDir, "account_photo.jpg")
    private val sourceFile = File(filesDir, "account_photo_original.jpg")
    private val cropFile = File(filesDir, "account_photo_original.json")
    private val _photo = MutableStateFlow<ByteArray?>(null)
    /** Your profile photo (JPEG), the same on all your devices; null = none. */
    val photo: StateFlow<ByteArray?> = _photo.asStateFlow()

    private val _status = MutableStateFlow<SyncStatus>(SyncStatus.Off)
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val kick = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var foreground = false
    private var started = false
    private var session: Job? = null
    private var listener: Job? = null
    @Volatile private var activeUid: String? = null

    /** Listening to add to this device's day, with when it was. Waits here until syncing has started. */
    private val counts = Channel<Pair<Long, DayCount>>(500, BufferOverflow.DROP_OLDEST)
    /** Signed in or not is known (from then on nothing is counted without an account). */
    @Volatile private var accountKnown = false

    /** Adds to today's numbers (songs heard, time played, songs that couldn't play). */
    fun count(what: DayCount, at: Long = System.currentTimeMillis()) {
        if (accountKnown && activeUid == null) return
        counts.trySend(at to what)
    }

    /** Starts following the account (call once; it runs for the app's lifetime). */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            mutex.withLock { data = load() }
            _photo.value = runCatching { if (photoFile.exists()) photoFile.readBytes() else null }.getOrNull()
            account.state.collect { st ->
                val uid = (st as? AccountState.SignedIn)?.uid
                if (uid == null) while (counts.tryReceive().isSuccess) Unit
                if (uid == activeUid) { accountKnown = true; return@collect }
                session?.cancel(); listener?.cancel()
                activeUid = uid
                accountKnown = true
                // Another account (or none): this account's photo doesn't stay on the device.
                if (uid == null || (data.uid != null && data.uid != uid)) storePhoto(null)
                if (uid == null) { _status.value = SyncStatus.Off; return@collect }
                activate(uid)
            }
        }
    }

    /** Phone: watch for changes only while Nocturne is on screen (Windows: always). */
    fun setForeground(on: Boolean) {
        if (foreground == on) return
        foreground = on
        scope.launch {
            val uid = activeUid ?: return@launch
            listener?.cancel()
            listener = if (on) scope.launch { listen(uid) } else null
            if (on) kick.trySend(Unit) // back on screen: fetch what changed meanwhile
        }
    }

    /** "Sinkronkan sekarang". */
    fun syncNow() { kick.trySend(Unit) }

    /** Deletes everything synced to the account (before deleting the account itself). */
    suspend fun deleteRemote() {
        val uid = account.signedIn?.uid ?: return
        // Stop first: nothing may be sent back while the data is being deleted.
        session?.cancel(); listener?.cancel(); activeUid = null
        try {
            db.deleteAll(uid)
        } catch (e: Exception) {
            activate(uid)
            throw e
        }
        mutex.withLock { data = SyncFile(); save() }
        storePhoto(null)
        _status.value = SyncStatus.Off
    }

    private fun activate(uid: String) {
        activeUid = uid
        reportedAt = 0
        session = scope.launch { run(uid) }
        if (foreground) listener = scope.launch { listen(uid) }
    }

    // ---- Session -------------------------------------------------------------------------

    private suspend fun run(uid: String) = coroutineScope {
        mutex.withLock {
            if (data.uid != uid) { data = SyncFile(uid = uid); save() }
        }
        // Listening on this device, added to its day.
        launch {
            for ((at, what) in counts) mutex.withLock {
                if (data.uid != uid) return@withLock
                val day = SyncDays.dayOf(at)
                data = data.copy(
                    days = data.days + (day to (data.days[day] ?: DayCount()).plus(what)),
                    unsentDays = data.unsentDays + day,
                    counter = data.counter ?: UUID.randomUUID().toString().take(8),
                )
                saveSoon()
            }
        }
        // Record changes made here as they happen (also offline), then send them.
        launch {
            store.state
                .map { listOf(it.playlists, it.liked, it.playHistory, it.plays, it.settings) }
                .distinctUntilChanged { a, b -> a.indices.all { a[it] === b[it] } }
                .debounce(700)
                .collect {
                    val changed = runCatching { mutex.withLock {
                        // Before the first sign-in merge, nothing is recorded: that merge takes
                        // everything on this device as it is then.
                        if (activeUid != uid || !data.joined) return@withLock false
                        // The state now, not the one that triggered this: a merge may have
                        // shown other devices' changes meanwhile (those aren't changes made here).
                        val r = recordAll(data.lib, store.state.value, System.currentTimeMillis(), joining = false)
                        if (r.changed.isEmpty()) false
                        else { data = data.copy(lib = r.library, dirty = data.dirty + r.changed, settings = r.settings); saveSoon(); true }
                    } }.getOrElse { e -> if (e is CancellationException) throw e; false }
                    if (changed) kick.trySend(Unit)
                }
        }

        kick.trySend(Unit)
        var failures = 0
        while (true) {
            // Wait for a change (here or elsewhere), or retry after a failure ("Sinkronkan
            // sekarang" doesn't wait for that); a full check every few minutes as a safety net.
            val idle = if (failures > 0) backoff(failures) else if (foreground) 5 * 60_000L else 30 * 60_000L
            withTimeoutOrNull(idle) { kick.receive() }
            delay(300) // a burst of changes becomes one upload
            _status.value = SyncStatus.Syncing
            try {
                syncOnce(uid)
                failures = 0
                _status.value = SyncStatus.Synced(data.lastSyncAt)
            } catch (e: AccountException) {
                // Signing out ends this session (and this loop) through account.state.
                if (account.isSessionGone(e)) { account.signOut(); awaitCancellation() }
                failures++
                _status.value = if (e.code == "NETWORK") SyncStatus.Offline else SyncStatus.Failed(e.message.orEmpty())
            } catch (e: DatabaseException) {
                failures++
                _status.value = SyncStatus.Failed(dbMessage(e))
            } catch (e: IOException) {
                failures++
                _status.value = SyncStatus.Offline
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // E.g. a Wi-Fi login page instead of the database's answer.
                failures++
                _status.value = SyncStatus.Failed(tr("Jawaban server tidak dikenali, dicoba lagi nanti", "Unexpected server answer, trying again later"))
            }
        }
    }

    private suspend fun listen(uid: String) {
        var failures = 0
        while (true) {
            var events = 0
            try {
                db.listen(uid) { event ->
                    events++
                    // {"path": "/", "data": {"at": …, "by": device}}. Our own upload comes back
                    // too: nothing new to fetch then.
                    val by = runCatching {
                        val e = event.jsonObject
                        if ((e["path"] as? JsonPrimitive)?.content != "/") null
                        else (e["data"]?.jsonObject?.get("by") as? JsonPrimitive)?.content
                    }.getOrNull()
                    if (by != deviceId) kick.trySend(Unit)
                }
                // Ended without a single event (not a real connection): wait longer each time.
                if (events == 0) failures++ else failures = 0
            } catch (e: AccountException) {
                if (account.isSessionGone(e)) return
                failures++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
            }
            delay(if (failures == 0) 1_000 else backoff(failures))
        }
    }

    private fun backoff(failures: Int): Long = retryDelays[(failures - 1).coerceIn(0, retryDelays.lastIndex)]

    private fun dbMessage(e: DatabaseException) = when (e.status) {
        401, 403 -> tr("Database menolak akses. Periksa aturan (rules) Firebase.", "The database refused access. Check the Firebase rules.")
        404 -> tr("Database tidak ditemukan. Periksa alamat database.", "Database not found. Check the database URL.")
        else -> tr("Sinkronisasi gagal: ${e.message}", "Sync failed: ${e.message}")
    }

    // ---- One round: fetch, merge, show, send -------------------------------------------------

    private suspend fun syncOnce(uid: String) {
        // 0. Everything gone from the account although this device synced before: the account
        //    was probably deleted on another device. Don't upload into it again then.
        if (data.lastSyncAt > 0 && db.get(uid, "stamp") is kotlinx.serialization.json.JsonNull) {
            try {
                account.idToken(forceRefresh = true)
            } catch (e: AccountException) {
                if (account.isSessionGone(e)) { account.signOut(); return }
                throw e
            }
        }
        // 1. What other devices sent since last time (and once a day everything, in case two
        //    uploads landed in the same millisecond and one was skipped).
        val full = System.currentTimeMillis() - data.fullAt > FULL_FETCH_MS
        val pulled = HashMap<String, JsonObject>()
        for (child in listOf(SyncKeys.PLAYLISTS, SyncKeys.LIKED, SyncKeys.HISTORY, SyncKeys.TASTE)) {
            pulled[child] = db.changedSince(uid, child, if (full) 0 else data.since[child] ?: 0) ?: JsonObject(emptyMap())
        }
        val meta = db.get(uid, SyncKeys.META) as? JsonObject

        val remotePlaylists = pulled[SyncKeys.PLAYLISTS]!!.mapNotNull { (key, node) ->
            runCatching { json.decodeFromJsonElement<SyncPlaylist>(node) }.getOrNull()?.let { key to it }
        }.toMap()
        val remoteLikes = pulled[SyncKeys.LIKED]!!.mapNotNull { (key, node) ->
            runCatching { json.decodeFromJsonElement<SyncLike>(node) }.getOrNull()?.let { key to it }
        }.toMap()
        val remoteMeta = meta?.let { runCatching { json.decodeFromJsonElement<SyncMeta>(it) }.getOrNull() }
        val remotePlays = pulled[SyncKeys.HISTORY]!!.mapNotNull { (key, node) ->
            runCatching { json.decodeFromJsonElement<SyncPlay>(node) }.getOrNull()?.let { key to it }
        }.toMap()
        val remoteTaste = pulled[SyncKeys.TASTE]!!.mapNotNull { (key, node) ->
            runCatching { json.decodeFromJsonElement<SyncTaste>(node) }.getOrNull()?.let { key to it }
        }.toMap()

        mutex.withLock {
            if (activeUid != uid) return
            // 2. Merge and show. Changes made here are recorded against what this device showed
            //    before the merge (a playlist that only exists in the account isn't "deleted here").
            if (!data.joined) adoptSameNames(remotePlaylists.values)
            showLocally { lib ->
                val playlists = HashMap(lib.playlists)
                for ((key, remote) in remotePlaylists) playlists[key] = playlists[key]?.let { SyncMerge.playlist(it, remote) } ?: remote
                val liked = HashMap(lib.liked)
                for ((key, remote) in remoteLikes) liked[key] = liked[key]?.let { SyncMerge.like(it, remote) } ?: remote
                val history = HashMap(lib.history)
                for ((key, remote) in remotePlays) history[key] = history[key]?.let { SyncActivity.play(it, remote) } ?: remote
                val taste = HashMap(lib.taste)
                for ((key, remote) in remoteTaste) taste[key] = taste[key]?.let { SyncActivity.taste(it, remote) } ?: remote
                SyncLibrary(playlists, liked, remoteMeta?.let { SyncMerge.meta(lib.meta, it) } ?: lib.meta, history, taste)
            }
            // What the account already has needn't be sent; what differs must be.
            val dirty = data.dirty.toMutableSet()
            for ((key, remote) in remotePlaylists) {
                val path = SyncKeys.playlist(key)
                if (SyncMerge.samePlaylist(data.lib.playlists.getValue(key), remote)) dirty -= path else dirty += path
            }
            for ((key, remote) in remoteLikes) {
                val path = SyncKeys.like(key)
                if (SyncMerge.sameLike(data.lib.liked.getValue(key), remote)) dirty -= path else dirty += path
            }
            if (remoteMeta != null) { if (SyncMerge.sameMeta(data.lib.meta, remoteMeta)) dirty -= SyncKeys.META else dirty += SyncKeys.META }
            for ((key, remote) in remotePlays) {
                // A play older than the history keeps may already be gone here: then it's deleted there too.
                val mine = data.lib.history[key]
                if (mine != null && SyncActivity.samePlay(mine, remote)) dirty -= SyncKeys.play(key) else dirty += SyncKeys.play(key)
            }
            for ((key, remote) in remoteTaste) {
                val mine = data.lib.taste[key]
                if (mine != null && SyncActivity.sameTaste(mine, remote)) dirty -= SyncKeys.taste(key) else dirty += SyncKeys.taste(key)
            }
            val since = data.since.toMutableMap()
            remotePlaylists.values.maxOfOrNull { it.u }?.let { since[SyncKeys.PLAYLISTS] = maxOf(since[SyncKeys.PLAYLISTS] ?: 0, it) }
            remoteLikes.values.maxOfOrNull { it.u }?.let { since[SyncKeys.LIKED] = maxOf(since[SyncKeys.LIKED] ?: 0, it) }
            remotePlays.values.maxOfOrNull { it.u }?.let { since[SyncKeys.HISTORY] = maxOf(since[SyncKeys.HISTORY] ?: 0, it) }
            remoteTaste.values.maxOfOrNull { it.u }?.let { since[SyncKeys.TASTE] = maxOf(since[SyncKeys.TASTE] ?: 0, it) }
            data = data.copy(dirty = dirty, since = since, joined = true, fullAt = if (full) System.currentTimeMillis() else data.fullAt)
            save()
        }

        // 3. Send what the account doesn't have yet, a few hundred nodes per request.
        val toSend = mutex.withLock { data.dirty.associateWith { path -> nodeOf(path) } }
        val stamp = buildJsonObject {
            put("at", buildJsonObject { put(".sv", "timestamp") })
            put("by", deviceId)
        }
        // The first sync always marks the account as in use (also with nothing to send yet):
        // profile, photo and devices are only accepted next to it (database rules), so nothing
        // can be written into an account deleted meanwhile on another device.
        if (toSend.isEmpty() && data.lastSyncAt == 0L) db.update(uid, buildJsonObject { put("stamp", stamp) })
        batches(toSend.entries.toList()).forEach { batch ->
            val body = buildJsonObject {
                for ((path, node) in batch) put(path, node ?: kotlinx.serialization.json.JsonNull)
                put("stamp", stamp)
            }
            db.update(uid, body)
            mutex.withLock {
                // Sent: unless it changed again meanwhile (then it goes in the next round).
                val sent = batch.filter { (path, node) -> nodeOf(path) == node }.map { it.key }.toSet()
                data = data.copy(dirty = data.dirty - sent)
            }
        }
        mutex.withLock {
            data = data.copy(lastSyncAt = System.currentTimeMillis())
            save()
        }
        // Another device may have sent something between our fetch and our upload, and "stamp" then
        // only says it was us: look once more (with nothing left to send, it ends there).
        if (toSend.isNotEmpty()) kick.trySend(Unit)
        // Not worth a failed sync: tried again next time. Only while the account is in use
        // (deleted on another device meanwhile: nothing is put back; the rules refuse it too).
        if (db.get(uid, "stamp") is kotlinx.serialization.json.JsonNull) return
        runCatching { sendDays(uid) }.onFailure { if (it is CancellationException) throw it }
        runCatching { syncProfile(uid) }.onFailure { if (it is CancellationException) throw it }
        reportDevice(uid)
    }

    /**
     * This device's listening per day. On its own and without touching "stamp": other devices don't
     * need it, and if it is refused the library still syncs.
     */
    private suspend fun sendDays(uid: String) {
        val today = SyncDays.dayOf(System.currentTimeMillis())
        val d = mutex.withLock { data }
        val key = d.counter ?: return
        val send = d.days.filterKeys { it in d.unsentDays }
        if (send.isEmpty()) return
        val clean = d.cleanedOn != today
        db.update(uid, buildJsonObject {
            for ((day, count) in send) put(SyncDays.path(day, key), JsonObject(
                json.encodeToJsonElement(count).jsonObject + mapOf("p" to JsonPrimitive(device.platform.take(20)), "u" to buildJsonObject { put(".sv", "timestamp") }),
            ))
            if (clean) for (path in SyncDays.expired(today)) put(path, kotlinx.serialization.json.JsonNull)
        })
        mutex.withLock {
            if (data.uid != uid || data.counter != key) return
            // Unless more was played meanwhile (then it goes in the next round).
            val unsent = data.unsentDays.filterTo(HashSet()) { data.days[it] != send[it] }
            data = data.copy(unsentDays = unsent, days = SyncDays.kept(data.days, unsent, today), cleanedOn = today)
            save()
        }
    }

    /** Upload batches: at most 200 nodes and about 1 MB each (big playlists on a slow phone). */
    private fun batches(nodes: List<Map.Entry<String, JsonObject?>>): List<List<Map.Entry<String, JsonObject?>>> {
        val out = ArrayList<List<Map.Entry<String, JsonObject?>>>()
        var cur = ArrayList<Map.Entry<String, JsonObject?>>()
        var size = 0
        for (e in nodes) {
            val n = e.value?.toString()?.length ?: 8
            if (cur.isNotEmpty() && (cur.size >= 200 || size + n > 1_000_000)) { out += cur; cur = ArrayList(); size = 0 }
            cur += e; size += n
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    // ---- Profile: your name and photo ------------------------------------------------------------

    /**
     * The account's first sync creates its data on the server; until then the database refuses the
     * profile (so a deleted account can't be brought back by a late write). Right after signing up
     * that takes a second or two: wait for it instead of failing.
     */
    private suspend fun awaitFirstSync(uid: String) {
        if (data.uid == uid && data.lastSyncAt > 0) return
        syncNow()
        val done = withTimeoutOrNull(FIRST_SYNC_WAIT_MS) {
            while (!(data.uid == uid && data.lastSyncAt > 0)) delay(200)
            true
        }
        if (done == null) throw AccountException(
            tr("Akun masih disiapkan. Periksa koneksi lalu coba lagi sebentar lagi.", "Your account is still being set up. Check your connection and try again in a moment."),
            "NOT_READY",
        )
    }

    /** Changes your name on every device. Needs a connection. */
    suspend fun setName(name: String) {
        val uid = account.signedIn?.uid ?: throw AccountException(tr("Belum masuk", "Not signed in"), "SIGNED_OUT")
        val clean = NocturneAccount.checkName(name)
        awaitFirstSync(uid)
        // The profile first: if this fails nothing changed anywhere.
        db.update(uid, buildJsonObject {
            put("profile/name", clean)
            put("profile/nameAt", buildJsonObject { put(".sv", "timestamp") })
        })
        // Also on the Firebase account (the name a new sign-in starts with); here in any case.
        runCatching { account.updateName(clean) }.onFailure { if (it is CancellationException) throw it; account.applyName(clean) }
        noteSeen(uid)
    }

    /**
     * Sets (or with null removes) your profile photo: a small JPEG, see ProfilePhoto. Needs a
     * connection. [source]: what it was cut from, to adjust it later ([photoSource]); stays on this device.
     */
    suspend fun setPhoto(jpeg: ByteArray?, source: PhotoSource? = null) {
        val uid = account.signedIn?.uid ?: throw AccountException(tr("Belum masuk", "Not signed in"), "SIGNED_OUT")
        if (jpeg != null && jpeg.size > MAX_PHOTO_BYTES) throw AccountException(tr("Foto terlalu besar", "The photo is too large"), "PHOTO")
        awaitFirstSync(uid)
        val sv = buildJsonObject { put(".sv", "timestamp") }
        db.update(uid, buildJsonObject {
            if (jpeg == null) put("photo", kotlinx.serialization.json.JsonNull)
            else put("photo", buildJsonObject { put("d", java.util.Base64.getEncoder().encodeToString(jpeg)); put("at", sv) })
            put("profile/photoAt", sv)
        })
        storePhoto(jpeg)
        if (jpeg != null && source != null) runCatching {
            sourceFile.writeBytes(source.jpeg)
            cropFile.writeText(json.encodeToString(SavedCrop.serializer(), SavedCrop(source.crop, jpeg.contentHashCode())))
        }
        noteSeen(uid)
    }

    /** What the photo [jpeg] was cut from, if that was done on this device. */
    fun photoSource(jpeg: ByteArray): PhotoSource? = runCatching {
        val saved = json.decodeFromString(SavedCrop.serializer(), cropFile.readText())
        if (saved.photo == jpeg.contentHashCode()) PhotoSource(sourceFile.readBytes(), saved.crop) else null
    }.getOrNull()

    @Serializable
    private data class SavedCrop(val crop: PhotoCrop, /** Which finished photo it belongs to. */ val photo: Int)

    /** The name / photo times now in the account: what this device already has. */
    private suspend fun noteSeen(uid: String) {
        val p = db.get(uid, "profile") as? JsonObject ?: return
        mutex.withLock {
            data = data.copy(seenNameAt = p.long("nameAt") ?: data.seenNameAt, seenPhotoAt = p.long("photoAt") ?: data.seenPhotoAt)
            save()
        }
    }

    /** Name or photo changed on another device: take them over. */
    private suspend fun syncProfile(uid: String) {
        val p = db.get(uid, "profile") as? JsonObject
        val name = (p?.get("name") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val nameAt = p?.long("nameAt") ?: 0
        val mine = account.signedIn?.name
        if (name == null) {
            // First device with this account: the name from sign-up or Google goes into the profile.
            if (mine != null) db.update(uid, buildJsonObject {
                put("profile/name", mine.take(NAME_LIMIT)) // a long Google name still fits the rules
                put("profile/nameAt", buildJsonObject { put(".sv", "timestamp") })
            })
        } else if (nameAt != data.seenNameAt) {
            account.applyName(name)
            mutex.withLock { data = data.copy(seenNameAt = nameAt) }
        }
        val photoAt = p?.long("photoAt") ?: 0
        if (photoAt != data.seenPhotoAt) {
            val d = ((db.get(uid, "photo") as? JsonObject)?.get("d") as? JsonPrimitive)?.content
            storePhoto(d?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() })
            mutex.withLock { data = data.copy(seenPhotoAt = photoAt); save() }
        }
    }

    private fun storePhoto(jpeg: ByteArray?) {
        // Removed, signed out, or another photo came from another device: the original goes as well.
        if (jpeg == null || photoSource(jpeg) == null) { sourceFile.delete(); cropFile.delete() }
        runCatching {
            if (jpeg == null) photoFile.delete()
            else {
                val tmp = File(photoFile.parentFile, photoFile.name + ".tmp")
                tmp.writeBytes(jpeg)
                replaceFile(tmp, photoFile)
            }
        }
        _photo.value = jpeg
    }

    private fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.content?.toLongOrNull()

    @Volatile private var reportedAt = 0L

    /**
     * Your profile and this device (platform, name, Nocturne version, last active), kept
     * with the account: once per app start and then at most hourly. Written without touching "stamp",
     * so other devices aren't woken up for it.
     */
    private suspend fun reportDevice(uid: String) {
        val now = System.currentTimeMillis()
        if (now - reportedAt < 60 * 60_000L) return
        val user = account.signedIn ?: return
        val sv = buildJsonObject { put(".sv", "timestamp") }
        val body = buildJsonObject {
            // Only these fields: the name and photo are the profile's own (setName / setPhoto).
            user.email?.let { put("profile/email", it) }
            user.photoUrl?.let { put("profile/googlePhoto", it) }
            put("profile/at", sv)
            put("devices/" + SyncKeys.of(deviceId), buildJsonObject {
                put("platform", device.platform.take(20))
                put("name", device.name.take(100))
                put("version", device.version.take(20))
                put("lastSeen", sv)
            })
        }
        // Not worth a failed sync: tried again next time.
        runCatching {
            // Devices not seen for 90 days (a reinstall is a new device) are removed.
            val old = (db.get(uid, "devices") as? JsonObject).orEmpty().filter { (key, d) ->
                val seen = ((d as? JsonObject)?.get("lastSeen") as? JsonPrimitive)?.content?.toLongOrNull() ?: 0
                key != SyncKeys.of(deviceId) && seen in 1 until now - 90L * 24 * 60 * 60 * 1000
            }.keys
            db.update(uid, if (old.isEmpty()) body else JsonObject(body + old.associate { "devices/$it" to kotlinx.serialization.json.JsonNull }))
        }.onSuccess { reportedAt = now }
            .onFailure { if (it is CancellationException) throw it }
    }

    /** The node at a database path, ready to upload (upload time set by the server). */
    private fun nodeOf(path: String): JsonObject? {
        val lib = data.lib
        val element = when {
            path == SyncKeys.META -> json.encodeToJsonElement(lib.meta)
            path.startsWith(SyncKeys.PLAYLISTS + "/") -> lib.playlists[path.substringAfter('/')]?.let { json.encodeToJsonElement(it) }
            path.startsWith(SyncKeys.LIKED + "/") -> lib.liked[path.substringAfter('/')]?.let { json.encodeToJsonElement(it) }
            path.startsWith(SyncKeys.HISTORY + "/") -> lib.history[path.substringAfter('/')]?.let { json.encodeToJsonElement(it) }
            path.startsWith(SyncKeys.TASTE + "/") -> lib.taste[path.substringAfter('/')]?.let { json.encodeToJsonElement(it) }
            else -> null
        } as? JsonObject ?: return null
        return JsonObject(element + ("u" to buildJsonObject { put(".sv", "timestamp") }))
    }

    /**
     * Records what you changed here (against what this device showed), applies [merge] (what
     * came from the account) and shows the result, in one step: nothing you do meanwhile is
     * overwritten (if the state changes in between, it starts over).
     */
    private fun showLocally(merge: (SyncLibrary) -> SyncLibrary) {
        while (true) {
            val s = store.state.value
            val now = System.currentTimeMillis()
            val rec = recordAll(data.lib, s, now, joining = !data.joined)
            val (merged, changed, settings) = joinSettings(rec.copy(library = merge(rec.library)), s.settings, now)
            val old = s.playlists.associateBy { it.id }
            val playlists = SyncProjection.playlists(merged).map { p -> old[p.id]?.takeIf { it == p } ?: p }
                .let { if (it == s.playlists) s.playlists else it }
            val liked = SyncProjection.liked(merged).let { if (it == s.liked) s.liked else it }
            val history = SyncActivity.shownHistory(merged, s.playHistory, now).let { if (it == s.playHistory) s.playHistory else it }
            val plays = SyncActivity.shownPlays(merged, s.playHistory, now).let { if (it == s.plays) s.plays else it }
            val shown = settings!!.applyTo(s.settings).let { if (it == s.settings) s.settings else it }
            val ok = store.tryUpdate { cur ->
                when {
                    cur.settings !== s.settings || cur.playlists !== s.playlists || cur.liked !== s.liked || cur.playHistory !== s.playHistory || cur.plays !== s.plays -> null
                    playlists === s.playlists && liked === s.liked && history === s.playHistory && plays === s.plays && shown === s.settings -> cur
                    else -> cur.copy(playlists = playlists, liked = liked, playHistory = history, plays = plays, settings = shown)
                }
            }
            if (ok) {
                data = data.copy(lib = merged, dirty = data.dirty + changed, settings = settings)
                return
            }
        }
    }

    private data class Recorded(val library: SyncLibrary, val changed: Set<String>, val settings: SyncSettings?)

    /**
     * The first time this device syncs its settings. Signing in here for the first
     * time: the account's copy is taken over, except for what was already changed on this device. The
     * account has none yet: it gets this device's. Signed in since before settings were synced:
     * nothing changes here.
     */
    private fun joinSettings(r: Recorded, here: dev.spooteer.data.local.AppSettings, now: Long): Recorded {
        if (r.settings != null) return r
        val mine = SyncSettings.of(here)
        val kept = r.library.meta.s[settingsKey]
            ?: return Recorded(r.library.withSettings(mine.copy(at = now)), r.changed + SyncKeys.META, mine)
        return r.copy(settings = if (data.joined) mine else mine.filledFrom(kept))
    }

    private fun SyncLibrary.withSettings(s: SyncSettings) = copy(meta = meta.copy(s = meta.s + (settingsKey to s)))

    /** Everything that changed here: playlists, likes, plays, history and settings. */
    private fun recordAll(lib: SyncLibrary, s: dev.spooteer.data.local.LocalState, now: Long, joining: Boolean): Recorded {
        val a = SyncRecorder.record(lib, s.playlists, s.liked, now)
        val b = SyncActivity.record(a.library, s.playHistory, s.plays, now, SyncKeys.of(deviceId), joining)
        // Compared with what this device had, not with the account: two phones with their own
        // settings would otherwise keep overwriting each other.
        val before = data.settings
        val settings = SyncSettings.of(s.settings)
        if (before == null || before.same(settings)) return Recorded(b.library, a.changed + b.changed, before)
        val at = maxOf(now, (b.library.meta.s[settingsKey]?.at ?: 0) + 1)
        return Recorded(b.library.withSettings(settings.copy(at = at)), a.changed + b.changed + SyncKeys.META, settings)
    }

    /**
     * First sign-in here: your playlists named like one of yours already in the account become
     * that playlist (see [SyncJoin]); their sort setting and download group follow along.
     */
    private fun adoptSameNames(account: Collection<SyncPlaylist>) {
        store.tryUpdate { s ->
            val r = SyncJoin.adopt(s.playlists, account)
            if (r.renamed.isEmpty()) return@tryUpdate null
            val refs = HashMap<String, String>()
            for ((old, new) in r.renamed) {
                refs[old] = new
                refs[CollectionRef.LOCAL_PLAYLIST + old] = CollectionRef.LOCAL_PLAYLIST + new
            }
            val groups = s.downloadGroups
                .map { g -> refs[g.id]?.let { g.copy(id = it) } ?: g }
                .groupBy { it.id }
                .map { (_, same) -> same.first().copy(trackIds = same.flatMap { it.trackIds }.distinct()) }
            s.copy(
                playlists = r.playlists,
                trackSorts = s.trackSorts.mapKeys { refs[it.key] ?: it.key },
                downloadGroups = groups,
            )
        }
    }

    // ---- Storage -----------------------------------------------------------------------------

    private fun load(): SyncFile = runCatching {
        if (file.exists()) json.decodeFromString(SyncFile.serializer(), file.readText()) else SyncFile()
    }.getOrElse { SyncFile() }

    private var saveJob: Job? = null

    private fun saveSoon() {
        if (saveJob?.isActive == true) return
        saveJob = scope.launch { delay(1_000); mutex.withLock { save() } }
    }

    private fun save() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(SyncFile.serializer(), data))
            replaceFile(tmp, file)
        }
    }

    companion object {
        /** Profile photos are made small (ProfilePhoto): this is far above that. */
        const val MAX_PHOTO_BYTES = 150 * 1024
        /** How long a profile change right after signing up waits for the first sync. */
        const val FIRST_SYNC_WAIT_MS = 20_000L
        /** The database rules take names up to this long. */
        private const val NAME_LIMIT = 60
        private const val FULL_FETCH_MS = 24L * 60 * 60 * 1000
        private const val K_DEVICE = "nocturne_device_id"
    }
}
