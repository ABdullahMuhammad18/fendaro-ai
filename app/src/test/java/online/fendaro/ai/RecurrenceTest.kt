package online.fendaro.ai

import online.fendaro.ai.domain.IntervalUnit
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.domain.Schedules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class RecurrenceTest {
    private val zone = "Asia/Karachi"
    private val z = ZoneId.of(zone)
    private val now = ZonedDateTime.of(2026, 12, 15, 12, 8, 0, 0, z)

    @Test fun monthly31ClampsToShortMonths() {
        val r = Recurrence(RecurrenceType.MONTHLY, "09:00", dayOfMonth = 31)
        assertEquals(LocalDate.of(2027, 2, 28), Schedules.next(r, zone, ZonedDateTime.of(2027, 2, 1, 0, 0, 0, 0, z).toInstant())!!.atZone(z).toLocalDate())
        assertEquals(LocalDate.of(2027, 4, 30), Schedules.next(r, zone, ZonedDateTime.of(2027, 4, 1, 0, 0, 0, 0, z).toInstant())!!.atZone(z).toLocalDate())
    }

    @Test fun leapDayBirthday() {
        val r = Recurrence(RecurrenceType.YEARLY, "09:00", monthDay = "02-29")
        assertEquals(LocalDate.of(2027, 2, 28), Schedules.next(r, zone, ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, z).toInstant())!!.atZone(z).toLocalDate())
        assertEquals(LocalDate.of(2028, 2, 29), Schedules.next(r, zone, ZonedDateTime.of(2028, 1, 1, 0, 0, 0, 0, z).toInstant())!!.atZone(z).toLocalDate())
    }

    @Test fun startAndEndDates() {
        assertNull(Schedules.next(Recurrence(RecurrenceType.DAILY, "09:00", endDate = "2026-12-14"), zone, now.toInstant()))
        assertEquals(LocalDate.of(2027, 1, 5), Schedules.next(Recurrence(RecurrenceType.DAILY, "09:00", startDate = "2027-01-05"), zone, now.toInstant())!!.atZone(z).toLocalDate())
        // last allowed day still fires
        assertEquals(LocalDate.of(2026, 12, 15), Schedules.next(Recurrence(RecurrenceType.DAILY, "20:00", endDate = "2026-12-15"), zone, now.toInstant())!!.atZone(z).toLocalDate())
    }

    @Test fun onceInThePastHasNoNext() {
        assertNull(Schedules.next(Recurrence(RecurrenceType.ONCE, "09:00", date = "2026-12-15"), zone, now.toInstant()))
    }

    @Test fun intervals() {
        val every3 = Recurrence(RecurrenceType.INTERVAL, "08:00", interval = 3, intervalUnit = IntervalUnit.DAYS, startDate = "2026-12-01")
        assertEquals(LocalDate.of(2026, 12, 16), Schedules.next(every3, zone, now.toInstant())!!.atZone(z).toLocalDate())
        val every2h = Recurrence(RecurrenceType.INTERVAL, "08:00", interval = 2, intervalUnit = IntervalUnit.HOURS, startDate = "2026-12-15")
        assertEquals(LocalTime.of(14, 0), Schedules.next(every2h, zone, now.toInstant())!!.atZone(z).toLocalTime())
    }

    @Test fun weeklyWrapsToNextWeek() {
        val r = Recurrence(RecurrenceType.WEEKLY, "09:00", daysOfWeek = listOf(2)) // Tuesday 09:00, it's Tuesday 12:08
        assertEquals(LocalDate.of(2026, 12, 22), Schedules.next(r, zone, now.toInstant())!!.atZone(z).toLocalDate())
    }

    @Test fun skipNextSkipsExactlyOne() {
        val r = Recurrence(RecurrenceType.DAILY, "19:00")
        val first = Schedules.next(r, zone, now.toInstant())!!
        val skipped = Schedules.nextRespectingSkip(r, zone, now.toInstant(), first.toEpochMilli())!!
        assertEquals(LocalDate.of(2026, 12, 16), skipped.atZone(z).toLocalDate())
    }

    @Test fun dstKeepsWallClock() {
        val ny = ZoneId.of("America/New_York")
        val r = Recurrence(RecurrenceType.DAILY, "07:30")
        val n = Schedules.next(r, "America/New_York", ZonedDateTime.of(2027, 3, 14, 8, 0, 0, 0, ny).toInstant())!!.atZone(ny)
        assertEquals(LocalTime.of(7, 30), n.toLocalTime())
    }

    @Test fun quietHours() {
        assertTrue(Schedules.inQuietHours(ZonedDateTime.of(2026, 12, 15, 23, 30, 0, 0, z).toInstant(), zone, "23:00", "07:00"))
        assertTrue(Schedules.inQuietHours(ZonedDateTime.of(2026, 12, 16, 6, 59, 0, 0, z).toInstant(), zone, "23:00", "07:00"))
        assertFalse(Schedules.inQuietHours(ZonedDateTime.of(2026, 12, 15, 12, 0, 0, 0, z).toInstant(), zone, "23:00", "07:00"))
    }

    @Test fun describe() {
        assertEquals("Every weekday at 7:30 PM", Recurrence(RecurrenceType.WEEKLY, "19:30", daysOfWeek = listOf(1, 2, 3, 4, 5)).describe())
        assertEquals("Every day at 7:00 AM", Recurrence(RecurrenceType.DAILY, "07:00").describe())
    }

    @Test fun encodeDecodeRoundTrip() {
        val r = Recurrence(RecurrenceType.WEEKLY, "18:00", daysOfWeek = listOf(1, 3, 5), endDate = "2027-06-30")
        assertEquals(r, Recurrence.decode(r.encode()))
    }
}
