package online.fendaro.ai.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.data.repo.MemoryItem
import online.fendaro.ai.domain.TaskDraft

/** A file or image attached to a chat message. */
@Serializable
data class AttachmentRef(
    /** "image" or "document". */
    val kind: String,
    val name: String,
    val mime: String = "",
    val path: String? = null,
    val docId: Long? = null,
)

/**
 * Interactive cards produced by on-device commands (memory, reminders). They are stored
 * as chat messages with role "card" and never sent to a model.
 */
@Serializable
sealed class ChatCard {
    @Serializable @SerialName("task")
    data class Task(
        val request: String,
        val draft: TaskDraft? = null,
        val problem: String? = null,
        /** "pending", "created", "dismissed". */
        val state: String = "pending",
        val taskId: Long? = null,
    ) : ChatCard()

    @Serializable @SerialName("memory_save")
    data class MemorySave(
        val fact: String,
        val category: String,
        val key: String? = null,
        val sensitiveReason: String? = null,
        /** "pending", "saved", "cancelled", "blocked". */
        val state: String = "pending",
        val note: String? = null,
    ) : ChatCard()

    @Serializable @SerialName("memory_forget")
    data class MemoryForget(
        val query: String,
        val matches: List<MemoryItem> = emptyList(),
        val profileFields: List<String> = emptyList(),
        /** "pending", "deleted", "cancelled", "none". */
        val state: String = "pending",
    ) : ChatCard()

    @Serializable @SerialName("info")
    data class Info(val title: String, val text: String, val icon: String = "info") : ChatCard()

    fun encode(): String = AppJson.encodeToString(serializer(), this)

    companion object {
        fun decode(json: String): ChatCard? = runCatching { AppJson.decodeFromString(serializer(), json) }.getOrNull()
    }
}

fun List<AttachmentRef>.encode(): String = AppJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(AttachmentRef.serializer()), this)
fun decodeAttachments(json: String?): List<AttachmentRef> = if (json.isNullOrBlank()) emptyList() else
    runCatching { AppJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(AttachmentRef.serializer()), json) }.getOrDefault(emptyList())
