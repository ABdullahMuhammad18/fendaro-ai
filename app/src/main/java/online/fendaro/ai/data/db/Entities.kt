package online.fendaro.ai.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations", indices = [Index("updatedAt")])
data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String = "New chat",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val mode: String = "direct",
    /** Encoded [online.fendaro.ai.llm.ModelTarget] or null for "Auto (by mode)". */
    val modelTarget: String? = null,
    /** "Do not remember this conversation": personal memory is neither used nor saved here. */
    val incognito: Boolean = false,
    val draft: String = "",
    /** Scheduled-task chats are tagged so they can be filtered. */
    val taskId: Long? = null,
)

object Roles {
    const val USER = "user"
    const val ASSISTANT = "assistant"
    const val SYSTEM = "system"
    /** App-generated interactive card (memory confirmation, task draft …); never sent to the model. */
    const val CARD = "card"
}

object MsgStatus {
    const val DONE = "done"
    const val STREAMING = "streaming"
    const val STOPPED = "stopped"
    const val ERROR = "error"
    /** A user message handled on-device (memory/reminder command); not sent to models. */
    const val COMMAND = "command"
}

@Entity(
    tableName = "messages",
    foreignKeys = [ForeignKey(
        entity = ConversationEntity::class, parentColumns = ["id"], childColumns = ["conversationId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("conversationId")]
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val conversationId: Long,
    val role: String,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
    val status: String = MsgStatus.DONE,
    /** Where the answer was generated, e.g. "On-device · Qwen2.5 1.5B". */
    val source: String? = null,
    /** JSON list of [online.fendaro.ai.data.repo.AttachmentRef]. */
    val attachments: String? = null,
    /** JSON of generation stats (tokens, speed). */
    val stats: String? = null,
    val mode: String? = null,
)

@Entity(tableName = "memories", indices = [Index("category"), Index("key")])
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String,
    /** Encrypted with the Android Keystore key. */
    val content: String,
    /** Optional semantic key (e.g. "birthday") so updates replace instead of duplicating. */
    val key: String? = null,
    val sensitive: Boolean = false,
    val source: String = "manual",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "tasks", indices = [Index("nextRunAt")])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val notes: String = "",
    /** "reminder" or "ai_action". */
    val type: String = TaskTypes.REMINDER,
    val aiPrompt: String? = null,
    /** JSON [online.fendaro.ai.domain.Recurrence]. */
    val schedule: String,
    val timeZone: String = "Asia/Karachi",
    val enabled: Boolean = true,
    val nextRunAt: Long? = null,
    val lastRunAt: Long? = null,
    /** Minutes before the main alarm to send a heads-up notification (0 = none). */
    val preNotifyMinutes: Int = 0,
    val persistent: Boolean = false,
    /** "default", "alarm" or "silent". */
    val sound: String = "default",
    val vibrate: Boolean = true,
    /** True when the AI action runs on a laptop/VPS/API and therefore needs internet. */
    val requiresInternet: Boolean = false,
    /** User explicitly allowed this task to use an online model. */
    val allowOnline: Boolean = false,
    /** Encoded model target for AI actions (null = default/auto). */
    val modelTarget: String? = null,
    val conversationId: Long? = null,
    /** Next occurrence to skip (epoch ms), set by "Skip next". */
    val skipAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

object TaskTypes {
    const val REMINDER = "reminder"
    const val AI_ACTION = "ai_action"
}

object RunStatus {
    const val FIRED = "fired"
    const val DONE = "done"
    const val SNOOZED = "snoozed"
    const val MISSED = "missed"
    const val SKIPPED = "skipped"
    const val FAILED = "failed"
    const val RUNNING = "running"
    const val COMPLETED = "completed"
}

@Entity(
    tableName = "task_runs",
    foreignKeys = [ForeignKey(
        entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["taskId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("taskId")]
)
data class TaskRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val taskId: Long,
    val scheduledAt: Long,
    val firedAt: Long = System.currentTimeMillis(),
    val status: String,
    val result: String? = null,
    val conversationId: Long? = null,
)

@Entity(tableName = "documents")
data class DocumentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val mime: String,
    val sizeBytes: Long,
    /** App-private copy of the original file. */
    val path: String,
    val conversationId: Long? = null,
    val charCount: Int = 0,
    val pageCount: Int = 0,
    /** "ready", "processing" or "error". */
    val status: String = "processing",
    val error: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "doc_chunks",
    foreignKeys = [ForeignKey(
        entity = DocumentEntity::class, parentColumns = ["id"], childColumns = ["docId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index("docId")]
)
data class DocChunkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val docId: Long,
    val idx: Int,
    val text: String,
)

/** Full-text index over document chunks (external content table). */
@Fts4(contentEntity = DocChunkEntity::class)
@Entity(tableName = "doc_chunks_fts")
data class DocChunkFts(
    @ColumnInfo(name = "text") val text: String,
)

@Entity(tableName = "models")
data class ModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val fileName: String,
    val path: String,
    val sizeBytes: Long = 0,
    val downloadedBytes: Long = 0,
    /** Comma separated roles: fast, general, coding, reasoning, vision, custom. */
    val roles: String = "general",
    /** "catalog", "url" or "import". */
    val source: String = "catalog",
    val url: String? = null,
    /** "queued", "downloading", "ready", "failed", "paused". */
    val status: String = "queued",
    val error: String? = null,
    val recommendedCtx: Int = 4096,
    val thinking: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "creations", indices = [Index("kind")])
data class CreationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** "presentation" or "chart". */
    val kind: String,
    val title: String,
    val json: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "code_files")
data class CodeFileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val project: String = "Scratch",
    val name: String,
    val language: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis(),
)
