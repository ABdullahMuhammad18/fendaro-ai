package online.fendaro.ai.ui.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.fendaro.ai.AppContainer
import online.fendaro.ai.chat.AttachmentRef
import online.fendaro.ai.chat.ChatCard
import online.fendaro.ai.code.Languages
import online.fendaro.ai.code.RunResult
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.CodeFileEntity
import online.fendaro.ai.data.db.ConversationEntity
import online.fendaro.ai.data.db.DocumentEntity
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.data.db.MsgStatus
import online.fendaro.ai.data.db.Roles
import online.fendaro.ai.domain.MemoryCommand
import online.fendaro.ai.domain.MemoryCommandParser
import online.fendaro.ai.domain.ScheduleContext
import online.fendaro.ai.domain.ScheduleParse
import online.fendaro.ai.domain.ScheduleParser
import online.fendaro.ai.domain.TaskDraft
import online.fendaro.ai.llm.ModelOption
import online.fendaro.ai.llm.ModelTarget
import online.fendaro.ai.llm.ResponseMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.llm.splitReasoning

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ChatViewModel(private val c: AppContainer, initialConversation: Long) : ViewModel() {

    private val _convId = MutableStateFlow(initialConversation)
    val convId: StateFlow<Long> = _convId.asStateFlow()

    val conversation: StateFlow<ConversationEntity?> = _convId.flatMapLatest { id ->
        if (id <= 0) flowOf(null) else c.db.conversations().observeOne(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val messages: StateFlow<List<MessageEntity>> = _convId.flatMapLatest { id ->
        if (id <= 0) flowOf(emptyList()) else c.db.messages().observe(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val documents: StateFlow<List<DocumentEntity>> = _convId.flatMapLatest { id ->
        if (id <= 0) flowOf(emptyList()) else c.documents.forConversation(id)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val search = MutableStateFlow("")
    val showArchived = MutableStateFlow(false)
    val conversations: StateFlow<List<ConversationEntity>> = combine(search, showArchived) { q, a -> q to a }
        .flatMapLatest { (q, a) -> if (q.isBlank()) c.db.conversations().observe(a) else c.db.conversations().search(q.trim()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val streaming = c.chatEngine.streaming
    val busy = c.chatEngine.busy
    val online = c.connectivity.online.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), c.connectivity.isOnline())
    val engineState = c.engine.state
    val settings = c.settings.state

    val draft = MutableStateFlow("")
    val attachments = MutableStateFlow<List<AttachmentRef>>(emptyList())
    val attaching = MutableStateFlow(false)
    val modelOptions = MutableStateFlow<List<ModelOption>>(emptyList())
    val message = MutableStateFlow<String?>(null)
    val runResult = MutableStateFlow<Pair<String, RunResult>?>(null)
    /** Mode chosen before the first message of a brand-new chat. */
    val pendingMode = MutableStateFlow<String?>(null)
    val pendingTarget = MutableStateFlow<String?>(null)
    private var draftJob: Job? = null

    init {
        viewModelScope.launch { refreshModels() }
        if (initialConversation > 0) open(initialConversation)
    }

    fun open(id: Long) {
        _convId.value = id
        viewModelScope.launch {
            val conv = c.db.conversations().get(id)
            draft.value = conv?.draft.orEmpty()
            attachments.value = emptyList()
            pendingMode.value = null; pendingTarget.value = null
        }
    }

    fun newChat() {
        _convId.value = -1
        draft.value = ""
        attachments.value = emptyList()
        pendingMode.value = null; pendingTarget.value = null
    }

    suspend fun refreshModels() { modelOptions.value = c.router.options() }

    fun onDraftChange(text: String) {
        draft.value = text
        val id = _convId.value
        if (id <= 0) return
        draftJob?.cancel()
        draftJob = viewModelScope.launch { delay(600); c.db.conversations().setDraft(id, text) }
    }

    private suspend fun ensureConversation(): Long {
        val id = _convId.value
        if (id > 0) return id
        val newId = c.chatEngine.newConversation(pendingMode.value)
        pendingTarget.value?.let { t -> c.db.conversations().get(newId)?.let { c.db.conversations().update(it.copy(modelTarget = t)) } }
        _convId.value = newId
        return newId
    }

    // ------------------------------------------------------------------ sending

    fun send() {
        val text = draft.value.trim()
        val atts = attachments.value
        if (text.isEmpty() && atts.isEmpty()) return
        if (_convId.value > 0 && c.chatEngine.isBusy(_convId.value)) return
        viewModelScope.launch {
            val id = ensureConversation()
            draft.value = ""; attachments.value = emptyList()
            c.db.conversations().setDraft(id, "")
            if (atts.isEmpty() && handleLocalCommand(id, text)) return@launch
            val finalText = text.ifEmpty { if (atts.any { it.kind == "image" }) "What's in this image?" else "Summarise the attached document." }
            c.chatEngine.send(id, finalText, atts)
        }
    }

    fun sendText(text: String) { draft.value = text; send() }

    fun stop() { _convId.value.takeIf { it > 0 }?.let { c.chatEngine.stop(it) } }
    fun regenerate() { _convId.value.takeIf { it > 0 }?.let { c.chatEngine.regenerate(it) } }
    fun editAndResend(messageId: Long, text: String) { _convId.value.takeIf { it > 0 }?.let { c.chatEngine.editAndResend(it, messageId, text) } }

    // ------------------------------------------------------------------ on-device commands

    private suspend fun insertCommand(id: Long, text: String, card: ChatCard) {
        c.db.messages().insert(MessageEntity(conversationId = id, role = Roles.USER, content = text, status = MsgStatus.COMMAND))
        c.db.messages().insert(MessageEntity(conversationId = id, role = Roles.CARD, content = card.encode()))
        c.db.conversations().get(id)?.let { conv ->
            if (conv.title == "New chat") c.db.conversations().update(conv.copy(title = text.take(48)))
        }
        c.db.conversations().touch(id)
    }

    /** Handles memory and reminder commands locally. Returns true when handled. */
    private suspend fun handleLocalCommand(id: Long, text: String): Boolean {
        val s = c.settings.current()
        val profile = c.settings.currentProfile()
        val conv = c.db.conversations().get(id)

        MemoryCommandParser.parse(text)?.let { cmd ->
            val card: ChatCard = when (cmd) {
                is MemoryCommand.Save -> when {
                    !s.memoryEnabled || !profile.allowMemory -> ChatCard.MemorySave(cmd.fact, cmd.category, cmd.key, state = "blocked", note = "Memory is turned off, so nothing was saved. Turn it on in the Memory tab.")
                    conv?.incognito == true -> ChatCard.MemorySave(cmd.fact, cmd.category, cmd.key, state = "blocked", note = "This chat is private, so nothing is remembered from it. Say \"You can remember this conversation\" to change that.")
                    cmd.sensitiveReason != null -> ChatCard.MemorySave(cmd.fact, cmd.category, cmd.key, cmd.sensitiveReason)
                    else -> saveMemory(cmd.fact, cmd.category, cmd.key, false)
                }
                is MemoryCommand.Forget -> forgetCard(cmd.query)
                MemoryCommand.ShowAll -> ChatCard.Info("What I remember about you", memorySummary(), "memory")
                MemoryCommand.DontRememberConversation -> {
                    conv?.let { c.db.conversations().update(it.copy(incognito = true)) }
                    ChatCard.Info("Private chat", "Got it. Personal memory is not used in this chat and nothing from it will be saved to memory. The chat itself stays in your history unless you delete it.", "private")
                }
                MemoryCommand.RememberConversationAgain -> {
                    conv?.let { c.db.conversations().update(it.copy(incognito = false)) }
                    ChatCard.Info("Memory on for this chat", "Personal memory is used in this chat again. Nothing is saved unless you say \"Remember that …\".", "memory")
                }
                is MemoryCommand.UpdateAge -> ageCard(cmd.newAge)
                is MemoryCommand.SetHabitReminders -> {
                    c.settings.update { it.copy(useHabitsForReminders = cmd.enabled) }
                    ChatCard.Info("Reminders", if (cmd.enabled) "Scheduled AI tasks will use your saved habits, routine and goals again." else "Scheduled AI tasks will no longer use your habits, routine or other saved memory. Your memories themselves are unchanged.", "task")
                }
                is MemoryCommand.SetMemoryEnabled -> {
                    c.settings.update { it.copy(memoryEnabled = cmd.enabled) }
                    ChatCard.Info("Memory", if (cmd.enabled) "Memory is on. I'll use saved details when they help, and only save what you ask me to." else "Memory is off. Saved memories are kept but not used, and nothing new will be saved. Delete them in the Memory tab if you want.", "memory")
                }
            }
            insertCommand(id, text, card)
            return true
        }

        if (ScheduleParser.looksLikeSchedule(text)) {
            val zone = profile.timeZone.ifBlank { s.defaultTimeZone }
            val now = ZonedDateTime.now(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("Asia/Karachi")))
            val morning = runCatching { LocalTime.parse(profile.wakeTime) }.getOrNull()?.plusMinutes(15) ?: LocalTime.of(7, 0)
            val ctx = ScheduleContext(
                now = now, birthday = profile.birthMonthDay(), morning = morning,
                evening = runCatching { LocalTime.parse(s.eveningTime) }.getOrDefault(LocalTime.of(19, 0)),
                defaultTime = runCatching { LocalTime.parse(s.defaultReminderTime) }.getOrDefault(LocalTime.of(9, 0)),
            )
            when (val r = ScheduleParser.parse(text, ctx)) {
                is ScheduleParse.Draft -> { insertCommand(id, text, ChatCard.Task(text, r.draft)); return true }
                is ScheduleParse.Problem -> { insertCommand(id, text, ChatCard.Task(text, problem = r.message)); return true }
                ScheduleParse.NotACommand -> Unit
            }
        }
        return false
    }

    private suspend fun saveMemory(fact: String, category: String, key: String?, sensitive: Boolean): ChatCard.MemorySave {
        c.memory.save(fact, category, key, sensitive, "chat")
        var note: String? = null
        MemoryCommandParser.birthdayIn(fact)?.let { b ->
            c.settings.updateProfile { p ->
                val existingYear = p.birthLocalDate()?.year
                val year = b.year ?: existingYear
                p.copy(birthDate = if (year != null) "%04d-%02d-%02d".format(year, b.monthDay.monthValue, b.monthDay.dayOfMonth) else "--%02d-%02d".format(b.monthDay.monthValue, b.monthDay.dayOfMonth))
            }
            val age = c.settings.currentProfile().age()
            note = "Birthday also updated in your profile" + (age?.let { ". Your age is now calculated automatically: $it." } ?: ". Add your birth year to calculate your age automatically.")
        }
        return ChatCard.MemorySave(fact, category, key, state = "saved", note = note)
    }

    private suspend fun forgetCard(query: String): ChatCard.MemoryForget {
        val matches = c.memory.search(query)
        val p = c.settings.currentProfile()
        val q = query.lowercase()
        val fields = buildList {
            if (Regex("birthday|birth|born|dob").containsMatchIn(q) && p.birthDate.isNotBlank()) add("birthday")
            if (Regex("\\bage\\b").containsMatchIn(q) && p.statedAge != null) add("age")
            if (Regex("\\bname\\b").containsMatchIn(q) && (p.fullName.isNotBlank() || p.preferredName.isNotBlank())) add("name")
            if (Regex("habit").containsMatchIn(q) && p.habits.isNotBlank()) add("habits")
            if (Regex("routine").containsMatchIn(q) && p.routine.isNotBlank()) add("routine")
            if (Regex("goal").containsMatchIn(q) && p.goals.isNotBlank()) add("goals")
            if (Regex("interest").containsMatchIn(q) && p.interests.isNotBlank()) add("interests")
            if (Regex("city|country|location|live").containsMatchIn(q) && (p.city.isNotBlank() || p.country.isNotBlank())) add("location")
            if (Regex("gender").containsMatchIn(q) && p.gender.isNotBlank()) add("gender")
        }
        return ChatCard.MemoryForget(query, matches, fields, state = if (matches.isEmpty() && fields.isEmpty()) "none" else "pending")
    }

    private suspend fun ageCard(newAge: Int?): ChatCard.Info {
        val p = c.settings.currentProfile()
        val dob = p.birthLocalDate()
        if (newAge == null) {
            return when {
                dob != null -> ChatCard.Info("Your age", "You are ${p.age()} (born ${dob.dayOfMonth} ${dob.month.name.lowercase().replaceFirstChar { it.uppercase() }} ${dob.year}). It's calculated from your date of birth, so it updates by itself every birthday.", "person")
                p.statedAge != null -> ChatCard.Info("Your age", "I don't have your full date of birth, so I'm counting forward from the age you gave (${p.statedAge}). Current estimate: ${p.age()}. Say \"Remember that I was born on 16 July 2007\" (with your real date) for an exact age.", "person")
                else -> ChatCard.Info("Your age", "I don't know your age or date of birth yet. Say \"My age is 19\" or \"Remember that I was born on 16 July 2007\", or add it in Memory → Profile.", "person")
            }
        }
        if (dob != null && p.age() != newAge) {
            return ChatCard.Info("Age not changed", "Your saved date of birth (${dob}) gives an age of ${p.age()}, not $newAge. If the date is wrong, fix it in Memory → Profile and the age will follow.", "person")
        }
        c.settings.updateProfile { it.copy(statedAge = newAge, statedAgeAt = LocalDate.now().toString()) }
        return ChatCard.Info("Age updated", "Saved: you're $newAge. Add your birthday so it increases automatically.", "person")
    }

    private suspend fun memorySummary(): String {
        val s = c.settings.current()
        val p = c.settings.currentProfile()
        val items = c.memory.all()
        return buildString {
            if (!s.memoryEnabled) append("Memory is currently OFF (nothing is used or saved).\n\n")
            val name = listOf(p.fullName, p.preferredName.takeIf { it.isNotBlank() }?.let { "(\"$it\")" }).filterNotNull().filter { it.isNotBlank() }.joinToString(" ")
            if (name.isNotBlank()) append("• Name: $name\n")
            p.age()?.let { append("• Age: $it") ; p.birthMonthDay()?.let { b -> append(" — birthday ${b.dayOfMonth} ${b.month.name.lowercase().replaceFirstChar { c -> c.uppercase() }}") }; append('\n') }
            listOf("City" to p.city, "Country" to p.country, "Language" to p.language, "Study/work" to p.status, "Goals" to p.goals,
                "Interests" to p.interests, "Habits" to p.habits, "Routine" to p.routine, "Wake" to p.wakeTime, "Sleep" to p.sleepTime)
                .filter { it.second.isNotBlank() }.forEach { append("• ${it.first}: ${it.second}\n") }
            if (items.isNotEmpty()) {
                append("\nSaved facts:\n")
                items.groupBy { it.category }.forEach { (cat, list) -> list.forEach { append("• [$cat] ${it.content}\n") } }
            }
            if (isBlank()) append("Nothing yet. Say \"Remember that …\" or fill in your profile in the Memory tab.")
            else append("\nEdit or delete any of this in the Memory tab.")
        }.trim()
    }

    // ------------------------------------------------------------------ card actions

    fun updateCard(msg: MessageEntity, card: ChatCard) = viewModelScope.launch { c.db.messages().update(msg.copy(content = card.encode())) }

    fun confirmTask(msg: MessageEntity, card: ChatCard.Task) = viewModelScope.launch {
        val d = card.draft ?: return@launch
        val s = c.settings.current()
        val zone = c.settings.currentProfile().timeZone.ifBlank { s.defaultTimeZone }
        val needsNet = if (d.type == "ai_action") c.router.resolve(ResponseMode.NORMAL, null).getOrNull()?.provider?.requiresInternet == true else false
        val t = c.tasks.createFromDraft(d, zone, null, requiresInternet = needsNet, allowOnline = false)
        c.db.messages().update(msg.copy(content = card.copy(state = "created", taskId = t.id).encode()))
        if (!c.scheduler.canExact()) message.value = "Allow \"Alarms & reminders\" for Fendaro AI so reminders fire exactly on time (Settings → Reminders)."
        else if (needsNet) message.value = "This AI task would use an online model. Open the task to allow internet use or pick an on-device model."
    }

    fun dismissCard(msg: MessageEntity, card: ChatCard) = viewModelScope.launch {
        val updated = when (card) {
            is ChatCard.Task -> card.copy(state = "dismissed")
            is ChatCard.MemorySave -> card.copy(state = "cancelled")
            is ChatCard.MemoryForget -> card.copy(state = "cancelled")
            else -> card
        }
        c.db.messages().update(msg.copy(content = updated.encode()))
    }

    /** "Ask the AI instead" — treat a misdetected command as a normal message. */
    fun sendToAi(msg: MessageEntity, card: ChatCard) = viewModelScope.launch {
        val id = _convId.value.takeIf { it > 0 } ?: return@launch
        val req = when (card) { is ChatCard.Task -> card.request; else -> return@launch }
        c.db.messages().delete(msg.id)
        c.db.messages().list(id).lastOrNull { it.role == Roles.USER && it.content == req && it.status == MsgStatus.COMMAND }?.let { c.db.messages().delete(it.id) }
        c.chatEngine.send(id, req, emptyList())
    }

    fun confirmMemorySave(msg: MessageEntity, card: ChatCard.MemorySave) = viewModelScope.launch {
        val saved = saveMemory(card.fact, card.category, card.key, card.sensitiveReason != null)
        c.db.messages().update(msg.copy(content = saved.copy(sensitiveReason = card.sensitiveReason).encode()))
    }

    fun undoMemorySave(msg: MessageEntity, card: ChatCard.MemorySave) = viewModelScope.launch {
        c.memory.all().filter { it.content == card.fact }.forEach { c.memory.delete(it.id) }
        c.db.messages().update(msg.copy(content = card.copy(state = "cancelled", note = "Removed from memory.").encode()))
    }

    fun confirmForget(msg: MessageEntity, card: ChatCard.MemoryForget) = viewModelScope.launch {
        card.matches.forEach { c.memory.delete(it.id) }
        if (card.profileFields.isNotEmpty()) c.settings.updateProfile { p ->
            var n = p
            card.profileFields.forEach { f ->
                n = when (f) {
                    "birthday" -> n.copy(birthDate = "")
                    "age" -> n.copy(statedAge = null, statedAgeAt = "")
                    "name" -> n.copy(fullName = "", preferredName = "")
                    "habits" -> n.copy(habits = "")
                    "routine" -> n.copy(routine = "", wakeTime = "", sleepTime = "")
                    "goals" -> n.copy(goals = "")
                    "interests" -> n.copy(interests = "")
                    "location" -> n.copy(city = "", country = "")
                    "gender" -> n.copy(gender = "")
                    else -> n
                }
            }
            n
        }
        c.db.messages().update(msg.copy(content = card.copy(state = "deleted").encode()))
    }

    // ------------------------------------------------------------------ conversation management

    fun setMode(modeId: String) = viewModelScope.launch {
        val id = _convId.value
        if (id <= 0) { pendingMode.value = modeId; return@launch }
        c.db.conversations().get(id)?.let { c.db.conversations().update(it.copy(mode = modeId)) }
    }

    fun setModel(target: ModelTarget?) = viewModelScope.launch {
        val id = _convId.value
        if (id <= 0) { pendingTarget.value = target?.encode(); return@launch }
        c.db.conversations().get(id)?.let { c.db.conversations().update(it.copy(modelTarget = target?.encode())) }
    }

    fun rename(conv: ConversationEntity, title: String) = viewModelScope.launch { c.db.conversations().update(conv.copy(title = title.trim().take(80))) }
    fun togglePin(conv: ConversationEntity) = viewModelScope.launch { c.db.conversations().update(conv.copy(pinned = !conv.pinned)) }
    fun toggleArchive(conv: ConversationEntity) = viewModelScope.launch {
        c.db.conversations().update(conv.copy(archived = !conv.archived))
        if (conv.id == _convId.value && !conv.archived) newChat()
    }
    fun delete(conv: ConversationEntity) = viewModelScope.launch {
        c.chatEngine.stop(conv.id)
        c.documents.forConversationOnce(conv.id).forEach { c.documents.delete(it.id) }
        c.db.conversations().delete(conv.id)
        if (conv.id == _convId.value) newChat()
    }
    fun setPrivate(on: Boolean) = viewModelScope.launch {
        val id = ensureConversation()
        c.db.conversations().get(id)?.let { c.db.conversations().update(it.copy(incognito = on)) }
    }

    // ------------------------------------------------------------------ attachments

    fun addImage(uri: Uri) = viewModelScope.launch {
        attaching.value = true
        try {
            c.chatEngine.storeImage(uri)?.let { attachments.value = attachments.value + it } ?: run { message.value = "Couldn't read that image." }
        } finally { attaching.value = false }
    }

    fun addDocument(uri: Uri) = viewModelScope.launch {
        attaching.value = true
        try {
            val id = ensureConversation()
            val docId = c.documents.import(uri, id)
            val d = c.documents.get(docId)
            if (d?.status == "error") message.value = "Couldn't read ${d.name}: ${d.error}"
            else if (d != null) attachments.value = attachments.value + AttachmentRef("document", d.name, d.mime, docId = d.id)
        } finally { attaching.value = false }
    }

    fun removeAttachment(a: AttachmentRef) { attachments.value = attachments.value - a }

    fun detachDocument(d: DocumentEntity) = viewModelScope.launch { c.db.documents().update(d.copy(conversationId = null)) }

    // ------------------------------------------------------------------ export / share

    fun transcript(): String {
        val conv = conversation.value
        return buildString {
            append("# ").append(conv?.title ?: "Chat").append("\n\n")
            for (m in messages.value) {
                when (m.role) {
                    Roles.USER -> append("**You:** ").append(m.content).append("\n\n")
                    Roles.ASSISTANT -> append("**Fendaro** _(${m.source ?: ""})_:\n\n").append(splitReasoning(m.content).second).append("\n\n")
                    Roles.CARD -> ChatCard.decode(m.content)?.let { card ->
                        when (card) {
                            is ChatCard.Info -> append("> ").append(card.title).append(": ").append(card.text.replace("\n", "\n> ")).append("\n\n")
                            is ChatCard.Task -> append("> ").append(card.draft?.summary() ?: card.problem ?: "").append(" [${card.state}]\n\n")
                            is ChatCard.MemorySave -> append("> Memory: ").append(card.fact).append(" [${card.state}]\n\n")
                            is ChatCard.MemoryForget -> append("> Forget \"${card.query}\" [${card.state}]\n\n")
                        }
                    }
                }
            }
            append("---\nExported from Fendaro AI · ").append(Fmt.dateTime(System.currentTimeMillis()))
        }
    }

    // ------------------------------------------------------------------ code actions

    fun saveToWorkspace(lang: String, code: String) = viewModelScope.launch {
        val name = "snippet-" + System.currentTimeMillis() % 100000 + "." + Languages.extension(lang)
        c.db.creations().insertCode(CodeFileEntity(project = conversation.value?.title?.take(30) ?: "Chat snippets", name = name, language = lang.ifBlank { "text" }, content = code))
        message.value = "Saved to Create → Code workspace as $name"
    }

    fun runCode(lang: String, code: String) = viewModelScope.launch {
        val s = c.settings.current()
        val ep = s.endpoints.firstOrNull { it.enabled && it.companionUrl.isNotBlank() }
        val result = when {
            Languages.runnableOnPhone(lang) -> c.jsRunner.run(code)
            ep != null && Languages.runnableOnCompanion(lang) -> c.remoteRunner.run(ep.companionUrl, c.settings.decryptSecret(ep.companionTokenEnc), lang, code)
            else -> RunResult("", "Running $lang needs the Fendaro Companion on your laptop/VPS (Settings → Connections). JavaScript runs on the phone.", 1, 0, "—")
        }
        runResult.value = code to result.copy(output = result.output)
    }

    fun fixWithAi(code: String, result: RunResult) {
        runResult.value = null
        sendText("This code failed. Find the root cause and give me the corrected code.\n\n```\n$code\n```\n\nOutput/error (${result.where}):\n```\n${(result.error ?: "") + "\n" + result.output}\n```")
    }

    // ------------------------------------------------------------------ voice

    fun speak(m: MessageEntity) {
        val s = settings.value
        val problem = c.tts.speak(m.id, splitReasoning(m.content).second, s.ttsLanguage, s.ttsSpeed)
        if (problem != null) message.value = problem
    }

    fun stopSpeaking() = c.tts.stop()

    suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }
}

/** Typed helper for the task editor: a draft passed as a navigation argument. */
fun TaskDraft.toArg(): String = Uri.encode(AppJson.encodeToString(TaskDraft.serializer(), this))
