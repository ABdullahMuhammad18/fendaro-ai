package online.fendaro.ai

import online.fendaro.ai.domain.IntervalUnit
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.domain.ScheduleContext
import online.fendaro.ai.domain.ScheduleParse
import online.fendaro.ai.domain.ScheduleParser
import online.fendaro.ai.domain.Schedules
import online.fendaro.ai.domain.TaskDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.MonthDay
import java.time.ZoneId
import java.time.ZonedDateTime

/** The natural-language commands from the product spec, parsed at Tue 15 Dec 2026 12:08 in Asia/Karachi. */
class ScheduleParserTest {
    private val zone = "Asia/Karachi"
    private val z = ZoneId.of(zone)
    private val now = ZonedDateTime.of(2026, 12, 15, 12, 8, 0, 0, z)
    private val ctx = ScheduleContext(now = now, birthday = MonthDay.of(7, 16))

    private fun draft(s: String): TaskDraft = (ScheduleParser.parse(s, ctx) as ScheduleParse.Draft).draft
    private fun next(d: TaskDraft) = Schedules.next(d.recurrence, zone, now.toInstant())!!.atZone(z)
    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int) = ZonedDateTime.of(y, m, d, h, min, 0, 0, z)

    @Test fun studyEveryDay() {
        val d = draft("Remind me to study every day at 7:30 PM.")
        assertEquals(RecurrenceType.DAILY, d.recurrence.type)
        assertEquals("19:30", d.recurrence.time)
        assertEquals("Study", d.title)
        assertEquals("reminder", d.type)
        assertEquals(at(2026, 12, 15, 19, 30), next(d))
    }

    @Test fun birthdayOneWeekBefore() {
        val d = draft("Remind me about my birthday one week before.")
        assertEquals(RecurrenceType.YEARLY, d.recurrence.type)
        assertEquals("07-09", d.recurrence.monthDay)
        assertEquals(at(2027, 7, 9, 9, 0), next(d))
    }

    @Test fun birthdayUnknownIsAProblem() {
        assertTrue(ScheduleParser.parse("Remind me about my birthday one week before", ctx.copy(birthday = null)) is ScheduleParse.Problem)
    }

    @Test fun mathsQuestionsEveryEvening() {
        val d = draft("Ask me five maths questions every evening.")
        assertEquals("ai_action", d.type)
        assertEquals(RecurrenceType.DAILY, d.recurrence.type)
        assertEquals("19:00", d.recurrence.time)
        assertEquals("Ask me five maths questions.", d.aiPrompt)
    }

    @Test fun weeklyStudyPlanSunday() {
        val d = draft("Prepare my weekly study plan every Sunday.")
        assertEquals("ai_action", d.type)
        assertEquals(listOf(7), d.recurrence.daysOfWeek)
        assertEquals("Prepare my weekly study plan", d.title)
        assertEquals(at(2026, 12, 20, 9, 0), next(d))
    }

    @Test fun walkEveryMorning() {
        val d = draft("Remind me to walk for 30 minutes every morning.")
        assertEquals(RecurrenceType.DAILY, d.recurrence.type)
        assertEquals("07:00", d.recurrence.time)
        assertEquals("Walk for 30 minutes", d.title)
        assertEquals(at(2026, 12, 16, 7, 0), next(d))
    }

    @Test fun reviewGoalsFriday() {
        val d = draft("Review my goals every Friday.")
        assertEquals("ai_action", d.type)
        assertEquals(listOf(5), d.recurrence.daysOfWeek)
    }

    @Test fun sleepAt11pm() {
        val d = draft("Remind me to sleep at 11 PM.")
        assertEquals(RecurrenceType.ONCE, d.recurrence.type)
        assertEquals("23:00", d.recurrence.time)
        assertEquals("2026-12-15", d.recurrence.date)
        assertEquals("Sleep", d.title)
    }

    @Test fun moreVariants() {
        draft("remind me to call mom on Friday at 5").let {
            assertEquals("2026-12-18", it.recurrence.date); assertEquals("17:00", it.recurrence.time); assertEquals("Call mom", it.title)
        }
        draft("Remind me to drink water every 2 hours").let {
            assertEquals(RecurrenceType.INTERVAL, it.recurrence.type); assertEquals(IntervalUnit.HOURS, it.recurrence.intervalUnit); assertEquals("Drink water", it.title)
        }
        draft("remind me in 20 minutes to check the oven").let { assertEquals("12:28", it.recurrence.time); assertEquals("Check the oven", it.title) }
        draft("Remind me to pay rent on the 1st every month at 10am").let { assertEquals(1, it.recurrence.dayOfMonth); assertEquals("10:00", it.recurrence.time) }
        draft("Remind me to go to the gym every Monday, Wednesday and Friday at 6 pm").let { assertEquals(listOf(1, 3, 5), it.recurrence.daysOfWeek) }
        draft("remind me to submit the form on 3 January").let { assertEquals("2027-01-03", it.recurrence.date) }
        draft("remind me to revise tomorrow at 8:15 am").let { assertEquals("2026-12-16", it.recurrence.date); assertEquals("08:15", it.recurrence.time) }
    }

    @Test fun nonCommands() {
        assertTrue(ScheduleParser.parse("remind me to buy milk", ctx) is ScheduleParse.Problem)
        assertTrue(ScheduleParser.parse("what is the capital of France", ctx) is ScheduleParse.NotACommand)
        assertFalse(ScheduleParser.looksLikeSchedule("Make a presentation about photosynthesis"))
        assertTrue(ScheduleParser.looksLikeSchedule("Ask me five maths questions every evening"))
        assertNotNull(ScheduleParser.parse("Remind me to study every day at 7:30 PM", ctx) as? ScheduleParse.Draft)
    }
}
