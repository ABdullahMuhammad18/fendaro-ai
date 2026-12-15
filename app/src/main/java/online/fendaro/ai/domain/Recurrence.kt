package online.fendaro.ai.domain

import kotlinx.serialization.Serializable
import online.fendaro.ai.core.AppJson
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

@Serializable
enum class RecurrenceType { ONCE, DAILY, WEEKLY, MONTHLY, YEARLY, INTERVAL }

@Serializable
enum class IntervalUnit { MINUTES, HOURS, DAYS, WEEKS }

/**
 * A schedule. All wall-clock values are interpreted in the task's time zone, so a
 * "7:30 PM daily" reminder stays at 7:30 PM local time even after a zone change.
 */
@Serializable
data class Recurrence(
    val type: RecurrenceType = RecurrenceType.ONCE,
    /** "HH:mm" (24h). */
    val time: String = "09:00",
    /** ONCE: the date (yyyy-MM-dd). */
    val date: String? = null,
    /** WEEKLY: ISO days 1 = Monday … 7 = Sunday. */
    val daysOfWeek: List<Int> = emptyList(),
    /** MONTHLY: 1..31, clamped to the month's length (31 → 30 Apr, 28/29 Feb). */
    val dayOfMonth: Int? = null,
    /** YEARLY: "MM-dd". */
    val monthDay: String? = null,
    /** INTERVAL: every N units, anchored at startDate+time. */
    val interval: Int = 1,
    val intervalUnit: IntervalUnit = IntervalUnit.DAYS,
    /** Optional first day (yyyy-MM-dd). */
    val startDate: String? = null,
    /** Optional last day, inclusive (yyyy-MM-dd). */
    val endDate: String? = null,
) {
    fun encode(): String = AppJson.encodeToString(serializer(), this)

    fun localTime(): LocalTime = parseTime(time) ?: LocalTime.of(9, 0)

    fun describe(): String {
        val t = online.fendaro.ai.core.Fmt.clock(time)
        val base = when (type) {
            RecurrenceType.ONCE -> "Once" + (date?.let { " on " + pretty(it) } ?: "") + " at $t"
            RecurrenceType.DAILY -> "Every day at $t"
            RecurrenceType.WEEKLY -> {
                val days = daysOfWeek.sorted()
                val names = when (days) {
                    listOf(1, 2, 3, 4, 5) -> "weekday"
                    listOf(6, 7) -> "weekend day"
                    else -> days.joinToString(", ") { DayOfWeek.of(it).getDisplayName(TextStyle.FULL, Locale.ENGLISH) }
                }
                "Every $names at $t"
            }
            RecurrenceType.MONTHLY -> "Monthly on day ${dayOfMonth ?: 1} at $t"
            RecurrenceType.YEARLY -> "Every year on " + (monthDay?.let { prettyMonthDay(it) } ?: "?") + " at $t"
            RecurrenceType.INTERVAL -> "Every $interval ${intervalUnit.name.lowercase().let { if (interval == 1) it.dropLast(1) else it }}" +
                (if (intervalUnit == IntervalUnit.DAYS || intervalUnit == IntervalUnit.WEEKS) " at $t" else "")
        }
        val range = buildList {
            startDate?.let { add("from " + pretty(it)) }
            endDate?.let { add("until " + pretty(it)) }
        }
        return if (range.isEmpty()) base else "$base (" + range.joinToString(" ") + ")"
    }

    companion object {
        fun decode(json: String): Recurrence = runCatching { AppJson.decodeFromString(serializer(), json) }.getOrDefault(Recurrence())

        fun parseTime(s: String): LocalTime? = runCatching {
            val (h, m) = s.trim().split(":").map { it.toInt() }
            LocalTime.of(h, m)
        }.getOrNull()

        private fun pretty(iso: String) = runCatching {
            val d = LocalDate.parse(iso)
            "${d.dayOfMonth} ${d.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${d.year}"
        }.getOrDefault(iso)

        private fun prettyMonthDay(md: String) = runCatching {
            val m = MonthDay.parse("--$md")
            "${m.dayOfMonth} ${m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}"
        }.getOrDefault(md)
    }
}

/** Pure scheduling maths; unit-tested in RecurrenceTest. */
object Schedules {

    /** The first occurrence strictly after [after], or null when the schedule has ended. */
    fun next(r: Recurrence, zoneId: String, after: Instant): Instant? {
        val zone = runCatching { ZoneId.of(zoneId) }.getOrDefault(ZoneId.of("Asia/Karachi"))
        val time = r.localTime()
        val start = r.startDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val end = r.endDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val afterZ = ZonedDateTime.ofInstant(after, zone)
        var base = afterZ.toLocalDate()
        if (start != null && start.isAfter(base)) base = start

        fun ok(d: LocalDate): Boolean = (start == null || !d.isBefore(start)) && (end == null || !d.isAfter(end))
        fun at(d: LocalDate): Instant = ZonedDateTime.of(d, time, zone).toInstant()

        val result: Instant? = when (r.type) {
            RecurrenceType.ONCE -> {
                val d = r.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: afterZ.toLocalDate()
                at(d).takeIf { it.isAfter(after) }
            }
            RecurrenceType.DAILY -> {
                var d = base
                var found: Instant? = null
                for (i in 0..2) {
                    val cand = at(d)
                    if (cand.isAfter(after) && ok(d)) { found = cand; break }
                    d = d.plusDays(1)
                }
                found
            }
            RecurrenceType.WEEKLY -> {
                val days = r.daysOfWeek.ifEmpty { listOf((start ?: afterZ.toLocalDate()).dayOfWeek.value) }.toSet()
                var d = base
                var found: Instant? = null
                for (i in 0..14) {
                    if (d.dayOfWeek.value in days) {
                        val cand = at(d)
                        if (cand.isAfter(after) && ok(d)) { found = cand; break }
                    }
                    d = d.plusDays(1)
                }
                found
            }
            RecurrenceType.MONTHLY -> {
                val dom = (r.dayOfMonth ?: (start ?: afterZ.toLocalDate()).dayOfMonth).coerceIn(1, 31)
                var ym = YearMonth.from(base)
                var found: Instant? = null
                for (i in 0..24) {
                    val d = ym.atDay(minOf(dom, ym.lengthOfMonth()))
                    val cand = at(d)
                    if (cand.isAfter(after) && ok(d)) { found = cand; break }
                    ym = ym.plusMonths(1)
                }
                found
            }
            RecurrenceType.YEARLY -> {
                val md = r.monthDay?.let { runCatching { MonthDay.parse("--$it") }.getOrNull() } ?: MonthDay.from(start ?: afterZ.toLocalDate())
                var y = base.year
                var found: Instant? = null
                for (i in 0..8) {
                    val d = md.atYear(y) // 29 Feb → 28 Feb in non-leap years
                    val cand = at(d)
                    if (cand.isAfter(after) && ok(d)) { found = cand; break }
                    y++
                }
                found
            }
            RecurrenceType.INTERVAL -> {
                val anchorDate = start ?: r.date?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: afterZ.toLocalDate()
                val anchor = at(anchorDate)
                val step: Duration = when (r.intervalUnit) {
                    IntervalUnit.MINUTES -> Duration.ofMinutes(r.interval.coerceAtLeast(1).toLong())
                    IntervalUnit.HOURS -> Duration.ofHours(r.interval.coerceAtLeast(1).toLong())
                    IntervalUnit.DAYS -> Duration.ofDays(r.interval.coerceAtLeast(1).toLong())
                    IntervalUnit.WEEKS -> Duration.ofDays(7L * r.interval.coerceAtLeast(1))
                }
                if (r.intervalUnit == IntervalUnit.DAYS || r.intervalUnit == IntervalUnit.WEEKS) {
                    // Calendar-based so the wall-clock time survives DST changes.
                    val stepDays = if (r.intervalUnit == IntervalUnit.WEEKS) 7L * r.interval.coerceAtLeast(1) else r.interval.coerceAtLeast(1).toLong()
                    var d = anchorDate
                    if (after.isAfter(anchor)) {
                        val days = java.time.temporal.ChronoUnit.DAYS.between(anchorDate, afterZ.toLocalDate())
                        d = anchorDate.plusDays((days / stepDays) * stepDays)
                    }
                    var found: Instant? = null
                    for (i in 0..3) {
                        val cand = at(d)
                        if (cand.isAfter(after) && ok(d)) { found = cand; break }
                        d = d.plusDays(stepDays)
                    }
                    found
                } else {
                    if (!after.isBefore(anchor)) {
                        val n = Duration.between(anchor, after).toMillis() / step.toMillis() + 1
                        anchor.plus(step.multipliedBy(n))
                    } else anchor
                }
            }
        }
        if (result == null) return null
        val d = ZonedDateTime.ofInstant(result, zone).toLocalDate()
        return if (end != null && d.isAfter(end)) null else result
    }

    /** Next occurrence that is not the one the user asked to skip. */
    fun nextRespectingSkip(r: Recurrence, zoneId: String, after: Instant, skipAt: Long?): Instant? {
        val n = next(r, zoneId, after) ?: return null
        return if (skipAt != null && n.toEpochMilli() == skipAt) next(r, zoneId, n) else n
    }

    /** True when the local time of [instant] falls inside quiet hours (which may wrap midnight). */
    fun inQuietHours(instant: Instant, zoneId: String, start: String, end: String): Boolean {
        val zone = runCatching { ZoneId.of(zoneId) }.getOrDefault(ZoneId.of("Asia/Karachi"))
        val t = ZonedDateTime.ofInstant(instant, zone).toLocalTime()
        val s = Recurrence.parseTime(start) ?: return false
        val e = Recurrence.parseTime(end) ?: return false
        return if (s == e) false else if (s < e) !t.isBefore(s) && t.isBefore(e) else !t.isBefore(s) || t.isBefore(e)
    }
}
