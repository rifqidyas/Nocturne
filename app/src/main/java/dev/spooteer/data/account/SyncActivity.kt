package dev.spooteer.data.account

import dev.spooteer.data.local.HistoryEntry
import dev.spooteer.data.local.LocalStore
import dev.spooteer.data.local.PlayStat
import dev.spooteer.data.local.Taste
import dev.spooteer.data.model.Track
import kotlinx.serialization.Serializable

/*
 * What you listened to, synced between your devices:
 *
 *  - play history (the last 2 days): every play is one entry; entries from all devices are
 *    combined; a play is sent once the song was heard for 10 seconds (until then it is only
 *    in this device's own history); one you remove (or "Hapus riwayat") is removed everywhere; older entries are
 *    deleted from the account too;
 *  - taste ("Untukmu"): how often each song was played, counted per device and added up, so
 *    3 plays on the phone and 2 on the laptop make 5 everywhere.
 */

/** One play: [p] when it was played, [r] when you removed it from the history (0 = kept). */
@Serializable
data class SyncPlay(val t: Track, val p: Long, val r: Long = 0, val u: Long = 0) {
    val present: Boolean get() = r == 0L
}

/** A song's play count on each device ([c], by device) and when it was last played ([l]). */
@Serializable
data class SyncTaste(val t: Track, val c: Map<String, Int> = emptyMap(), val l: Long = 0, val u: Long = 0) {
    val count: Int get() = c.values.sum()
}

object SyncActivity {
    const val KEEP_MS = LocalStore.HISTORY_KEEP_MS
    const val MAX_HISTORY = 500
    /** Songs kept in the account's taste (the app itself keeps LocalStore.MAX_PLAYS). */
    const val MAX_TASTE = 600

    /** One play's key: when, then which song (unique, and never looks like an array index). */
    fun playKey(trackId: String, at: Long) = "${at}_${SyncKeys.of(trackId)}"

    private fun pick(x: Track, y: Track) = if (x == y || x.toString() <= y.toString()) x else y

    fun play(x: SyncPlay, y: SyncPlay): SyncPlay =
        if (x == y) x else SyncPlay(pick(x.t, y.t), x.p, maxOf(x.r, y.r), maxOf(x.u, y.u))

    fun taste(x: SyncTaste, y: SyncTaste): SyncTaste {
        if (x == y) return x
        val c = HashMap(x.c)
        for ((d, n) in y.c) c[d] = maxOf(c[d] ?: 0, n) // each device only ever counts up
        val t = when { x.l > y.l -> x.t; y.l > x.l -> y.t; else -> pick(x.t, y.t) }
        return SyncTaste(t, c, maxOf(x.l, y.l), maxOf(x.u, y.u))
    }

    fun samePlay(x: SyncPlay, y: SyncPlay) = x.copy(u = 0) == y.copy(u = 0)
    fun sameTaste(x: SyncTaste, y: SyncTaste) = x.copy(u = 0) == y.copy(u = 0)

    // ---- What the app shows ---------------------------------------------------------------------

    /** The history, newest first (2 days, at most 500 plays like LocalStore keeps). */
    fun history(lib: SyncLibrary, now: Long): List<HistoryEntry> =
        lib.history.values
            .filter { it.present && now - it.p < KEEP_MS }
            .sortedWith(compareByDescending<SyncPlay> { it.p }.thenBy { it.t.id })
            .take(MAX_HISTORY)
            .map { HistoryEntry(it.t, it.p) }

    /** [history] with this device's plays that weren't heard long enough to be sent ([mine]: its history now). */
    fun shownHistory(lib: SyncLibrary, mine: List<HistoryEntry>, now: Long): List<HistoryEntry> {
        val pending = pending(lib, mine, now)
        return if (pending.isEmpty()) history(lib, now)
        else (history(lib, now) + pending).sortedWith(compareByDescending<HistoryEntry> { it.playedAt }.thenBy { it.track.id }).take(MAX_HISTORY)
    }

    /** [plays] with the same plays counted, as this device did when they started. */
    fun shownPlays(lib: SyncLibrary, mine: List<HistoryEntry>, now: Long): Map<String, PlayStat> =
        pending(lib, mine, now).filterNot { it.track.video }.sortedBy { it.playedAt }
            .fold(plays(lib, now)) { all, e -> LocalStore.countPlay(all, e.track, e.playedAt) }

    private fun pending(lib: SyncLibrary, mine: List<HistoryEntry>, now: Long) =
        mine.filter { !it.heard && now - it.playedAt < KEEP_MS && playKey(it.track.id, it.playedAt) !in lib.history }

    /** Play counts of all devices added up; the songs that say most about your taste. */
    fun plays(lib: SyncLibrary, now: Long): Map<String, PlayStat> {
        val all = lib.taste.values.filter { it.count > 0 }.map { PlayStat(it.t, it.count, it.l) }
        val kept = if (all.size <= LocalStore.MAX_PLAYS) all
        else all.sortedByDescending { Taste.weight(it, now) }.take(LocalStore.MAX_PLAYS)
        return kept.associateBy { it.track.id }
    }

    // ---- What changed here ------------------------------------------------------------------------

    /**
     * Records new plays and removed history entries on this device ([device] = its key).
     * [joining]: first sign-in here, the play counts this device already has are taken as they
     * are (its history isn't counted again on top).
     *
     * A play is counted from its new history entry, once it was heard ([HistoryEntry.heard]).
     * LibrarySync records within a second of that, so the entry is always seen before you could
     * remove it from the history.
     */
    fun record(
        lib: SyncLibrary, history: List<HistoryEntry>, plays: Map<String, PlayStat>,
        now: Long, device: String, joining: Boolean,
    ): SyncRecorder.Result {
        val hist = HashMap(lib.history)
        val taste = HashMap(lib.taste)
        val changed = LinkedHashSet<String>()

        // New plays here.
        val here = HashSet<String>()
        val fresh = ArrayList<HistoryEntry>()
        for (e in history) {
            if (now - e.playedAt >= KEEP_MS) continue
            val key = playKey(e.track.id, e.playedAt)
            if (!here.add(key)) continue
            if (key !in hist && e.heard) {
                hist[key] = SyncPlay(e.track, e.playedAt)
                changed += SyncKeys.play(key)
                fresh += e
            }
        }
        // Removed from the history here.
        for ((key, v) in lib.history) {
            if (v.present && key !in here && now - v.p < KEEP_MS) {
                hist[key] = v.copy(r = maxOf(now, 1))
                changed += SyncKeys.play(key)
            }
        }
        // Older than the history keeps: deleted from the account as well.
        for ((key, v) in lib.history) {
            if (now - v.p >= KEEP_MS + 12 * 60 * 60 * 1000L) {
                hist.remove(key)
                changed += SyncKeys.play(key)
            }
        }

        // Play counts.
        fun count(track: Track, mine: Int, at: Long) {
            val key = SyncKeys.of(track.id)
            val old = taste[key] ?: SyncTaste(track)
            if ((old.c[device] ?: 0) >= mine && old.l >= at && old.t == track) return
            taste[key] = old.copy(t = track, c = old.c + (device to maxOf(old.c[device] ?: 0, mine)), l = maxOf(old.l, at))
            changed += SyncKeys.taste(key)
        }
        if (joining) {
            // (Plays not heard yet are counted when they are.)
            val later = history.filter { !it.heard && !it.track.video }.groupingBy { it.track.id }.eachCount()
            for (s in plays.values) (s.count - (later[s.track.id] ?: 0)).let { if (it > 0) count(s.track, it, s.lastAt) }
        } else {
            for (e in fresh) {
                if (e.track.video) continue // LocalStore doesn't count videos as taste either
                val key = SyncKeys.of(e.track.id)
                count(e.track, (taste[key]?.c?.get(device) ?: 0) + 1, e.playedAt)
            }
        }
        // Only the songs that say most about your taste stay in the account.
        if (taste.size > MAX_TASTE) {
            taste.entries
                .sortedBy { Taste.weight(PlayStat(it.value.t, it.value.count, it.value.l), now) }
                .take(taste.size - MAX_TASTE)
                .map { it.key }
                .forEach { taste.remove(it); changed += SyncKeys.taste(it) }
        }
        return SyncRecorder.Result(lib.copy(history = hist, taste = taste), changed)
    }
}
