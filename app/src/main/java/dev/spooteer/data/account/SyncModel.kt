package dev.spooteer.data.account

import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.model.LocalPlaylist
import dev.spooteer.data.model.Track
import kotlinx.serialization.Serializable

/*
 * Playlists and liked songs as they are kept in your Nocturne account (Firebase Realtime
 * Database), with the time of every change, so a phone and a laptop that both changed
 * something while offline end up with the same result:
 *
 *  - songs added on either device are kept (an add never gets lost);
 *  - something that has one value (a name, the order, removed or not) takes the change
 *    made last;
 *  - a playlist deleted on one device stays if the other one changed it later.
 *
 * Every device keeps its own copy ([SyncLibrary]); merging two copies gives the same result
 * in any order and any number of times, so devices that keep sending their copy converge.
 * Times are the device clock in milliseconds when the change was made; [u] is the server
 * time of the last upload (only used to fetch what changed since).
 */

/** A song in a playlist: [a] when it was added, [r] when it was removed (in if a > r). */
@Serializable
data class SyncTrack(
    val t: Track,
    val a: Long = 0,
    val r: Long = 0,
    /** Added in Nocturne to an imported (Spotify) playlist: kept when the import is refreshed. */
    val m: Boolean = false,
) {
    val present: Boolean get() = a > r
}

@Serializable
data class SyncPlaylist(
    val id: String,
    val name: String = "",
    val nameAt: Long = 0,
    val source: String = LocalStore.SOURCE_WAVE,
    val owner: String? = null,
    val art: String? = null,
    val truncated: Boolean = false,
    val metaAt: Long = 0,
    /** Your order of the songs (song ids); songs not in it come after, in the order they were added. */
    val order: List<String> = emptyList(),
    /** You moved songs yourself (LocalPlaylist.addOrder != null). */
    val custom: Boolean = false,
    val orderAt: Long = 0,
    /** Keyed by [SyncKeys.of] the song id. */
    val tracks: Map<String, SyncTrack> = emptyMap(),
    val createdAt: Long = 0,
    val deletedAt: Long = 0,
    val u: Long = 0,
) {
    /** The latest change of any kind. */
    val touchedAt: Long
        get() = maxOf(nameAt, metaAt, orderAt, createdAt, tracks.values.maxOfOrNull { maxOf(it.a, it.r) } ?: 0)

    /** Not deleted, or changed after it was deleted. */
    val present: Boolean get() = touchedAt > deletedAt
}

/** A liked song: [a] when it was liked, [r] when it was unliked. */
@Serializable
data class SyncLike(val t: Track, val a: Long = 0, val r: Long = 0, val u: Long = 0) {
    val present: Boolean get() = a > r
}

/**
 * Order of the playlists in your library ([o], playlist ids) and [s]: your settings, one copy per
 * kind of device ("android", "windows"). Versions before 2.0 drop [s] when they send a new order;
 * the next device that has it puts it back.
 */
@Serializable
data class SyncMeta(val o: List<String> = emptyList(), val at: Long = 0, val u: Long = 0, val s: Map<String, SyncSettings> = emptyMap())

/** Everything that is synced, keyed like the database: playlists/<key>, liked/<key>, meta. */
@Serializable
data class SyncLibrary(
    val playlists: Map<String, SyncPlaylist> = emptyMap(),
    val liked: Map<String, SyncLike> = emptyMap(),
    val meta: SyncMeta = SyncMeta(),
    /** Play history (SyncActivity), keyed by SyncActivity.playKey. */
    val history: Map<String, SyncPlay> = emptyMap(),
    /** Play counts per song (SyncActivity), keyed by SyncKeys.of(song id). */
    val taste: Map<String, SyncTaste> = emptyMap(),
)

/** Database keys can't contain . # $ [ ] / and shouldn't look like array indices. */
object SyncKeys {
    fun of(id: String): String {
        val sb = StringBuilder(id.length + 8)
        for (ch in id) {
            if (ch in ".#$[]/%" || ch.code < 0x20 || ch.code == 0x7F) sb.append('%').append("%02X".format(ch.code))
            else sb.append(ch)
        }
        val key = sb.toString()
        return if (key.isEmpty() || key.all { it.isDigit() }) "_$key" else key
    }

    const val PLAYLISTS = "playlists"
    const val LIKED = "liked"
    const val META = "meta"
    const val HISTORY = "history"
    const val TASTE = "taste"

    fun playlist(key: String) = "$PLAYLISTS/$key"
    fun like(key: String) = "$LIKED/$key"
    fun play(key: String) = "$HISTORY/$key"
    fun taste(key: String) = "$TASTE/$key"
}

/** Merging copies: commutative, associative and idempotent (same result in any order). */
object SyncMerge {
    /** The value changed last; equal times pick the same one on every device. */
    private fun <T> latest(xAt: Long, x: T, yAt: Long, y: T): T = when {
        xAt > yAt -> x
        yAt > xAt -> y
        x == y -> x
        else -> if (x.toString() <= y.toString()) x else y
    }

    /** Same song data on both sides, or the newer one; on a tie the one with a cover wins. */
    private fun track(xAt: Long, x: Track, yAt: Long, y: Track): Track = when {
        x == y -> x
        xAt != yAt -> if (xAt > yAt) x else y
        (x.artworkUrl == null) != (y.artworkUrl == null) -> if (x.artworkUrl != null) x else y
        else -> if (x.toString() <= y.toString()) x else y
    }

    fun track(x: SyncTrack, y: SyncTrack): SyncTrack {
        if (x == y) return x
        val newer = latest(x.a, x, y.a, y)
        return SyncTrack(track(x.a, x.t, y.a, y.t), maxOf(x.a, y.a), maxOf(x.r, y.r), newer.m)
    }

    fun like(x: SyncLike, y: SyncLike): SyncLike {
        if (x == y) return x
        return SyncLike(track(x.a, x.t, y.a, y.t), maxOf(x.a, y.a), maxOf(x.r, y.r), maxOf(x.u, y.u))
    }

    fun meta(x: SyncMeta, y: SyncMeta): SyncMeta {
        if (x == y) return x
        val settings = HashMap(x.s)
        for ((k, v) in y.s) settings[k] = settings[k]?.let { latest(it.at, it, v.at, v) } ?: v
        return SyncMeta(latest(x.at, x.o, y.at, y.o), maxOf(x.at, y.at), maxOf(x.u, y.u), settings)
    }

    fun playlist(x: SyncPlaylist, y: SyncPlaylist): SyncPlaylist {
        if (x == y) return x
        val name = latest(x.nameAt, x.name, y.nameAt, y.name)
        data class Meta(val source: String, val owner: String?, val art: String?, val truncated: Boolean)
        val meta = latest(x.metaAt, Meta(x.source, x.owner, x.art, x.truncated), y.metaAt, Meta(y.source, y.owner, y.art, y.truncated))
        val order = latest(x.orderAt, x.custom to x.order, y.orderAt, y.custom to y.order)
        val tracks = HashMap<String, SyncTrack>(x.tracks)
        for ((k, v) in y.tracks) tracks[k] = tracks[k]?.let { track(it, v) } ?: v
        val created = listOf(x.createdAt, y.createdAt).filter { it > 0 }.minOrNull() ?: 0
        return SyncPlaylist(
            id = x.id, name = name, nameAt = maxOf(x.nameAt, y.nameAt),
            source = meta.source, owner = meta.owner, art = meta.art, truncated = meta.truncated, metaAt = maxOf(x.metaAt, y.metaAt),
            order = order.second, custom = order.first, orderAt = maxOf(x.orderAt, y.orderAt),
            tracks = tracks, createdAt = created, deletedAt = maxOf(x.deletedAt, y.deletedAt), u = maxOf(x.u, y.u),
        )
    }

    fun library(x: SyncLibrary, y: SyncLibrary): SyncLibrary {
        val playlists = HashMap(x.playlists)
        for ((k, v) in y.playlists) playlists[k] = playlists[k]?.let { playlist(it, v) } ?: v
        val liked = HashMap(x.liked)
        for ((k, v) in y.liked) liked[k] = liked[k]?.let { like(it, v) } ?: v
        val history = HashMap(x.history)
        for ((k, v) in y.history) history[k] = history[k]?.let { SyncActivity.play(it, v) } ?: v
        val taste = HashMap(x.taste)
        for ((k, v) in y.taste) taste[k] = taste[k]?.let { SyncActivity.taste(it, v) } ?: v
        return SyncLibrary(playlists, liked, meta(x.meta, y.meta), history, taste)
    }

    /** Equal apart from the upload time: nothing to send. */
    fun samePlaylist(x: SyncPlaylist, y: SyncPlaylist) = x.copy(u = 0) == y.copy(u = 0)
    fun sameLike(x: SyncLike, y: SyncLike) = x.copy(u = 0) == y.copy(u = 0)
    fun sameMeta(x: SyncMeta, y: SyncMeta) = x.copy(u = 0) == y.copy(u = 0)
}

/** What your playlists and liked songs look like from a synced copy. */
object SyncProjection {
    fun playlist(p: SyncPlaylist): LocalPlaylist {
        val present = p.tracks.values.filter { it.present }
        val byAdd = compareBy<SyncTrack>({ it.a }, { it.t.id })
        val place = HashMap<String, Int>(p.order.size * 2).apply { p.order.forEachIndexed { i, id -> putIfAbsent(id, i) } }
        val (known, rest) = present.partition { it.t.id in place }
        val tracks = known.sortedBy { place.getValue(it.t.id) } + rest.sortedWith(byAdd)
        return LocalPlaylist(
            id = p.id,
            name = p.name,
            source = p.source,
            tracks = tracks.map { it.t },
            artworkUrl = p.art,
            owner = p.owner,
            truncated = p.truncated,
            added = if (p.source == LocalStore.SOURCE_WAVE) emptyList() else present.filter { it.m }.sortedWith(byAdd).map { it.t.id },
            addOrder = if (p.custom) present.sortedWith(byAdd).map { it.t.id } else null,
        )
    }

    /** Present playlists in library order: new ones (not ordered yet) first, newest on top. */
    fun playlists(lib: SyncLibrary): List<LocalPlaylist> {
        val present = lib.playlists.values.filter { it.present }
        val place = HashMap<String, Int>().apply { lib.meta.o.forEachIndexed { i, id -> putIfAbsent(id, i) } }
        val (known, fresh) = present.partition { it.id in place }
        val ordered = fresh.sortedWith(compareByDescending<SyncPlaylist> { it.createdAt }.thenBy { it.id }) +
            known.sortedBy { place.getValue(it.id) }
        return ordered.map(::playlist)
    }

    /** Liked songs, most recently liked first. */
    fun liked(lib: SyncLibrary): List<Track> =
        lib.liked.values.filter { it.present }.sortedWith(compareByDescending<SyncLike> { it.a }.thenBy { it.t.id }).map { it.t }
}

/**
 * Turns what changed on this device (compared with the synced copy) into timestamped
 * changes. Returns the new copy and the database paths that changed.
 */
object SyncRecorder {
    data class Result(val library: SyncLibrary, val changed: Set<String>)

    fun record(lib: SyncLibrary, playlists: List<LocalPlaylist>, liked: List<Track>, now: Long): Result {
        val changed = LinkedHashSet<String>()
        val outPlaylists = HashMap(lib.playlists)
        val localKeys = HashSet<String>()

        for (p in playlists) {
            val key = SyncKeys.of(p.id)
            if (!localKeys.add(key)) continue // same playlist listed twice: the first one counts
            val old = lib.playlists[key]
            val next = if (old == null || !old.present) created(old, p, now) else edited(old, p, now)
            if (old == null || !SyncMerge.samePlaylist(old, next)) {
                outPlaylists[key] = next
                changed += SyncKeys.playlist(key)
            }
        }
        // Deleted on this device.
        for ((key, old) in lib.playlists) {
            if (key in localKeys || !old.present) continue
            outPlaylists[key] = old.copy(deletedAt = maxOf(now, old.touchedAt + 1))
            changed += SyncKeys.playlist(key)
        }

        var out = lib.copy(playlists = outPlaylists)

        // Library order.
        val localOrder = playlists.map { it.id }.distinct()
        val shown = SyncProjection.playlists(out).map { it.id }
        if (shown != localOrder) {
            out = out.copy(meta = out.meta.copy(o = localOrder, at = maxOf(now, out.meta.at + 1)))
            changed += SyncKeys.META
        }

        // Liked songs (newest first on this device).
        val likes = HashMap(lib.liked)
        val likedKeys = HashSet<String>()
        liked.forEachIndexed { i, t ->
            val key = SyncKeys.of(t.id)
            if (!likedKeys.add(key)) return@forEachIndexed
            val old = likes[key]
            val next = when {
                old == null -> SyncLike(t, a = now - i)
                !old.present -> old.copy(t = t, a = maxOf(now - i, old.r + 1))
                old.t != t -> old.copy(t = t)
                else -> old
            }
            if (next != old) { likes[key] = next; changed += SyncKeys.like(key) }
        }
        for ((key, old) in lib.liked) {
            if (key in likedKeys || !old.present) continue
            likes[key] = old.copy(r = maxOf(now, old.a + 1))
            changed += SyncKeys.like(key)
        }
        out = out.copy(liked = likes)
        return Result(out, changed)
    }

    /** A playlist that's new here (or was deleted and is back, e.g. imported again). */
    private fun created(old: SyncPlaylist?, p: LocalPlaylist, now: Long): SyncPlaylist {
        val mine = p.added.toSet()
        // When songs were added: the playlist's own order, or the add order once you moved songs.
        val rank = (p.addOrder ?: p.tracks.map { it.id }).withIndex().associate { it.value to it.index }
        val n = p.tracks.size
        val tracks = HashMap<String, SyncTrack>()
        // Songs of the deleted playlist that aren't in it any more stay removed.
        old?.tracks?.forEach { (k, v) -> tracks[k] = if (v.present) v.copy(r = maxOf(now, v.a + 1)) else v }
        val removedAt = tracks.values.maxOfOrNull { it.r } ?: 0
        p.tracks.forEachIndexed { i, t ->
            val k = SyncKeys.of(t.id)
            val prev = tracks[k]
            val a = maxOf(now - n + (rank[t.id] ?: i), (prev?.r ?: 0) + 1, removedAt + 1 + (rank[t.id] ?: i))
            tracks[k] = SyncTrack(t, a = a, r = prev?.r ?: 0, m = t.id in mine)
        }
        return SyncPlaylist(
            id = p.id, name = p.name, nameAt = now,
            source = p.source, owner = p.owner, art = p.artworkUrl, truncated = p.truncated, metaAt = now,
            order = p.tracks.map { it.id }, custom = p.addOrder != null, orderAt = now,
            tracks = tracks,
            createdAt = old?.createdAt?.takeIf { it > 0 } ?: now,
            deletedAt = old?.deletedAt ?: 0,
            u = old?.u ?: 0,
        ).let { if (old != null && !it.present) it.copy(nameAt = old.deletedAt + 1) else it }
    }

    /** A playlist both here and in the copy: only what differs gets a new time. */
    private fun edited(old: SyncPlaylist, p: LocalPlaylist, now: Long): SyncPlaylist {
        val shown = SyncProjection.playlist(old)
        var x = old
        if (p.name != shown.name) x = x.copy(name = p.name, nameAt = maxOf(now, old.nameAt + 1))
        if (p.source != shown.source || p.owner != shown.owner || p.artworkUrl != shown.artworkUrl || p.truncated != shown.truncated) {
            x = x.copy(source = p.source, owner = p.owner, art = p.artworkUrl, truncated = p.truncated, metaAt = maxOf(now, old.metaAt + 1))
        }

        val mine = p.added.toSet()
        val tracks = HashMap(old.tracks)
        val here = HashSet<String>()
        var fresh = 0
        for (t in p.tracks) {
            val k = SyncKeys.of(t.id)
            if (!here.add(k)) continue
            val e = tracks[k]
            val m = t.id in mine
            tracks[k] = when {
                e == null -> SyncTrack(t, a = now + fresh++, m = m)
                !e.present -> SyncTrack(t, a = maxOf(now + fresh++, e.r + 1), r = e.r, m = m)
                e.t != t || e.m != m -> e.copy(t = t, m = m)
                else -> e
            }
        }
        for ((k, e) in old.tracks) if (k !in here && e.present) tracks[k] = e.copy(r = maxOf(now, e.a + 1))
        if (tracks != old.tracks) x = x.copy(tracks = tracks)

        val custom = p.addOrder != null
        val localOrder = p.tracks.map { it.id }.distinct()
        val after = SyncProjection.playlist(x)
        if (after.tracks.map { it.id } != localOrder || custom != x.custom) {
            x = x.copy(order = localOrder, custom = custom, orderAt = maxOf(now, old.orderAt + 1))
        }
        return x
    }
}

/**
 * First sign-in on a device: a playlist you made in Nocturne with the same name as one you
 * made on another device (already in the account) becomes that playlist instead of a second
 * one with the same name. Names match ignoring upper/lower case and outer spaces. Imported
 * playlists already match by their Spotify id.
 */
object SyncJoin {
    fun nameKey(name: String) = name.trim().lowercase()

    /** Your playlists after joining, and which ids changed (old id -> the account's id). */
    data class Result(val playlists: List<LocalPlaylist>, val renamed: Map<String, String>)

    fun adopt(local: List<LocalPlaylist>, account: Collection<SyncPlaylist>): Result {
        val accountIds = account.mapTo(HashSet()) { it.id }
        // Several in the account with that name: the oldest one.
        val byName = account
            .filter { it.present && it.source == LocalStore.SOURCE_WAVE }
            .sortedWith(compareBy<SyncPlaylist>({ it.createdAt }, { it.id }))
            .groupBy { nameKey(it.name) }
            .mapValues { it.value.first() }

        val renamed = LinkedHashMap<String, String>()
        val out = ArrayList<LocalPlaylist>()
        val place = HashMap<String, Int>()
        for (p in local) {
            val target = if (p.source == LocalStore.SOURCE_WAVE && p.id !in accountIds) byName[nameKey(p.name)] else null
            val mine = if (target == null) p else p.copy(id = target.id, name = target.name).also { renamed[p.id] = target.id }
            val at = place[mine.id]
            if (at == null) {
                place[mine.id] = out.size
                out += mine
            } else {
                // Two of yours became the same playlist: one list, each song once.
                val prev = out[at]
                val have = prev.tracks.mapTo(HashSet()) { it.id }
                val more = mine.tracks.filter { have.add(it.id) }
                out[at] = prev.copy(tracks = prev.tracks + more, addOrder = prev.addOrder?.plus(more.map { it.id }))
            }
        }
        return Result(out, renamed)
    }
}
