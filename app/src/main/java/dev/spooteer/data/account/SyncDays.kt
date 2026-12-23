package dev.spooteer.data.account

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One day of listening on one device, numbers only (no songs): [n] songs heard, [ms] time they really
 * played, [h] songs per hour of the day ("h0".."h23"), [r] songs YouTube refused, [s] songs that were
 * skipped or stopped because they couldn't play.
 */
@Serializable
data class DayCount(
    val n: Int = 0, val ms: Long = 0, val h: Map<String, Int> = emptyMap(), val r: Int = 0, val s: Int = 0,
) {
    fun plus(o: DayCount) = DayCount(n + o.n, ms + o.ms, h + o.h.mapValues { (k, v) -> v + (h[k] ?: 0) }, r + o.r, s + o.s)
}

/**
 * Listening per day in the account: daily/<day>/<counter>. Every device only adds to its own counter,
 * so nothing has to be merged. Kept [KEEP_DAYS] days. Clearing the history removes the songs, not
 * these numbers.
 */
object SyncDays {
    const val KEEP_DAYS = 90L
    /** How much further back old days are looked for and deleted. */
    private const val CLEAN_DAYS = 90L
    private const val DAILY = "daily"

    fun path(day: String, counter: String) = "$DAILY/$day/$counter"

    fun dayOf(at: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()

    fun heardAt(at: Long, zone: ZoneId = ZoneId.systemDefault()) =
        DayCount(n = 1, h = mapOf("h${Instant.ofEpochMilli(at).atZone(zone).hour}" to 1))

    /** Database paths of days that are too old by now. */
    fun expired(today: String): List<String> {
        val d = LocalDate.parse(today)
        return (KEEP_DAYS + 1..KEEP_DAYS + CLEAN_DAYS).map { "$DAILY/${d.minusDays(it)}" }
    }

    /** The days still needed on this device: today and yesterday, and what wasn't sent yet. */
    fun kept(days: Map<String, DayCount>, unsent: Set<String>, today: String): Map<String, DayCount> {
        val d = LocalDate.parse(today)
        val recent = d.minusDays(1).toString()
        val oldest = d.minusDays(KEEP_DAYS).toString()
        return days.filterKeys { it >= recent || (it in unsent && it >= oldest) }
    }
}
