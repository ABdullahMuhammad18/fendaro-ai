package online.fendaro.ai.tasks

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import online.fendaro.ai.FendaroApp
import online.fendaro.ai.MainActivity
import online.fendaro.ai.R
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.RunStatus
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskRunEntity
import online.fendaro.ai.data.db.TaskTypes
import online.fendaro.ai.data.prefs.SettingsRepository
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.domain.Schedules
import java.time.Instant

/**
 * Turns tasks into AlarmManager alarms and handles what happens when they fire.
 * Exact alarms (setExactAndAllowWhileIdle / setAlarmClock) are used so reminders fire on
 * time even in Doze; WorkManager runs scheduled AI actions. Alarms are rebuilt after
 * reboot, app update, time or time-zone change (see [BootReceiver]).
 */
class TaskScheduler(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val notifier: NotificationHelper,
) {
    private val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val dao get() = db.tasks()
    /** Boot, app start and alarms can arrive together; process them one at a time. */
    private val lock = Mutex()

    fun canExact(): Boolean = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()

    fun isIgnoringBatteryOptimizations(): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    /** Computes the next run of [task] after [after], stores it and sets its alarms. */
    suspend fun reschedule(task: TaskEntity, after: Instant = Instant.now()): TaskEntity {
        cancelAlarms(task.id)
        if (!task.enabled) {
            val t = task.copy(nextRunAt = null)
            dao.update(t)
            return t
        }
        val rec = Recurrence.decode(task.schedule)
        val next = Schedules.next(rec, task.timeZone, after)?.toEpochMilli()
        val updated = task.copy(nextRunAt = next, updatedAt = System.currentTimeMillis())
        dao.update(updated)
        if (next != null) {
            setAlarm(updated.id, next, KIND_MAIN, alarmClock = updated.sound == "alarm")
            if (updated.preNotifyMinutes > 0) {
                val pre = next - updated.preNotifyMinutes * 60_000L
                if (pre > System.currentTimeMillis()) setAlarm(updated.id, pre, KIND_HEADS_UP, alarmClock = false, scheduledAt = next)
            }
        }
        return updated
    }

    private fun pending(taskId: Long, kind: Int, scheduledAt: Long, create: Boolean): PendingIntent? {
        val intent = Intent(context, AlarmReceiver::class.java)
            .setAction(ACTION_ALARM)
            .setData(Uri.parse("fendaro-alarm://$taskId/$kind")) // makes each PendingIntent unique
            .putExtra(NotificationHelper.EXTRA_TASK_ID, taskId)
            .putExtra(EXTRA_KIND, kind)
            .putExtra(EXTRA_SCHEDULED, scheduledAt)
        val flags = PendingIntent.FLAG_IMMUTABLE or (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(context, (taskId * 4 + kind).toInt(), intent, flags)
    }

    private fun setAlarm(taskId: Long, at: Long, kind: Int, alarmClock: Boolean, scheduledAt: Long = at) {
        val pi = pending(taskId, kind, scheduledAt, true) ?: return
        try {
            when {
                alarmClock && canExact() -> {
                    val show = PendingIntent.getActivity(
                        context, (taskId * 4 + 3).toInt(),
                        Intent(Intent.ACTION_VIEW, Uri.parse("fendaro://task/$taskId"), context, MainActivity::class.java),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi)
                }
                canExact() -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
                else -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) // may be a few minutes late
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun cancelAlarms(taskId: Long) {
        for (k in listOf(KIND_MAIN, KIND_HEADS_UP, KIND_SNOOZE)) {
            pending(taskId, k, 0, false)?.let { am.cancel(it); it.cancel() }
        }
    }

    /** Re-creates every alarm and records occurrences missed while the phone was off. */
    suspend fun rescheduleAll(reason: String) = lock.withLock {
        val now = System.currentTimeMillis()
        Log.i("TaskScheduler", "rescheduleAll($reason)")
        for (t in dao.all()) {
            if (!t.enabled) { cancelAlarms(t.id); continue }
            val due = t.nextRunAt
            if (due != null && due < now - GRACE_MS && dao.runFor(t.id, due) == null) {
                handleMissed(t, due, now)
                val fresh = dao.get(t.id) ?: continue
                if (Recurrence.decode(fresh.schedule).type == RecurrenceType.ONCE) {
                    dao.update(fresh.copy(enabled = false, nextRunAt = null)); cancelAlarms(fresh.id)
                } else reschedule(fresh, Instant.ofEpochMilli(now))
            } else if (due != null && due >= now - GRACE_MS) {
                // Still upcoming (or just due): re-arm the same occurrence.
                reschedule(t, Instant.ofEpochMilli(minOf(due - 1, now)))
            } else reschedule(t, Instant.ofEpochMilli(now))
        }
    }

    private suspend fun handleMissed(t: TaskEntity, due: Long, now: Long) {
        val ageMs = now - due
        if (t.type == TaskTypes.AI_ACTION && ageMs < 6 * 3_600_000L) {
            // Catch up recent AI tasks (e.g. phone was restarted) instead of dropping them.
            val runId = dao.insertRun(TaskRunEntity(taskId = t.id, scheduledAt = due, status = RunStatus.RUNNING, result = "Started late (missed while the phone was off)"))
            enqueueAiTask(t, runId)
        } else {
            dao.insertRun(TaskRunEntity(taskId = t.id, scheduledAt = due, status = RunStatus.MISSED))
            if (ageMs < 24 * 3_600_000L && t.type == TaskTypes.REMINDER) notifier.showReminder(t, -1, quiet = false, missed = true)
        }
        dao.update(t.copy(lastRunAt = due))
    }

    /** Called by [AlarmReceiver]. */
    suspend fun onAlarm(taskId: Long, kind: Int, scheduledAt: Long) = lock.withLock { onAlarmLocked(taskId, kind, scheduledAt) }

    private suspend fun onAlarmLocked(taskId: Long, kind: Int, scheduledAt: Long) {
        val task = dao.get(taskId) ?: return
        if (!task.enabled) return
        when (kind) {
            KIND_HEADS_UP -> notifier.showHeadsUp(task, task.preNotifyMinutes)
            KIND_SNOOZE -> {
                val s = settings.current()
                val quiet = s.quietHoursEnabled && Schedules.inQuietHours(Instant.now(), task.timeZone, s.quietStart, s.quietEnd)
                notifier.showReminder(task, -1, quiet)
            }
            else -> {
                if (dao.runFor(taskId, scheduledAt) != null) return // already handled (duplicate delivery)
                val s = settings.current()
                val quiet = s.quietHoursEnabled && Schedules.inQuietHours(Instant.now(), task.timeZone, s.quietStart, s.quietEnd)
                if (task.type == TaskTypes.AI_ACTION) {
                    val runId = dao.insertRun(TaskRunEntity(taskId = taskId, scheduledAt = scheduledAt, status = RunStatus.RUNNING))
                    enqueueAiTask(task, runId)
                } else {
                    val runId = dao.insertRun(TaskRunEntity(taskId = taskId, scheduledAt = scheduledAt, status = RunStatus.FIRED))
                    notifier.showReminder(task, runId, quiet)
                }
                val fired = task.copy(lastRunAt = scheduledAt)
                if (Recurrence.decode(task.schedule).type == RecurrenceType.ONCE) {
                    dao.update(fired.copy(enabled = false, nextRunAt = null))
                    cancelAlarms(taskId)
                } else {
                    reschedule(fired, Instant.ofEpochMilli(maxOf(scheduledAt, System.currentTimeMillis())))
                }
            }
        }
    }

    fun enqueueAiTask(task: TaskEntity, runId: Long) {
        val c = Constraints.Builder()
            .setRequiredNetworkType(if (task.requiresInternet) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED)
            .build()
        val req = OneTimeWorkRequestBuilder<AiTaskWorker>()
            .setInputData(workDataOf(NotificationHelper.EXTRA_TASK_ID to task.id, NotificationHelper.EXTRA_RUN_ID to runId))
            .setConstraints(c)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("ai-task-${task.id}-$runId", ExistingWorkPolicy.KEEP, req)
    }

    suspend fun snooze(taskId: Long, runId: Long, minutes: Int = 10) {
        notifier.cancelReminder(taskId)
        if (runId > 0) dao.getRun(runId)?.let { dao.updateRun(it.copy(status = RunStatus.SNOOZED)) }
        val at = System.currentTimeMillis() + minutes * 60_000L
        setAlarm(taskId, at, KIND_SNOOZE, alarmClock = false)
    }

    suspend fun markDone(taskId: Long, runId: Long) {
        notifier.cancelReminder(taskId)
        if (runId > 0) dao.getRun(runId)?.let { dao.updateRun(it.copy(status = RunStatus.DONE)) }
        else dao.get(taskId)?.let { t ->
            t.lastRunAt?.let { last -> dao.runFor(taskId, last)?.let { dao.updateRun(it.copy(status = RunStatus.DONE)) } }
        }
    }

    companion object {
        const val ACTION_ALARM = "online.fendaro.ai.ALARM"
        const val EXTRA_KIND = "kind"
        const val EXTRA_SCHEDULED = "scheduledAt"
        const val KIND_MAIN = 0
        const val KIND_HEADS_UP = 1
        const val KIND_SNOOZE = 2
        private const val GRACE_MS = 2 * 60_000L
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FendaroApp
        val taskId = intent.getLongExtra(NotificationHelper.EXTRA_TASK_ID, -1)
        val kind = intent.getIntExtra(TaskScheduler.EXTRA_KIND, TaskScheduler.KIND_MAIN)
        val at = intent.getLongExtra(TaskScheduler.EXTRA_SCHEDULED, System.currentTimeMillis())
        if (taskId < 0) return
        val pending = goAsync()
        app.container.appScope.launch(Dispatchers.IO) {
            try { app.container.scheduler.onAlarm(taskId, kind, at) } finally { pending.finish() }
        }
    }
}

class TaskActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FendaroApp
        val taskId = intent.getLongExtra(NotificationHelper.EXTRA_TASK_ID, -1)
        val runId = intent.getLongExtra(NotificationHelper.EXTRA_RUN_ID, -1)
        val pending = goAsync()
        app.container.appScope.launch(Dispatchers.IO) {
            try {
                when (intent.action) {
                    ACTION_DONE -> app.container.scheduler.markDone(taskId, runId)
                    ACTION_SNOOZE -> app.container.scheduler.snooze(taskId, runId)
                }
            } finally { pending.finish() }
        }
    }

    companion object {
        const val ACTION_DONE = "online.fendaro.ai.TASK_DONE"
        const val ACTION_SNOOZE = "online.fendaro.ai.TASK_SNOOZE"
    }
}

/** Rebuilds alarms after reboot / update / clock or time-zone changes. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as FendaroApp
        val pending = goAsync()
        app.container.appScope.launch(Dispatchers.IO) {
            try { app.container.scheduler.rescheduleAll(intent.action ?: "broadcast") } finally { pending.finish() }
        }
    }
}

/** Runs a scheduled AI action (study questions, weekly plan, goal review …) and posts the result. */
class AiTaskWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, NotificationHelper.CH_AI_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_fendaro)
            .setContentTitle("Running a scheduled AI task")
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(9001, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(9001, n)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as FendaroApp
        val c = app.container
        val taskId = inputData.getLong(NotificationHelper.EXTRA_TASK_ID, -1)
        val runId = inputData.getLong(NotificationHelper.EXTRA_RUN_ID, -1)
        val task = c.db.tasks().get(taskId) ?: return@withContext Result.failure()
        val run = c.db.tasks().getRun(runId)
        runCatching { setForeground(getForegroundInfo()) }

        val outcome = c.chatEngine.runScheduledTask(task)
        val convId = outcome.conversationId
        run?.let {
            c.db.tasks().updateRun(
                it.copy(
                    status = if (outcome.ok) RunStatus.COMPLETED else RunStatus.FAILED,
                    result = outcome.text.take(2000), conversationId = convId
                )
            )
        }
        if (convId != null) c.notifier.showAiResult(task, convId, outcome.text.take(300), !outcome.ok)
        else c.notifier.simple("Couldn't run: ${task.title}", outcome.text.take(200), "fendaro://task/${task.id}")
        Result.success()
    }
}
