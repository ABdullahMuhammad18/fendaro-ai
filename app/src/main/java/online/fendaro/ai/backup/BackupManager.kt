package online.fendaro.ai.backup

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.PasswordCrypto
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.CodeFileEntity
import online.fendaro.ai.data.db.ConversationEntity
import online.fendaro.ai.data.db.CreationEntity
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskRunEntity
import online.fendaro.ai.data.prefs.AppSettings
import online.fendaro.ai.data.prefs.Profile
import online.fendaro.ai.data.prefs.SettingsRepository
import online.fendaro.ai.data.repo.MemoryItem
import online.fendaro.ai.data.repo.MemoryRepository
import online.fendaro.ai.files.Zip
import online.fendaro.ai.tasks.TaskScheduler
import java.io.File

@Serializable data class BConversation(val id: Long, val title: String, val createdAt: Long, val updatedAt: Long, val pinned: Boolean, val archived: Boolean, val mode: String, val modelTarget: String?, val incognito: Boolean, val draft: String, val taskId: Long?)
@Serializable data class BMessage(val id: Long, val conversationId: Long, val role: String, val content: String, val createdAt: Long, val status: String, val source: String?, val attachments: String?, val stats: String?, val mode: String?)
@Serializable data class BTask(val id: Long, val title: String, val notes: String, val type: String, val aiPrompt: String?, val schedule: String, val timeZone: String, val enabled: Boolean, val preNotifyMinutes: Int, val persistent: Boolean, val sound: String, val vibrate: Boolean, val requiresInternet: Boolean, val allowOnline: Boolean, val modelTarget: String?, val conversationId: Long?, val createdAt: Long)
@Serializable data class BRun(val id: Long, val taskId: Long, val scheduledAt: Long, val firedAt: Long, val status: String, val result: String?, val conversationId: Long?)
@Serializable data class BCreation(val id: Long, val kind: String, val title: String, val json: String, val createdAt: Long, val updatedAt: Long)
@Serializable data class BCode(val id: Long, val project: String, val name: String, val language: String, val content: String, val updatedAt: Long)

@Serializable
data class BackupData(
    val format: String = "fendaro-backup-v1",
    val createdAt: Long = System.currentTimeMillis(),
    val settings: AppSettings? = null,
    val profile: Profile? = null,
    val memories: List<MemoryItem> = emptyList(),
    val conversations: List<BConversation> = emptyList(),
    val messages: List<BMessage> = emptyList(),
    val tasks: List<BTask> = emptyList(),
    val runs: List<BRun> = emptyList(),
    val creations: List<BCreation> = emptyList(),
    val code: List<BCode> = emptyList(),
)

/**
 * Local backup/restore. The file is written where the user chooses (system file picker)
 * and can be password-encrypted. API keys are never included; models are not included
 * (re-download them). Memories are decrypted for the backup and re-encrypted on restore
 * with the destination phone's own Keystore key.
 */
class BackupManager(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val memory: MemoryRepository,
    private val scheduler: TaskScheduler,
) {
    suspend fun export(uri: Uri, password: String?, includeImages: Boolean): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val s = settings.current().let { st -> st.copy(endpoints = st.endpoints.map { it.copy(apiKeyEnc = "", companionTokenEnc = "") }) }
            val data = BackupData(
                settings = s,
                profile = settings.currentProfile(),
                memories = memory.all(),
                conversations = db.conversations().all().map { BConversation(it.id, it.title, it.createdAt, it.updatedAt, it.pinned, it.archived, it.mode, it.modelTarget, it.incognito, it.draft, it.taskId) },
                messages = db.messages().all().map { BMessage(it.id, it.conversationId, it.role, it.content, it.createdAt, it.status, it.source, it.attachments, it.stats, it.mode) },
                tasks = db.tasks().all().map { BTask(it.id, it.title, it.notes, it.type, it.aiPrompt, it.schedule, it.timeZone, it.enabled, it.preNotifyMinutes, it.persistent, it.sound, it.vibrate, it.requiresInternet, it.allowOnline, it.modelTarget, it.conversationId, it.createdAt) },
                runs = db.tasks().allRuns().map { BRun(it.id, it.taskId, it.scheduledAt, it.firedAt, it.status, it.result, it.conversationId) },
                creations = db.creations().all().map { BCreation(it.id, it.kind, it.title, it.json, it.createdAt, it.updatedAt) },
                code = db.creations().allCode().map { BCode(it.id, it.project, it.name, it.language, it.content, it.updatedAt) },
            )
            val entries = mutableListOf("backup.json" to AppJson.encodeToString(BackupData.serializer(), data).toByteArray())
            if (includeImages) File(context.filesDir, "images").listFiles()?.forEach { f -> entries += "images/${f.name}" to f.readBytes() }
            var bytes = Zip.write(entries)
            if (!password.isNullOrEmpty()) bytes = PasswordCrypto.encrypt(bytes, password)
            context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
            data.conversations.size
        }
    }

    suspend fun isEncrypted(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input -> val b = ByteArray(32); val n = input.read(b); n > 0 && PasswordCrypto.isEncrypted(b.copyOf(n)) } ?: false
    }

    /** Merges the backup into the current data (same ids are replaced). */
    suspend fun restore(uri: Uri, password: String?): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            var bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            if (PasswordCrypto.isEncrypted(bytes)) {
                require(!password.isNullOrEmpty()) { "This backup is encrypted. Enter its password." }
                bytes = try { PasswordCrypto.decrypt(bytes, password) } catch (e: Exception) { throw IllegalArgumentException("Wrong password or damaged file.") }
            }
            val files = Zip.read(bytes.inputStream())
            val json = files["backup.json"]?.toString(Charsets.UTF_8) ?: error("Not a Fendaro AI backup")
            val data = AppJson.decodeFromString(BackupData.serializer(), json)
            val imagesDir = File(context.filesDir, "images").apply { mkdirs() }
            files.filterKeys { it.startsWith("images/") }.forEach { (k, v) -> File(imagesDir, k.removePrefix("images/")).writeBytes(v) }
            db.withTransaction {
                db.conversations().insertAll(data.conversations.map { ConversationEntity(it.id, it.title, it.createdAt, it.updatedAt, it.pinned, it.archived, it.mode, it.modelTarget, it.incognito, it.draft, it.taskId) })
                db.messages().insertAll(data.messages.map { m ->
                    MessageEntity(m.id, m.conversationId, m.role, m.content, m.createdAt, if (m.status == "streaming") "stopped" else m.status, m.source,
                        m.attachments?.replace(Regex("/data/[^\"]*/files/images/"), imagesDir.path + "/"), m.stats, m.mode)
                })
                db.tasks().insertAll(data.tasks.map { t ->
                    TaskEntity(id = t.id, title = t.title, notes = t.notes, type = t.type, aiPrompt = t.aiPrompt, schedule = t.schedule, timeZone = t.timeZone,
                        enabled = t.enabled, preNotifyMinutes = t.preNotifyMinutes, persistent = t.persistent, sound = t.sound, vibrate = t.vibrate,
                        requiresInternet = t.requiresInternet, allowOnline = t.allowOnline, modelTarget = t.modelTarget, conversationId = t.conversationId, createdAt = t.createdAt)
                })
                data.runs.forEach { r -> runCatching { db.tasks().insertRun(TaskRunEntity(0, r.taskId, r.scheduledAt, r.firedAt, r.status, r.result, r.conversationId)) } }
                db.creations().insertAll(data.creations.map { CreationEntity(it.id, it.kind, it.title, it.json, it.createdAt, it.updatedAt) })
                db.creations().insertAllCode(data.code.map { CodeFileEntity(it.id, it.project, it.name, it.language, it.content, it.updatedAt) })
            }
            data.memories.forEach { memory.save(it.content, it.category, it.key, it.sensitive, "restore") }
            data.profile?.let { p -> settings.updateProfile { p } }
            data.settings?.let { restored ->
                settings.update { cur -> restored.copy(endpoints = cur.endpoints.ifEmpty { restored.endpoints }, onboardingDone = true) }
            }
            scheduler.rescheduleAll("restore")
            "Restored ${data.conversations.size} chats, ${data.memories.size} memories and ${data.tasks.size} tasks."
        }
    }
}
