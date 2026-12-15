package online.fendaro.ai.data.repo

import kotlinx.coroutines.flow.Flow
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.RunStatus
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskRunEntity
import online.fendaro.ai.data.db.TaskTypes
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.Schedules
import online.fendaro.ai.domain.TaskDraft
import online.fendaro.ai.tasks.TaskScheduler
import java.time.Instant

class TaskRepository(private val db: AppDatabase, private val scheduler: TaskScheduler) {
    private val dao get() = db.tasks()

    val tasks: Flow<List<TaskEntity>> = dao.observe()
    fun task(id: Long): Flow<TaskEntity?> = dao.observeOne(id)
    fun runs(id: Long): Flow<List<TaskRunEntity>> = dao.observeRuns(id)
    suspend fun get(id: Long) = dao.get(id)

    suspend fun createFromDraft(d: TaskDraft, timeZone: String, modelTarget: String?, requiresInternet: Boolean, allowOnline: Boolean): TaskEntity {
        val t = TaskEntity(
            title = d.title, type = d.type, aiPrompt = d.aiPrompt, schedule = d.recurrence.encode(),
            timeZone = timeZone, preNotifyMinutes = d.preNotifyMinutes, modelTarget = modelTarget,
            requiresInternet = requiresInternet, allowOnline = allowOnline,
        )
        return save(t)
    }

    /** Inserts or updates, then (re)schedules alarms. */
    suspend fun save(task: TaskEntity): TaskEntity {
        val id = if (task.id == 0L) dao.insert(task) else { dao.update(task); task.id }
        val stored = dao.get(id)!!
        return scheduler.reschedule(stored)
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) {
        val t = dao.get(id) ?: return
        scheduler.reschedule(t.copy(enabled = enabled))
    }

    suspend fun duplicate(id: Long): TaskEntity? {
        val t = dao.get(id) ?: return null
        return save(t.copy(id = 0, title = t.title + " (copy)", nextRunAt = null, lastRunAt = null, conversationId = null, createdAt = System.currentTimeMillis()))
    }

    /** Skips the upcoming occurrence; recorded in the history as "skipped". */
    suspend fun skipNext(id: Long): TaskEntity? {
        val t = dao.get(id) ?: return null
        val next = t.nextRunAt ?: return t
        dao.insertRun(TaskRunEntity(taskId = id, scheduledAt = next, status = RunStatus.SKIPPED))
        val rec = Recurrence.decode(t.schedule)
        val following = Schedules.next(rec, t.timeZone, Instant.ofEpochMilli(next))
        if (following == null) {
            scheduler.cancelAlarms(id)
            dao.update(t.copy(enabled = false, nextRunAt = null))
            return dao.get(id)
        }
        return scheduler.reschedule(t, Instant.ofEpochMilli(next))
    }

    suspend fun delete(id: Long) {
        scheduler.cancelAlarms(id)
        dao.delete(id)
    }

    suspend fun deleteAll() {
        dao.all().forEach { scheduler.cancelAlarms(it.id) }
        dao.deleteAll()
    }

    /** Fires an AI task immediately (for testing) without changing its schedule. */
    suspend fun runNow(id: Long) {
        val t = dao.get(id) ?: return
        if (t.type != TaskTypes.AI_ACTION) return
        val runId = dao.insertRun(TaskRunEntity(taskId = id, scheduledAt = System.currentTimeMillis(), status = RunStatus.RUNNING, result = "Run manually"))
        scheduler.enqueueAiTask(t, runId)
    }

    suspend fun markDone(taskId: Long) = scheduler.markDone(taskId, -1)
}
