package online.fendaro.ai.tasks

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import online.fendaro.ai.MainActivity
import online.fendaro.ai.R
import online.fendaro.ai.data.db.TaskEntity

/** Notification channels and builders. Channels fix sound/vibration per Android rules, so each style has one. */
class NotificationHelper(private val context: Context) {
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    fun createChannels() {
        val alarmAttrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val notifAttrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val channels = listOf(
            NotificationChannel(CH_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Task reminders with sound and vibration"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 250, 150, 250)
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), notifAttrs)
            },
            NotificationChannel(CH_REMINDERS_NOVIB, "Reminders (no vibration)", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(false)
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION), notifAttrs)
            },
            NotificationChannel(CH_ALARMS, "Alarm-style reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Loud reminders that use the alarm sound"
                enableVibration(true)
                vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 600)
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), alarmAttrs)
                setBypassDnd(false)
            },
            NotificationChannel(CH_SILENT, "Silent reminders & quiet hours", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Used during quiet hours and for silent tasks"
                setSound(null, null)
                enableVibration(false)
            },
            NotificationChannel(CH_HEADS_UP, "Heads-up before tasks", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_AI_RESULTS, "Scheduled AI results", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Results of scheduled AI tasks (study questions, plans, summaries)"
            },
            NotificationChannel(CH_DOWNLOADS, "Model downloads", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(CH_GENERAL, "General", NotificationManager.IMPORTANCE_DEFAULT),
        )
        nm.createNotificationChannels(channels)
    }

    fun canPost(): Boolean =
        Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun deepLink(uri: String, req: Int): PendingIntent {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(uri), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun action(action: String, task: TaskEntity, runId: Long, req: Int): PendingIntent {
        val i = Intent(context, TaskActionReceiver::class.java).setAction(action)
            .putExtra(EXTRA_TASK_ID, task.id).putExtra(EXTRA_RUN_ID, runId)
        return PendingIntent.getBroadcast(context, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun reminderNotificationId(taskId: Long) = (100_000 + taskId).toInt()

    fun showReminder(task: TaskEntity, runId: Long, quiet: Boolean, missed: Boolean = false) {
        if (!canPost()) return
        val channel = when {
            quiet || task.sound == "silent" -> CH_SILENT
            task.sound == "alarm" -> CH_ALARMS
            !task.vibrate -> CH_REMINDERS_NOVIB
            else -> CH_REMINDERS
        }
        val id = reminderNotificationId(task.id)
        val title = if (missed) "Missed: ${task.title}" else task.title
        val text = when {
            missed -> "This reminder was due while your phone was off or asleep."
            task.notes.isNotBlank() -> task.notes
            else -> "Reminder"
        }
        val b = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_fendaro)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(if (task.sound == "alarm") NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(deepLink("fendaro://task/${task.id}", id))
            .setAutoCancel(!task.persistent)
            .setOngoing(task.persistent)
            .addAction(0, "Done", action(TaskActionReceiver.ACTION_DONE, task, runId, id * 10 + 1))
            .addAction(0, "Snooze 10 min", action(TaskActionReceiver.ACTION_SNOOZE, task, runId, id * 10 + 2))
        NotificationManagerCompat.from(context).notifyIfAllowed(id, b)
    }

    fun showHeadsUp(task: TaskEntity, minutes: Int) {
        if (!canPost()) return
        val id = (200_000 + task.id).toInt()
        val b = NotificationCompat.Builder(context, CH_HEADS_UP)
            .setSmallIcon(R.drawable.ic_stat_fendaro)
            .setContentTitle("In $minutes min: ${task.title}")
            .setContentText(if (task.type == "ai_action") "Scheduled AI task" else "Upcoming reminder")
            .setContentIntent(deepLink("fendaro://task/${task.id}", id))
            .setAutoCancel(true)
        NotificationManagerCompat.from(context).notifyIfAllowed(id, b)
    }

    fun showAiResult(task: TaskEntity, conversationId: Long, preview: String, failed: Boolean) {
        if (!canPost()) return
        val id = (300_000 + task.id).toInt()
        val b = NotificationCompat.Builder(context, CH_AI_RESULTS)
            .setSmallIcon(R.drawable.ic_stat_fendaro)
            .setContentTitle(if (failed) "Couldn't run: ${task.title}" else task.title)
            .setContentText(preview)
            .setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setContentIntent(deepLink("fendaro://chat/$conversationId", id))
            .setAutoCancel(true)
        NotificationManagerCompat.from(context).notifyIfAllowed(id, b)
    }

    fun simple(title: String, text: String, link: String? = null) {
        if (!canPost()) return
        val id = (title.hashCode() and 0xffff) + 400_000
        val b = NotificationCompat.Builder(context, CH_GENERAL)
            .setSmallIcon(R.drawable.ic_stat_fendaro)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
        link?.let { b.setContentIntent(deepLink(it, id)) }
        NotificationManagerCompat.from(context).notifyIfAllowed(id, b)
    }

    fun cancelReminder(taskId: Long) = nm.cancel(reminderNotificationId(taskId))

    private fun NotificationManagerCompat.notifyIfAllowed(id: Int, b: NotificationCompat.Builder) {
        try { notify(id, b.build()) } catch (e: SecurityException) { /* permission revoked */ }
    }

    companion object {
        const val CH_REMINDERS = "reminders"
        const val CH_REMINDERS_NOVIB = "reminders_novib"
        const val CH_ALARMS = "alarms"
        const val CH_SILENT = "silent"
        const val CH_HEADS_UP = "heads_up"
        const val CH_AI_RESULTS = "ai_results"
        const val CH_DOWNLOADS = "downloads"
        const val CH_GENERAL = "general"
        const val EXTRA_TASK_ID = "taskId"
        const val EXTRA_RUN_ID = "runId"
    }
}
