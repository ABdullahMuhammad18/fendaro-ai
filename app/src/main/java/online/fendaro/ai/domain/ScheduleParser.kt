package online.fendaro.ai.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@kotlinx.serialization.Serializable
data class TaskDraft(
    val title: String,
    val type: String, // TaskTypes.REMINDER / AI_ACTION
    val aiPrompt: String?,
    val recurrence: Recurrence,
    val preNotifyMinutes: Int = 0,
) {
    fun summary(): String = (if (type == "ai_action") "AI task" else "Reminder") + ": " + title + " — " + recurrence.describe()
}

sealed interface ScheduleParse {
    data object NotACommand : ScheduleParse
    data class Draft(val draft: TaskDraft) : ScheduleParse
    data class Problem(val message: String) : ScheduleParse
}

/** Context the parser needs from the user's profile/settings. */
data class ScheduleContext(
    val now: ZonedDateTime,
    val birthday: MonthDay? = null,
    val morning: LocalTime = LocalTime.of(7, 0),
    val afternoon: LocalTime = LocalTime.of(15, 0),
    val evening: LocalTime = LocalTime.of(19, 0),
    val night: LocalTime = LocalTime.of(21, 0),
    val defaultTime: LocalTime = LocalTime.of(9, 0),
)

/**
 * Rule-based natural-language schedule parser (no model needed, works offline, instant).
 * Handles e.g. "Remind me to study every day at 7:30 PM", "Ask me five maths questions every
 * evening", "Remind me about my birthday one week before", "Remind me to sleep at 11 PM".
 * The result is always shown to the user for confirmation before a task is created.
 */
object ScheduleParser {
    private const val DAY = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|tues|wed|thu|thur|thurs|fri|sat|sun)"
    private const val MONTH = "(january|february|march|april|may|june|july|august|september|october|november|december|jan|feb|mar|apr|jun|jul|aug|sep|sept|oct|nov|dec)"
    private const val NUM = "(\\d+|a|an|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|fifteen|twenty|thirty|forty-five|forty five)"
    private val IC = RegexOption.IGNORE_CASE

    private val reminderPrefix = Regex(
        "^(?:please\\s+)?(?:(?:set|create|add)\\s+(?:a\\s+)?reminder\\s*(?:to|for|about|that)?|remind\\s+me\\s*(?:to|about|of|that)?|reminder\\s*:?)\\s*", IC
    )
    private val aiPrefix = Regex(
        "^(?:please\\s+)?(?:ask me|quiz me|test me|prepare|generate|create|make|write|summari[sz]e|review|plan|give me|send me|check)\\b", IC
    )

    private val reBirthday = Regex("(?:about|of|for)?\\s*my\\s+birthday(?:\\s+$NUM\\s+(days|day|weeks|week)\\s+(?:before|early|earlier|in advance))?", IC)
    private val reEveryN = Regex("every\\s+$NUM\\s+(minutes|minute|mins|min|hours|hour|days|day|weeks|week)", IC)
    private val reEveryOtherDay = Regex("every\\s+other\\s+day", IC)
    private val reWeekdays = Regex("(?:every\\s+weekday|on\\s+weekdays|every\\s+working\\s+day|weekdays)", IC)
    private val reWeekends = Regex("(?:every\\s+weekend(?:\\s+day)?|on\\s+weekends|weekends)", IC)
    private val reEveryDays = Regex("(?:(?:every|each)\\s+$DAY|on\\s+${DAY}s)\\b((?:\\s*(?:,|and|&)\\s*(?:every\\s+)?$DAY)s?)*", IC)
    private val reDaily = Regex("(?:every\\s+(?:single\\s+)?day|each\\s+day|everyday|every\\s+(morning|afternoon|evening|night)|each\\s+(morning|evening|night)|daily(?=\\s*(?:$|at\\b|from\\b|until\\b|in\\s+the\\b|,)))", IC)
    private val reWeekly = Regex("(?:every\\s+week|each\\s+week|once\\s+a\\s+week|weekly(?=\\s*(?:$|at\\b|on\\b|from\\b|until\\b|,)))", IC)
    private val reMonthly = Regex("(?:every\\s+month|each\\s+month|once\\s+a\\s+month|monthly(?=\\s*(?:$|at\\b|on\\b|from\\b|until\\b|,)))", IC)
    private val reYearly = Regex("(?:every\\s+year|each\\s+year|yearly|annually)", IC)
    private val reMonthDayNum = Regex("on\\s+the\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:\\s+of\\s+(?:every|each|the)\\s+month)?", IC)
    private val reIn = Regex("\\bin\\s+$NUM\\s+(minutes|minute|mins|min|hours|hour|days|day|weeks|week)", IC)
    private val reTomorrow = Regex("\\btomorrow\\b", IC)
    private val reToday = Regex("\\b(today|tonight)\\b", IC)
    private val reDateDM = Regex("(?:on\\s+)?(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?$MONTH(?:,?\\s+(\\d{4}))?", IC)
    private val reDateMD = Regex("(?:on\\s+)?$MONTH\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?", IC)
    private val reNextDay = Regex("(?:next|this|on)\\s+($DAY)\\b(?!s)", IC)
    private val reTime = Regex("(?:\\bat\\s+)?\\b(\\d{1,2})(?::|\\.)(\\d{2})\\s*(am|pm|a\\.m\\.|p\\.m\\.)?|(?:\\bat\\s+)\\b(\\d{1,2})\\s*(am|pm|a\\.m\\.|p\\.m\\.|o'?clock)?\\b|\\b(\\d{1,2})\\s*(am|pm|a\\.m\\.|p\\.m\\.)", IC)
    private val reNoon = Regex("\\bat\\s+(noon|midday|midnight)\\b", IC)
    private val rePartOfDay = Regex("\\b(?:in\\s+the\\s+|this\\s+|every\\s+)?(morning|afternoon|evening|night)\\b", IC)
    private val reBefore = Regex("\\b$NUM\\s+(minutes|minute|mins|min|hours|hour)\\s+(?:before|early|in advance)", IC)
    private val reFromUntil = Regex("(?:until|till|through)\\s+(.+)$", IC)

    fun parse(text: String, ctx: ScheduleContext): ScheduleParse {
        val original = text.trim().trimEnd('.', '!', '?').trim()
        if (original.isEmpty()) return ScheduleParse.NotACommand

        val rm = reminderPrefix.find(original)
        val isReminder = rm != null && rm.range.first == 0
        val isAi = !isReminder && aiPrefix.find(original)?.range?.first == 0
        if (!isReminder && !isAi) return ScheduleParse.NotACommand

        var rest = if (isReminder) original.substring(rm!!.range.last + 1) else original
        var recurrence: Recurrence? = null
        var time: LocalTime? = null
        var date: LocalDate? = null
        var preNotify = 0
        var titleOverride: String? = null
        val today = ctx.now.toLocalDate()

        fun cut(r: Regex): MatchResult? {
            val m = r.find(rest) ?: return null
            rest = (rest.substring(0, m.range.first) + " " + rest.substring(m.range.last + 1))
            return m
        }

        // ---- birthday (yearly, relative to the saved birthday) ----
        reBirthday.find(rest)?.let { m ->
            val bd = ctx.birthday ?: return ScheduleParse.Problem(
                "I don't know your birthday yet. Say \"Remember that my birthday is 16 July\" or add it in Memory → Profile, then ask again."
            )
            val n = m.groupValues[1].takeIf { it.isNotBlank() }?.let { numberOf(it) } ?: 0
            val unitDays = if (m.groupValues[2].lowercase().startsWith("week")) 7 else 1
            val offset = n * unitDays
            val target = MonthDay.from(bd.atYear(2024).minusDays(offset.toLong()))
            recurrence = Recurrence(type = RecurrenceType.YEARLY, monthDay = "%02d-%02d".format(target.monthValue, target.dayOfMonth))
            titleOverride = if (offset == 0) "Your birthday 🎂" else "Your birthday is in ${describeOffset(n, unitDays)}"
            cut(reBirthday)
        }

        // ---- heads-up before ----
        if (recurrence == null) cut(reBefore)?.let { m ->
            val n = numberOf(m.groupValues[1])
            preNotify = if (m.groupValues[2].lowercase().startsWith("h")) n * 60 else n
        }

        // ---- recurrence ----
        if (recurrence == null) cut(reEveryN)?.let { m ->
            val n = numberOf(m.groupValues[1]).coerceAtLeast(1)
            val unit = when {
                m.groupValues[2].lowercase().startsWith("min") -> IntervalUnit.MINUTES
                m.groupValues[2].lowercase().startsWith("h") -> IntervalUnit.HOURS
                m.groupValues[2].lowercase().startsWith("w") -> IntervalUnit.WEEKS
                else -> IntervalUnit.DAYS
            }
            recurrence = Recurrence(type = RecurrenceType.INTERVAL, interval = n, intervalUnit = unit)
        }
        if (recurrence == null) cut(reEveryOtherDay)?.let {
            recurrence = Recurrence(type = RecurrenceType.INTERVAL, interval = 2, intervalUnit = IntervalUnit.DAYS)
        }
        if (recurrence == null) cut(reWeekdays)?.let { recurrence = Recurrence(type = RecurrenceType.WEEKLY, daysOfWeek = listOf(1, 2, 3, 4, 5)) }
        if (recurrence == null) cut(reWeekends)?.let { recurrence = Recurrence(type = RecurrenceType.WEEKLY, daysOfWeek = listOf(6, 7)) }
        if (recurrence == null) cut(reEveryDays)?.let { m ->
            val days = Regex(DAY, IC).findAll(m.value).map { dayOf(it.value).value }.distinct().sorted().toList()
            recurrence = Recurrence(type = RecurrenceType.WEEKLY, daysOfWeek = days)
        }
        if (recurrence == null) cut(reDaily)?.let { m ->
            recurrence = Recurrence(type = RecurrenceType.DAILY)
            val pod = (m.groupValues.getOrNull(1).orEmpty() + m.groupValues.getOrNull(2).orEmpty()).lowercase()
            if (pod.isNotBlank()) time = partOfDay(pod, ctx)
        }
        if (recurrence == null) cut(reWeekly)?.let {
            recurrence = Recurrence(type = RecurrenceType.WEEKLY, daysOfWeek = listOf(today.dayOfWeek.value))
        }
        if (recurrence == null) cut(reMonthly)?.let {
            val dom = cut(reMonthDayNum)?.groupValues?.get(1)?.toIntOrNull() ?: today.dayOfMonth
            recurrence = Recurrence(type = RecurrenceType.MONTHLY, dayOfMonth = dom.coerceIn(1, 31))
        }
        if (recurrence == null && reYearly.containsMatchIn(rest)) {
            cut(reYearly)
            val d = (cut(reDateDM) ?: cut(reDateMD))?.let { dateFrom(it, today) } ?: today
            recurrence = Recurrence(type = RecurrenceType.YEARLY, monthDay = "%02d-%02d".format(d.monthValue, d.dayOfMonth))
        }

        // ---- one-off: relative ("in 20 minutes") ----
        if (recurrence == null) cut(reIn)?.let { m ->
            val n = numberOf(m.groupValues[1]).coerceAtLeast(1).toLong()
            val unit = m.groupValues[2].lowercase()
            val at = when {
                unit.startsWith("min") -> ctx.now.plusMinutes(n)
                unit.startsWith("h") -> ctx.now.plusHours(n)
                unit.startsWith("w") -> ctx.now.plusWeeks(n)
                else -> ctx.now.plusDays(n)
            }
            date = at.toLocalDate()
            time = at.toLocalTime().withSecond(0).withNano(0)
            recurrence = Recurrence(type = RecurrenceType.ONCE)
        }

        // ---- one-off: dates ----
        if (recurrence == null || recurrence?.type == RecurrenceType.ONCE) {
            if (date == null) cut(reTomorrow)?.let { date = today.plusDays(1) }
            if (date == null) cut(reToday)?.let { m ->
                date = today
                if (m.value.equals("tonight", true) && time == null) time = ctx.night
            }
            if (date == null) (cut(reDateDM) ?: cut(reDateMD))?.let { date = dateFrom(it, today) }
            if (date == null) cut(reNextDay)?.let { m ->
                val dow = dayOf(m.groupValues[1])
                var d = today.plusDays(1)
                while (d.dayOfWeek != dow) d = d.plusDays(1)
                date = d
            }
        }

        // ---- time of day ----
        if (time == null) cut(reNoon)?.let { m ->
            time = if (m.groupValues[1].equals("midnight", true)) LocalTime.MIDNIGHT else LocalTime.NOON
        }
        var pod: String? = null
        rePartOfDay.find(rest)?.let { pod = it.groupValues[1].lowercase() }
        if (time == null) cut(reTime)?.let { m -> time = timeFrom(m, pod) }
        if (time == null && pod != null) { time = partOfDay(pod!!, ctx); cut(rePartOfDay) } else if (pod != null) cut(rePartOfDay)

        // ---- end date ("until 30 June") ----
        var endDate: LocalDate? = null
        if (recurrence != null && recurrence?.type != RecurrenceType.ONCE) {
            reFromUntil.find(rest)?.let { m ->
                val tail = m.groupValues[1]
                val dm = reDateDM.find(tail) ?: reDateMD.find(tail)
                if (dm != null) { endDate = dateFrom(dm, today); rest = rest.substring(0, m.range.first) }
            }
        }

        // ---- assemble ----
        if (recurrence == null) {
            if (time == null && date == null) {
                return if (isReminder) ScheduleParse.Problem("When should I remind you? For example: \"at 7 PM\", \"tomorrow at 9\" or \"every day at 8 AM\".")
                else ScheduleParse.NotACommand
            }
            recurrence = Recurrence(type = RecurrenceType.ONCE)
        }
        val t = time ?: ctx.defaultTime
        var rec = recurrence!!.copy(time = "%02d:%02d".format(t.hour, t.minute))
        if (rec.type == RecurrenceType.ONCE) {
            var d = date ?: today
            if (date == null && ZonedDateTime.of(d, t, ctx.now.zone).isBefore(ctx.now.plusSeconds(30))) d = d.plusDays(1)
            rec = rec.copy(date = d.format(DateTimeFormatter.ISO_LOCAL_DATE))
        }
        if (rec.type == RecurrenceType.INTERVAL) rec = rec.copy(startDate = today.toString())
        endDate?.let { rec = rec.copy(endDate = it.toString()) }

        val cleaned = cleanTitle(rest)
        val title = titleOverride ?: cleaned.ifBlank { if (isAi) "AI task" else "Reminder" }.replaceFirstChar { it.uppercase() }
        return ScheduleParse.Draft(
            TaskDraft(
                title = title.take(80),
                type = if (isAi) "ai_action" else "reminder",
                aiPrompt = if (isAi) cleaned.replaceFirstChar { it.uppercase() } + "." else null,
                recurrence = rec,
                preNotifyMinutes = preNotify,
            )
        )
    }

    /** Quick check used by the chat screen before calling [parse]. */
    fun looksLikeSchedule(text: String): Boolean {
        val t = text.trim()
        if (reminderPrefix.find(t)?.range?.first == 0) return true
        if (aiPrefix.find(t)?.range?.first != 0) return false
        val l = t.lowercase()
        return listOf(reEveryN, reEveryOtherDay, reWeekdays, reWeekends, reEveryDays, reDaily, reWeekly, reMonthly, reYearly)
            .any { it.containsMatchIn(l) }
    }

    private fun cleanTitle(s: String): String {
        var t = s.replace(Regex("\\s+"), " ").trim()
        t = t.replace(Regex("^(?:to|about|that|of|for)\\s+", IC), "")
        t = t.replace(Regex("\\s+(?:at|on|in|from|every|each|and|,)$", IC), "")
        t = t.replace(Regex("\\s+,"), ",").trim().trimEnd(',', '-', ':').trim()
        return t
    }

    private fun describeOffset(n: Int, unitDays: Int) =
        if (unitDays == 7) (if (n == 1) "1 week" else "$n weeks") else (if (n == 1) "1 day" else "$n days")

    private fun partOfDay(p: String, ctx: ScheduleContext) = when (p) {
        "morning" -> ctx.morning
        "afternoon" -> ctx.afternoon
        "evening" -> ctx.evening
        else -> ctx.night
    }

    private fun timeFrom(m: MatchResult, pod: String?): LocalTime? {
        val g = m.groupValues
        val (hStr, minStr, ampmRaw) = when {
            g[1].isNotEmpty() -> Triple(g[1], g[2], g[3])
            g[4].isNotEmpty() -> Triple(g[4], "0", g[5])
            else -> Triple(g[6], "0", g[7])
        }
        var h = hStr.toIntOrNull() ?: return null
        val min = minStr.toIntOrNull() ?: 0
        if (h > 23 || min > 59) return null
        val ampm = ampmRaw.lowercase().replace(".", "")
        when {
            ampm == "pm" && h < 12 -> h += 12
            ampm == "am" && h == 12 -> h = 0
            ampm.isEmpty() || ampm.startsWith("o") -> {
                if (h in 1..11 && (pod == "evening" || pod == "night" || pod == "afternoon")) h += 12
                else if (h in 1..6 && pod == null) h += 12 // "at 5" almost always means 5 PM for reminders
            }
        }
        return LocalTime.of(h % 24, min)
    }

    private fun dateFrom(m: MatchResult, today: LocalDate): LocalDate {
        val g = m.groupValues
        val (dayStr, monStr, yearStr) = if (g[1].firstOrNull()?.isDigit() == true) Triple(g[1], g[2], g[3]) else Triple(g[2], g[1], g[3])
        val month = monthOf(monStr)
        val day = dayStr.toIntOrNull()?.coerceIn(1, 31) ?: 1
        val year = yearStr.toIntOrNull()
        return if (year != null) safeDate(year, month, day) else {
            val d = safeDate(today.year, month, day)
            if (d.isBefore(today)) safeDate(today.year + 1, month, day) else d
        }
    }

    private fun safeDate(y: Int, m: Int, d: Int): LocalDate = LocalDate.of(y, m, 1).let { it.withDayOfMonth(minOf(d, it.lengthOfMonth())) }

    private fun monthOf(s: String): Int = when (s.lowercase().take(3)) {
        "jan" -> 1; "feb" -> 2; "mar" -> 3; "apr" -> 4; "may" -> 5; "jun" -> 6
        "jul" -> 7; "aug" -> 8; "sep" -> 9; "oct" -> 10; "nov" -> 11; else -> 12
    }

    private fun dayOf(s: String): DayOfWeek = when (s.lowercase().take(3)) {
        "mon" -> DayOfWeek.MONDAY; "tue" -> DayOfWeek.TUESDAY; "wed" -> DayOfWeek.WEDNESDAY
        "thu" -> DayOfWeek.THURSDAY; "fri" -> DayOfWeek.FRIDAY; "sat" -> DayOfWeek.SATURDAY
        else -> DayOfWeek.SUNDAY
    }

    fun numberOf(s: String): Int = s.trim().lowercase().let {
        it.toIntOrNull() ?: when (it) {
            "a", "an", "one" -> 1; "two" -> 2; "three" -> 3; "four" -> 4; "five" -> 5; "six" -> 6
            "seven" -> 7; "eight" -> 8; "nine" -> 9; "ten" -> 10; "eleven" -> 11; "twelve" -> 12
            "fifteen" -> 15; "twenty" -> 20; "thirty" -> 30; "forty-five", "forty five" -> 45
            else -> 1
        }
    }
}
