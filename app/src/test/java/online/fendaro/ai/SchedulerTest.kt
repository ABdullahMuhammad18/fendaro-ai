package online.fendaro.ai

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import online.fendaro.ai.core.PlainCipher
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.RunStatus
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskTypes
import online.fendaro.ai.data.prefs.SettingsRepository
import online.fendaro.ai.data.repo.TaskRepository
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.domain.Schedules
import online.fendaro.ai.tasks.NotificationHelper
import online.fendaro.ai.tasks.TaskScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * End-to-end scheduling tests on Robolectric: real Room database, real AlarmManager
 * shadow, real notifications shadow — the same TaskScheduler code the app runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SchedulerTest {
    private lateinit var ctx: Context
    private lateinit var db: AppDatabase
    private lateinit var settings: SettingsRepository
    private lateinit var scheduler: TaskScheduler
    private lateinit var tasks: TaskRepository
    private lateinit var am: AlarmManager
    private val zone = ZoneId.systemDefault().id

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        shadowOf(ctx as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WorkManagerTestInitHelper.initializeTestWorkManager(ctx, Configuration.Builder().build())
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).allowMainThreadQueries().build()
        settings = SettingsRepository(ctx, PlainCipher, CoroutineScope(Dispatchers.Unconfined))
        val notifier = NotificationHelper(ctx).also { it.createChannels() }
        scheduler = TaskScheduler(ctx, db, settings, notifier)
        tasks = TaskRepository(db, scheduler)
        am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    }

    @After fun tearDown() = db.close()

    private fun daily(time: String) = TaskEntity(title = "Study", schedule = Recurrence(RecurrenceType.DAILY, time).encode(), timeZone = zone)

    @Test fun savingADailyTaskSetsAnExactAlarm() = runBlocking {
        val t = tasks.save(daily("19:30"))
        val expected = Schedules.next(Recurrence(RecurrenceType.DAILY, "19:30"), zone, Instant.now())!!.toEpochMilli()
        assertEquals(expected, t.nextRunAt)
        val alarm = shadowOf(am).scheduledAlarms.firstOrNull { it.triggerAtTime == expected }
        assertNotNull("exact alarm at next 19:30", alarm)
    }

    @Test fun firingARemindernotifiesRecordsHistoryAndReschedules() = runBlocking {
        val t = tasks.save(daily("19:30"))
        val due = t.nextRunAt!!
        scheduler.onAlarm(t.id, TaskScheduler.KIND_MAIN, due)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue("reminder notification posted", shadowOf(nm).allNotifications.any { it.extras.getString("android.title") == "Study" })
        val runs = db.tasks().observeRuns(t.id).first()
        assertEquals(RunStatus.FIRED, runs.single().status)
        val after = db.tasks().get(t.id)!!
        assertEquals(due + 24 * 3600_000L, after.nextRunAt)
        // duplicate delivery of the same alarm is ignored
        scheduler.onAlarm(t.id, TaskScheduler.KIND_MAIN, due)
        assertEquals(1, db.tasks().observeRuns(t.id).first().size)
    }

    @Test fun oneTimeTaskDisablesAfterFiring() = runBlocking {
        val at = ZonedDateTime.now(ZoneId.of(zone)).plusHours(2)
        val t = tasks.save(TaskEntity(title = "Sleep", schedule = Recurrence(RecurrenceType.ONCE, "%02d:%02d".format(at.hour, at.minute), date = at.toLocalDate().toString()).encode(), timeZone = zone))
        scheduler.onAlarm(t.id, TaskScheduler.KIND_MAIN, t.nextRunAt!!)
        val after = db.tasks().get(t.id)!!
        assertFalse(after.enabled); assertNull(after.nextRunAt)
    }

    @Test fun missedWhilePhoneWasOffIsRecordedAndRescheduled() = runBlocking {
        val t = tasks.save(daily("19:30"))
        val past = System.currentTimeMillis() - 2 * 3600_000L
        db.tasks().update(db.tasks().get(t.id)!!.copy(nextRunAt = past))
        shadowOf(am).scheduledAlarms.toList().forEach { a -> a.operation?.let { am.cancel(it) } } // a reboot clears alarms
        scheduler.rescheduleAll("boot")
        val runs = db.tasks().observeRuns(t.id).first()
        assertEquals(RunStatus.MISSED, runs.single().status)
        val after = db.tasks().get(t.id)!!
        assertTrue(after.nextRunAt!! > System.currentTimeMillis())
        assertTrue(shadowOf(am).scheduledAlarms.any { it.triggerAtTime == after.nextRunAt })
    }

    @Test fun rebootRearmsUpcomingAlarms() = runBlocking {
        val t = tasks.save(daily("07:00"))
        shadowOf(am).scheduledAlarms.toList().forEach { a -> a.operation?.let { am.cancel(it) } }
        assertTrue(shadowOf(am).scheduledAlarms.isEmpty())
        scheduler.rescheduleAll("boot")
        assertTrue(shadowOf(am).scheduledAlarms.any { it.triggerAtTime == t.nextRunAt })
        assertTrue(db.tasks().observeRuns(t.id).first().isEmpty())
    }

    @Test fun skipNextMovesToFollowingOccurrence() = runBlocking {
        val t = tasks.save(daily("19:30"))
        val first = t.nextRunAt!!
        val after = tasks.skipNext(t.id)!!
        assertEquals(first + 24 * 3600_000L, after.nextRunAt)
        assertEquals(RunStatus.SKIPPED, db.tasks().observeRuns(t.id).first().single().status)
    }

    @Test fun disablingCancelsAlarms() = runBlocking {
        val t = tasks.save(daily("19:30"))
        tasks.setEnabled(t.id, false)
        assertNull(db.tasks().get(t.id)!!.nextRunAt)
        assertFalse(shadowOf(am).scheduledAlarms.any { it.triggerAtTime == t.nextRunAt })
    }

    @Test fun headsUpAlarmIsSetBeforeTheTask() = runBlocking {
        val t = tasks.save(daily("19:30").copy(preNotifyMinutes = 10))
        val pre = t.nextRunAt!! - 10 * 60_000L
        if (pre > System.currentTimeMillis()) assertTrue(shadowOf(am).scheduledAlarms.any { it.triggerAtTime == pre })
    }

    @Test fun aiTaskFiringStartsARun() = runBlocking {
        val t = tasks.save(daily("19:00").copy(type = TaskTypes.AI_ACTION, aiPrompt = "Ask me five maths questions"))
        scheduler.onAlarm(t.id, TaskScheduler.KIND_MAIN, t.nextRunAt!!)
        assertEquals(RunStatus.RUNNING, db.tasks().observeRuns(t.id).first().single().status)
    }

    @Test fun quietHoursPostSilently() = runBlocking {
        settings.update { it.copy(quietHoursEnabled = true, quietStart = "00:00", quietEnd = "23:59") }
        val t = tasks.save(daily("19:30"))
        scheduler.onAlarm(t.id, TaskScheduler.KIND_MAIN, t.nextRunAt!!)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val n = shadowOf(nm).allNotifications.first { it.extras.getString("android.title") == "Study" }
        assertEquals(NotificationHelper.CH_SILENT, n.channelId)
    }
}
