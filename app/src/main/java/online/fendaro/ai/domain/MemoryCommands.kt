package online.fendaro.ai.domain

import java.time.LocalDate
import java.time.MonthDay

/** Natural-language memory commands handled locally (never sent to a model). */
sealed interface MemoryCommand {
    /** "Remember that …". */
    data class Save(val fact: String, val category: String, val key: String?, val sensitiveReason: String?) : MemoryCommand
    /** "Forget my birthday" / "forget that I study every evening". */
    data class Forget(val query: String) : MemoryCommand
    data object ShowAll : MemoryCommand
    data object DontRememberConversation : MemoryCommand
    data object RememberConversationAgain : MemoryCommand
    /** "Update my age" (recalculate) or "my age is 19" (set). */
    data class UpdateAge(val newAge: Int?) : MemoryCommand
    data class SetHabitReminders(val enabled: Boolean) : MemoryCommand
    data class SetMemoryEnabled(val enabled: Boolean) : MemoryCommand
}

/** A birthday mentioned in a "remember" fact, so the profile can be updated too. */
data class BirthdayFact(val monthDay: MonthDay, val year: Int?)

object MemoryCommandParser {
    private val IC = RegexOption.IGNORE_CASE

    private val reRemember = Regex("^(?:please\\s+)?(?:remember|note|save|keep in mind|don'?t forget)\\s+(?:that\\s+)?(.+)$", IC)
    private val reForget = Regex("^(?:please\\s+)?forget\\s+(?:about\\s+|that\\s+|the\\s+fact\\s+that\\s+)?(.+)$", IC)
    private val reForgetMemory = Regex("^(?:please\\s+)?(?:delete|remove|erase)\\s+(?:the\\s+)?memor(?:y|ies)\\s+(?:about|of|that)\\s+(.+)$|^(?:please\\s+)?(?:delete|remove|erase)\\s+(.+?)\\s+from\\s+(?:your\\s+)?memory$", IC)
    private val reShow = Regex("^(?:what\\s+do\\s+you\\s+(?:remember|know)\\s+about\\s+me|what\\s+have\\s+you\\s+(?:saved|remembered)(?:\\s+about\\s+me)?|show\\s+(?:me\\s+)?(?:my\\s+)?memor(?:y|ies)|list\\s+(?:my\\s+)?memor(?:y|ies))\\??$", IC)
    private val reNoRemember = Regex("^(?:please\\s+)?(?:do\\s+not|don'?t|never)\\s+(?:remember|save|store)\\s+(?:this|the)\\s+(?:conversation|chat)|^forget\\s+(?:this|the\\s+current)\\s+(?:conversation|chat)\\b|^(?:make\\s+this\\s+(?:chat|conversation)\\s+private|private\\s+mode\\s+on)", IC)
    private val reRememberAgain = Regex("^(?:you\\s+can\\s+remember\\s+this\\s+(?:conversation|chat)(?:\\s+again)?|private\\s+mode\\s+off)", IC)
    private val reUpdateAge = Regex("^(?:please\\s+)?(?:update|recalculate|refresh|fix)\\s+my\\s+age(?:\\s+to\\s+(\\d{1,3}))?", IC)
    private val reSetAge = Regex("^(?:my\\s+age\\s+is|i\\s+am|i'?m)\\s+(\\d{1,3})(?:\\s+years?\\s+old)?\\s*(?:now)?$", IC)
    private val reStopHabits = Regex("^(?:please\\s+)?(?:stop|don'?t|do\\s+not)\\s+(?:using|use)\\s+my\\s+habits?\\s+(?:for|in)\\s+reminders?", IC)
    private val reStartHabits = Regex("^(?:please\\s+)?(?:start|resume)\\s+using\\s+my\\s+habits?\\s+(?:for|in)\\s+reminders?|^use\\s+my\\s+habits?\\s+(?:for|in)\\s+reminders?", IC)
    private val reMemoryOff = Regex("^(?:turn|switch)\\s+off\\s+(?:your\\s+)?memory|^disable\\s+memory|^stop\\s+remembering(?:\\s+things)?(?:\\s+about\\s+me)?$", IC)
    private val reMemoryOn = Regex("^(?:turn|switch)\\s+on\\s+(?:your\\s+)?memory|^enable\\s+memory", IC)

    fun parse(raw: String): MemoryCommand? {
        val t = raw.trim().trimEnd('.', '!').trim()
        if (t.isEmpty()) return null
        if (reShow.matches(t)) return MemoryCommand.ShowAll
        if (reNoRemember.containsMatchIn(t)) return MemoryCommand.DontRememberConversation
        if (reRememberAgain.containsMatchIn(t)) return MemoryCommand.RememberConversationAgain
        if (reStopHabits.containsMatchIn(t)) return MemoryCommand.SetHabitReminders(false)
        if (reStartHabits.containsMatchIn(t)) return MemoryCommand.SetHabitReminders(true)
        if (reMemoryOff.containsMatchIn(t)) return MemoryCommand.SetMemoryEnabled(false)
        if (reMemoryOn.containsMatchIn(t)) return MemoryCommand.SetMemoryEnabled(true)
        reUpdateAge.find(t)?.let { return MemoryCommand.UpdateAge(it.groupValues[1].toIntOrNull()) }
        reSetAge.matchEntire(t)?.let { m -> m.groupValues[1].toIntOrNull()?.takeIf { it in 3..120 }?.let { return MemoryCommand.UpdateAge(it) } }

        reRemember.matchEntire(t)?.let { m ->
            val fact = m.groupValues[1].trim().trimEnd('.')
            // "remember to buy milk" is a reminder request, not a memory.
            if (fact.lowercase().startsWith("to ")) return null
            if (fact.length < 3) return null
            return MemoryCommand.Save(
                fact = fact.replaceFirstChar { it.uppercase() },
                category = categorize(fact),
                key = keyFor(fact),
                sensitiveReason = SensitiveDetector.reason(fact),
            )
        }
        reForgetMemory.matchEntire(t)?.let { m ->
            return MemoryCommand.Forget((m.groupValues[1].ifBlank { m.groupValues[2] }).trim())
        }
        reForget.matchEntire(t)?.let { m ->
            val q = m.groupValues[1].trim().trimEnd('.')
            if (q.equals("it", true) || q.equals("this", true)) return null
            return MemoryCommand.Forget(q)
        }
        return null
    }

    fun categorize(fact: String): String {
        val l = fact.lowercase()
        return when {
            Regex("\\b(birthday|born|name|age|live in|from)\\b").containsMatchIn(l) -> "Personal"
            Regex("\\b(goal|want to|plan to|aim|target|dream)\\b").containsMatchIn(l) -> "Goals"
            Regex("\\b(study|studying|exam|test|subject|course|class|university|school|net|nust|revise)\\b").containsMatchIn(l) -> "Study"
            Regex("\\b(work|job|business|client|company|office|startup|agency)\\b").containsMatchIn(l) -> "Work"
            Regex("\\b(every|usually|always|habit|daily|each (day|morning|evening))\\b").containsMatchIn(l) -> "Habits"
            Regex("\\b(wake|sleep|routine|morning|evening|night)\\b").containsMatchIn(l) -> "Routine"
            Regex("\\b(prefer|like|love|hate|dislike|favourite|favorite)\\b").containsMatchIn(l) -> "Preferences"
            Regex("\\b(project|building|working on)\\b").containsMatchIn(l) -> "Projects"
            Regex("\\b(my (mother|father|mom|dad|brother|sister|friend|wife|husband|son|daughter|teacher|boss|manager))\\b").containsMatchIn(l) -> "People"
            else -> "Other"
        }
    }

    /** Stable keys let a new statement replace an old one ("my birthday is …" twice). */
    fun keyFor(fact: String): String? {
        val l = fact.lowercase()
        return when {
            Regex("\\bmy\\s+birthday\\b|\\bi\\s+was\\s+born\\b").containsMatchIn(l) -> "birthday"
            Regex("\\bmy\\s+(full\\s+)?name\\s+is\\b|\\bcall\\s+me\\b").containsMatchIn(l) -> "name"
            Regex("\\bi\\s+(?:wake|get)\\s+up\\b").containsMatchIn(l) -> "wake_time"
            Regex("\\bi\\s+(?:sleep|go\\s+to\\s+bed)\\b").containsMatchIn(l) -> "sleep_time"
            Regex("\\bi\\s+live\\s+in\\b").containsMatchIn(l) -> "location"
            else -> null
        }
    }

    private val months = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")

    /** Extracts a birthday from text like "my birthday is 16 July" or "I was born on 16 July 2007". */
    fun birthdayIn(fact: String): BirthdayFact? {
        val l = fact.lowercase()
        if (!Regex("birthday|born").containsMatchIn(l)) return null
        val mon = "(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)"
        val dm = Regex("(\\d{1,2})(?:st|nd|rd|th)?\\s+(?:of\\s+)?$mon(?:,?\\s+(\\d{4}))?").find(l)
        val md = Regex("$mon\\s+(\\d{1,2})(?:st|nd|rd|th)?(?:,?\\s+(\\d{4}))?").find(l)
        val iso = Regex("(\\d{4})-(\\d{2})-(\\d{2})").find(l)
        val numeric = Regex("(\\d{1,2})[/.-](\\d{1,2})[/.-](\\d{4})").find(l) // dd/mm/yyyy (Pakistan/UK order)
        return runCatching {
            when {
                iso != null -> BirthdayFact(MonthDay.of(iso.groupValues[2].toInt(), iso.groupValues[3].toInt()), iso.groupValues[1].toInt())
                dm != null -> BirthdayFact(MonthDay.of(monthIndex(dm.groupValues[2]), dm.groupValues[1].toInt()), dm.groupValues[3].toIntOrNull())
                md != null -> BirthdayFact(MonthDay.of(monthIndex(md.groupValues[1]), md.groupValues[2].toInt()), md.groupValues[3].toIntOrNull())
                numeric != null -> BirthdayFact(MonthDay.of(numeric.groupValues[2].toInt(), numeric.groupValues[1].toInt()), numeric.groupValues[3].toInt())
                else -> null
            }
        }.getOrNull()?.takeIf { it.year == null || it.year in 1900..LocalDate.now().year }
    }

    private fun monthIndex(s: String) = months.indexOfFirst { it.startsWith(s.take(3)) } + 1
}

/** Flags facts that deserve an explicit "are you sure?" before being stored. */
object SensitiveDetector {
    private val rules: List<Pair<String, Regex>> = listOf(
        "health information" to Regex("\\b(diagnos\\w*|disease|illness|medication|medicine|pills?|therapy|therapist|depress\\w*|anxiety|adhd|diabet\\w*|pregnan\\w*|allerg\\w*|surgery|hospital|blood\\s+(pressure|sugar)|mental\\s+health|disorder)\\b", RegexOption.IGNORE_CASE),
        "financial information" to Regex("\\b(salary|income|bank|account\\s+number|iban|credit\\s+card|debit\\s+card|loan|debt|net\\s+worth|savings|payoneer|card\\s+number)\\b", RegexOption.IGNORE_CASE),
        "a password or secret" to Regex("\\b(password|passcode|pin\\s+(code|number)?|otp|api\\s+key|secret|token|seed\\s+phrase|private\\s+key)\\b", RegexOption.IGNORE_CASE),
        "an ID number" to Regex("\\b(cnic|passport|national\\s+id|id\\s+card|licen[cs]e\\s+number|social\\s+security|nic\\s+number)\\b|\\b\\d{5}-\\d{7}-\\d\\b", RegexOption.IGNORE_CASE),
        "religious or political views" to Regex("\\b(religion|religious|sect|political|party\\s+member|vote\\s+for)\\b", RegexOption.IGNORE_CASE),
        "sexuality or relationship details" to Regex("\\b(sexual\\w*|gay|lesbian|bisexual|girlfriend|boyfriend|dating)\\b", RegexOption.IGNORE_CASE),
        "an exact address or phone number" to Regex("\\b(house\\s+(no|number)|street\\s+\\d|my\\s+address|phone\\s+number|mobile\\s+number)\\b|\\+?\\d[\\d\\s-]{9,}\\d", RegexOption.IGNORE_CASE),
    )

    fun reason(text: String): String? = rules.firstOrNull { it.second.containsMatchIn(text) }?.first
}
