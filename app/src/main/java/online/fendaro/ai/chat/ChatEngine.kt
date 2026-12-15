package online.fendaro.ai.chat

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.ConnectivityObserver
import online.fendaro.ai.core.ellipsize
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.ConversationEntity
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.data.db.MsgStatus
import online.fendaro.ai.data.db.Roles
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.prefs.SettingsRepository
import online.fendaro.ai.data.repo.MemoryRepository
import online.fendaro.ai.files.DocumentRepository
import online.fendaro.ai.files.ImageUtil
import online.fendaro.ai.files.OcrEngine
import online.fendaro.ai.llm.ChatTurn
import online.fendaro.ai.llm.GenParams
import online.fendaro.ai.llm.GenStats
import online.fendaro.ai.llm.LlmEvent
import online.fendaro.ai.llm.LlmRouter
import online.fendaro.ai.llm.ModelRole
import online.fendaro.ai.llm.ModelTarget
import online.fendaro.ai.llm.ResponseMode
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class TaskOutcome(val ok: Boolean, val text: String, val conversationId: Long?)

/**
 * Orchestrates a chat turn: builds the system prompt (mode + date + permitted personal
 * memory + attached documents), picks the model, streams tokens into the UI and persists
 * the result. Generation runs in the app scope, so leaving the screen does not stop it.
 */
class ChatEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val memory: MemoryRepository,
    private val router: LlmRouter,
    private val documents: DocumentRepository,
    private val ocr: OcrEngine,
    private val connectivity: ConnectivityObserver,
    private val scope: CoroutineScope,
) {
    private val conversations get() = db.conversations()
    private val messages get() = db.messages()

    /** messageId -> text streamed so far (not yet persisted). */
    private val _streaming = MutableStateFlow<Map<Long, String>>(emptyMap())
    val streaming: StateFlow<Map<Long, String>> = _streaming.asStateFlow()

    private val jobs = ConcurrentHashMap<Long, Job>()
    private val _busy = MutableStateFlow<Set<Long>>(emptySet())
    val busy: StateFlow<Set<Long>> = _busy.asStateFlow()

    private val imagesDir = File(context.filesDir, "images").apply { mkdirs() }

    suspend fun newConversation(mode: String? = null, incognito: Boolean = false): Long {
        val m = mode ?: settings.current().defaultMode
        return conversations.insert(ConversationEntity(mode = m, incognito = incognito))
    }

    /** Copies a picked image into app storage (downscaled) so the chat keeps it offline. */
    suspend fun storeImage(uri: Uri): AttachmentRef? = withContext(Dispatchers.IO) {
        val bmp = ImageUtil.decode(context, uri, 1600) ?: return@withContext null
        val f = File(imagesDir, UUID.randomUUID().toString() + ".jpg")
        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }
        bmp.recycle()
        AttachmentRef(kind = "image", name = documents.displayName(uri), mime = "image/jpeg", path = f.path)
    }

    fun isBusy(conversationId: Long) = jobs[conversationId]?.isActive == true

    fun send(conversationId: Long, text: String, attachments: List<AttachmentRef>) {
        if (isBusy(conversationId)) return
        launch(conversationId) {
            messages.insert(
                MessageEntity(
                    conversationId = conversationId, role = Roles.USER, content = text,
                    attachments = attachments.takeIf { it.isNotEmpty() }?.encode()
                )
            )
            autoTitle(conversationId, text, attachments)
            generate(conversationId)
        }
    }

    fun regenerate(conversationId: Long) {
        if (isBusy(conversationId)) return
        launch(conversationId) {
            val list = messages.list(conversationId)
            val lastUser = list.lastOrNull { it.role == Roles.USER && it.status != MsgStatus.COMMAND } ?: return@launch
            messages.deleteAfter(conversationId, lastUser.id)
            generate(conversationId)
        }
    }

    fun editAndResend(conversationId: Long, messageId: Long, newText: String) {
        if (isBusy(conversationId)) return
        launch(conversationId) {
            val m = messages.get(messageId) ?: return@launch
            messages.update(m.copy(content = newText, createdAt = System.currentTimeMillis()))
            messages.deleteAfter(conversationId, messageId)
            generate(conversationId)
        }
    }

    fun stop(conversationId: Long) {
        jobs[conversationId]?.cancel()
    }

    private fun launch(conversationId: Long, block: suspend () -> Unit) {
        val job = scope.launch(Dispatchers.IO) {
            try { block() } finally {
                jobs.remove(conversationId)
                _busy.update { it - conversationId }
            }
        }
        jobs[conversationId] = job
        _busy.update { it + conversationId }
    }

    private suspend fun autoTitle(conversationId: Long, text: String, attachments: List<AttachmentRef>) {
        val c = conversations.get(conversationId) ?: return
        if (c.title != "New chat") return
        val base = text.lines().firstOrNull { it.isNotBlank() }?.trim() ?: attachments.firstOrNull()?.name ?: return
        conversations.update(c.copy(title = base.removePrefix("/").ellipsize(48), updatedAt = System.currentTimeMillis()))
    }

    /** Generates the assistant reply for the current end of the conversation. Returns the final text. */
    private suspend fun generate(
        conversationId: Long,
        overrideTarget: ModelTarget? = null,
        extraSystem: String? = null,
        includeMemory: Boolean = true,
        allowOnline: Boolean = true,
    ): Pair<Boolean, String> {
        val conv = conversations.get(conversationId) ?: return false to "Conversation not found"
        val s = settings.current()
        val profile = settings.currentProfile()
        val mode = ResponseMode.of(conv.mode)
        val history = messages.list(conversationId).filter { (it.role == Roles.USER && it.status != MsgStatus.COMMAND) || (it.role == Roles.ASSISTANT && it.status != MsgStatus.ERROR) }
        val lastUser = history.lastOrNull { it.role == Roles.USER }
        val lastAttachments = decodeAttachments(lastUser?.attachments)
        val images = lastAttachments.filter { it.kind == "image" && it.path != null }

        val resolved = router.resolve(mode, overrideTarget ?: ModelTarget.decode(conv.modelTarget), needVision = images.isNotEmpty())
            .getOrElse { e -> return fail(conversationId, mode, e.message ?: "No model available") }
        val provider = resolved.provider

        if (provider.requiresInternet) {
            if (!allowOnline) return fail(conversationId, mode, "This task is set to use ${provider.label}, which needs the internet, but online use is not allowed for it. Edit the task to allow it or choose an on-device model.")
            if (!connectivity.isOnline()) return fail(conversationId, mode, "You're offline and the selected model (${provider.label}) runs on another machine. Pick an on-device model in the model selector, or reconnect.")
        }

        // ---- system prompt ----
        val zone = profile.timeZone.ifBlank { s.defaultTimeZone }
        val now = ZonedDateTime.now(runCatching { java.time.ZoneId.of(zone) }.getOrDefault(java.time.ZoneId.of("Asia/Karachi")))
        val system = buildString {
            append(if (mode == ResponseMode.CUSTOM) s.customPrompt else mode.prompt)
            append("\n\nCurrent date and time: ")
            append(now.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH))).append(" ($zone).")
            append("\nYou are running inside Fendaro AI, the user's private assistant app. The app itself handles saved memory and reminders: ")
            append("if the user wants something remembered or a reminder set, tell them to say \"Remember that …\" or \"Remind me to … at …\". Never claim you saved or scheduled anything yourself.")
            if (profile.language.isNotBlank() && !profile.language.equals("English", true)) {
                append("\nThe user's preferred language is ${profile.language}. Reply in the language the user writes in.")
            }
            if (includeMemory) memory.promptBlock(s, profile, conv.incognito)?.let { append("\n\n").append(it) }
            extraSystem?.let { append("\n\n").append(it) }
            val budget = (s.contextLength * 1.6).toInt().coerceIn(2_000, 60_000)
            documents.contextFor(conversationId, lastUser?.content.orEmpty(), budget)?.let {
                append("\n\nThe user attached the following document(s). Answer from them when relevant and say when the answer is not in them. ")
                append("Quote exact figures from the documents; do not invent content.\n\n").append(it)
            }
        }

        // ---- conversation turns (OCR for images when the model can't see) ----
        val turns = mutableListOf(ChatTurn("system", system))
        for (m in history.takeLast(40)) {
            var content = m.content
            var imgBytes: List<ByteArray> = emptyList()
            if (m.id == lastUser?.id && images.isNotEmpty()) {
                if (provider.supportsVision) {
                    imgBytes = images.mapNotNull { a -> ImageUtil.decodeFile(a.path!!, 1280)?.let { b -> ImageUtil.jpeg(b).also { b.recycle() } } }
                } else {
                    val ocrText = images.mapNotNull { a ->
                        ImageUtil.decodeFile(a.path!!)?.let { b -> runCatching { ocr.recognize(b) }.getOrNull().also { b.recycle() } }?.let { "[Text recognised on-device from image \"${a.name}\"]\n$it" }
                    }.joinToString("\n\n")
                    content = buildString {
                        append(content)
                        append("\n\n")
                        if (ocrText.isNotBlank()) append(ocrText).append("\n\n(The model cannot see images directly; only the recognised text above is available. Say so if the question needs visual details.)")
                        else append("[An image was attached but no text was found in it, and the current model cannot see images. Connect a vision model in Settings → Connections for image understanding.]")
                    }
                }
            }
            turns += ChatTurn(m.role, content, imgBytes)
        }

        val params = GenParams(
            temperature = mode.temperature ?: s.temperature,
            topP = s.topP, topK = s.topK, repeatPenalty = s.repeatPenalty,
            maxTokens = s.maxTokens, contextLength = s.contextLength, threads = s.threads,
            thinking = resolved.thinkingCapable && (mode.role == ModelRole.REASONING),
        )

        val msgId = messages.insert(
            MessageEntity(conversationId = conversationId, role = Roles.ASSISTANT, content = "", status = MsgStatus.STREAMING, source = provider.label, mode = mode.id)
        )
        val sb = StringBuilder()
        var stats: GenStats? = null
        var error: String? = null
        var lastPersist = System.currentTimeMillis()
        try {
            provider.stream(turns, params).collect { ev ->
                when (ev) {
                    is LlmEvent.Delta -> {
                        sb.append(ev.text)
                        _streaming.update { it + (msgId to sb.toString()) }
                        val t = System.currentTimeMillis()
                        if (t - lastPersist > 2_000) { messages.setContent(msgId, sb.toString()); lastPersist = t }
                    }
                    is LlmEvent.Finished -> stats = ev.stats
                    is LlmEvent.Failed -> error = ev.message
                }
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                messages.finish(msgId, sb.toString(), MsgStatus.STOPPED, stats?.let { AppJson.encodeToString(GenStats.serializer(), it.copy(finish = "stopped")) })
                _streaming.update { it - msgId }
                conversations.touch(conversationId)
            }
            throw e
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
        val text = sb.toString()
        val status = when {
            error != null && text.isBlank() -> MsgStatus.ERROR
            error != null -> MsgStatus.STOPPED
            stats?.finish == "stopped" -> MsgStatus.STOPPED
            else -> MsgStatus.DONE
        }
        val finalText = if (error != null && text.isBlank()) error!! else if (error != null) "$text\n\n⚠️ $error" else text
        messages.finish(msgId, finalText, status, stats?.let { AppJson.encodeToString(GenStats.serializer(), it) })
        _streaming.update { it - msgId }
        conversations.touch(conversationId)
        return (status == MsgStatus.DONE) to finalText
    }

    private suspend fun fail(conversationId: Long, mode: ResponseMode, message: String): Pair<Boolean, String> {
        messages.insert(MessageEntity(conversationId = conversationId, role = Roles.ASSISTANT, content = message, status = MsgStatus.ERROR, source = "Fendaro", mode = mode.id))
        conversations.touch(conversationId)
        return false to message
    }

    /** Runs a scheduled AI action to completion (called from [online.fendaro.ai.tasks.AiTaskWorker]). */
    suspend fun runScheduledTask(task: TaskEntity): TaskOutcome {
        val tasksDao = db.tasks()
        var convId = task.conversationId?.takeIf { conversations.get(it) != null }
        if (convId == null) {
            convId = conversations.insert(ConversationEntity(title = "⏱ " + task.title, mode = ResponseMode.NORMAL.id, taskId = task.id))
            tasksDao.get(task.id)?.let { tasksDao.update(it.copy(conversationId = convId)) }
        }
        val s = settings.current()
        val prompt = task.aiPrompt?.ifBlank { null } ?: task.title
        messages.insert(MessageEntity(conversationId = convId, role = Roles.USER, content = "⏱ Scheduled task: $prompt"))
        val extra = "This message was sent automatically by a scheduled task the user created (\"${task.title}\"). " +
            "Do exactly what it asks now, completely, without asking follow-up questions first. If it asks you to quiz the user, " +
            "write the questions and put the answers at the end under an 'Answers' heading."
        val (ok, text) = withContext(Dispatchers.IO) {
            generate(
                convId,
                overrideTarget = ModelTarget.decode(task.modelTarget),
                extraSystem = extra,
                includeMemory = s.useHabitsForReminders,
                allowOnline = task.allowOnline,
            )
        }
        return TaskOutcome(ok, text, convId)
    }

    /** Used by the Create tools (presentations, chart explanations): a one-shot completion without a chat. */
    suspend fun complete(system: String, user: String, mode: ResponseMode = ResponseMode.NORMAL, maxTokens: Int? = null, onDelta: (String) -> Unit = {}): Result<String> {
        val s = settings.current()
        val resolved = router.resolve(mode, null).getOrElse { return Result.failure(it) }
        if (resolved.provider.requiresInternet && !connectivity.isOnline()) return Result.failure(IllegalStateException("Offline: the selected model runs on another machine."))
        val sb = StringBuilder()
        var err: String? = null
        resolved.provider.stream(
            listOf(ChatTurn("system", system), ChatTurn("user", user)),
            GenParams(temperature = mode.temperature ?: 0.5f, topP = s.topP, topK = s.topK, repeatPenalty = s.repeatPenalty,
                maxTokens = maxTokens ?: maxOf(s.maxTokens, 2048), contextLength = s.contextLength, threads = s.threads, thinking = false)
        ).collect { ev ->
            when (ev) {
                is LlmEvent.Delta -> { sb.append(ev.text); onDelta(sb.toString()) }
                is LlmEvent.Failed -> err = ev.message
                is LlmEvent.Finished -> Unit
            }
        }
        return if (err != null && sb.isBlank()) Result.failure(IllegalStateException(err)) else Result.success(sb.toString())
    }
}
