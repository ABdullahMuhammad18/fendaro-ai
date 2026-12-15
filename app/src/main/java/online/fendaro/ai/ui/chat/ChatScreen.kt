package online.fendaro.ai.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import online.fendaro.ai.IncomingShare
import online.fendaro.ai.chat.ChatCard
import online.fendaro.ai.chat.decodeAttachments
import online.fendaro.ai.code.Languages
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.ConversationEntity
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.data.db.MsgStatus
import online.fendaro.ai.data.db.Roles
import online.fendaro.ai.files.DocxWriter
import online.fendaro.ai.files.PdfTextWriter
import online.fendaro.ai.llm.ExecLocation
import online.fendaro.ai.llm.GenStats
import online.fendaro.ai.llm.ModelTarget
import online.fendaro.ai.llm.ResponseMode
import online.fendaro.ai.llm.local.EngineState
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.CodeAction
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.MarkdownText
import online.fendaro.ai.ui.components.Mime
import online.fendaro.ai.ui.components.Pill
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.TextInputDialog
import online.fendaro.ai.voice.SpeechInput
import java.io.ByteArrayOutputStream
import online.fendaro.ai.llm.splitReasoning
import online.fendaro.ai.ui.theme.MonoStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(nav: Nav, initialConversation: Long, share: MutableStateFlow<IncomingShare?>) {
    val app = LocalApp.current
    val vm: ChatViewModel = viewModel(key = "chat") { ChatViewModel(app, initialConversation) }
    LaunchedEffect(initialConversation) { if (initialConversation > 0 && vm.convId.value != initialConversation) vm.open(initialConversation) }

    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val snackbar = remember { SnackbarHostState() }

    val conv by vm.conversation.collectAsStateWithLifecycle()
    val convId by vm.convId.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val streaming by vm.streaming.collectAsStateWithLifecycle()
    val busySet by vm.busy.collectAsStateWithLifecycle()
    val online by vm.online.collectAsStateWithLifecycle()
    val engine by vm.engineState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val profile by app.settings.profile.collectAsStateWithLifecycle()
    val pendingMode by vm.pendingMode.collectAsStateWithLifecycle()
    val pendingTarget by vm.pendingTarget.collectAsStateWithLifecycle()
    val msg by vm.message.collectAsStateWithLifecycle()
    val runResult by vm.runResult.collectAsStateWithLifecycle()
    val busy = convId in busySet

    val mode = ResponseMode.of(conv?.mode ?: pendingMode ?: settings.defaultMode)
    val target = ModelTarget.decode(conv?.modelTarget ?: pendingTarget)

    var showModes by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<MessageEntity?>(null) }
    var menu by remember { mutableStateOf(false) }
    var pendingCodeSave by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingExport by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }

    LaunchedEffect(msg) { msg?.let { snackbar.showSnackbar(it); vm.message.value = null } }

    // Shared content from other apps
    val incoming by share.collectAsStateWithLifecycle()
    LaunchedEffect(incoming) {
        val s = incoming ?: return@LaunchedEffect
        vm.newChat()
        s.text?.let { vm.onDraftChange(it) }
        s.uri?.let { u -> if (s.mime?.startsWith("image/") == true) vm.addImage(u) else vm.addDocument(u) }
        share.value = null
    }

    val saveCode = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val p = pendingCodeSave; pendingCodeSave = null
        if (uri != null && p != null) Share.toast(ctx, if (Share.write(ctx, uri, p.second.toByteArray())) "Saved" else "Couldn't save")
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val p = pendingExport; pendingExport = null
        if (uri != null && p != null) Share.toast(ctx, if (Share.write(ctx, uri, p.first)) "Exported" else "Couldn't export")
    }
    val onCode: (CodeAction) -> Unit = { a ->
        when (a) {
            is CodeAction.Save -> { pendingCodeSave = a.lang to a.code; saveCode.launch("code." + Languages.extension(a.lang)) }
            is CodeAction.Run -> vm.runCode(a.lang, a.code)
            is CodeAction.ToWorkspace -> vm.saveToWorkspace(a.lang, a.code)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ConversationDrawer(vm, currentId = convId,
                onOpen = { vm.open(it); scope.launch { drawer.close() } },
                onNew = { vm.newChat(); scope.launch { drawer.close() } },
                onSettings = { scope.launch { drawer.close() }; nav.to("settings") })
        },
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(Icons.Outlined.Menu, "Chats") } },
                    title = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (conv?.incognito == true) { Icon(Icons.Outlined.Lock, "Private", Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
                                Text(conv?.title ?: "New chat", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    mode.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { showModes = true }.padding(horizontal = 2.dp)
                                )
                                Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                ModelLabel(target, settings.autoModelByMode, Modifier.clickable { scope.launch { vm.refreshModels() }; showModels = true })
                                if (!online) Icon(Icons.Outlined.WifiOff, "Offline", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { vm.newChat() }) { Icon(Icons.Outlined.EditNote, "New chat") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem(text = { Text(if (conv?.incognito == true) "Remember this chat" else "Don't remember this chat") },
                                    leadingIcon = { Icon(Icons.Outlined.Lock, null) }, onClick = { menu = false; vm.setPrivate(conv?.incognito != true) })
                                DropdownMenuItem(text = { Text("Share as text") }, leadingIcon = { Icon(Icons.Outlined.Share, null) }, enabled = messages.isNotEmpty(),
                                    onClick = { menu = false; Share.text(ctx, vm.transcript(), conv?.title ?: "Chat") })
                                listOf("PDF", "DOCX", "Markdown", "TXT").forEach { f ->
                                    DropdownMenuItem(text = { Text("Export $f") }, leadingIcon = { Icon(Icons.Outlined.SaveAlt, null) }, enabled = messages.isNotEmpty(), onClick = {
                                        menu = false
                                        val title = conv?.title ?: "Chat"
                                        val md = vm.transcript()
                                        val (bytes, ext) = when (f) {
                                            "PDF" -> ByteArrayOutputStream().also { PdfTextWriter.write(title, md, it) }.toByteArray() to "pdf"
                                            "DOCX" -> DocxWriter.write(title, md) to "docx"
                                            "Markdown" -> md.toByteArray() to "md"
                                            else -> md.replace("**", "").toByteArray() to "txt"
                                        }
                                        pendingExport = bytes to ext
                                        exportFile.launch(title.replace(Regex("[^\\w\\- ]"), "").take(40).ifBlank { "chat" } + "." + ext)
                                    })
                                }
                                DropdownMenuItem(text = { Text("Settings") }, leadingIcon = { Icon(Icons.Outlined.Settings, null) }, onClick = { menu = false; nav.to("settings") })
                            }
                        }
                    },
                )
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
                EngineBanner(engine)
                Box(Modifier.weight(1f)) {
                    if (messages.isEmpty()) {
                        Welcome(profile.displayName(), engine, onSuggestion = { vm.sendText(it) }, onModels = { nav.to("settings/models") })
                    } else {
                        MessageList(
                            messages, streaming, busy, settings.showReasoning,
                            onEdit = { editing = it },
                            onRegenerate = { vm.regenerate() },
                            onSpeak = { vm.speak(it) },
                            onStopSpeak = { vm.stopSpeaking() },
                            onCode = onCode,
                            vm = vm, nav = nav,
                        )
                    }
                }
                Composer(vm, busy, settings.speechLanguage)
            }
        }
    }

    if (showModes) ModeSheet(mode, onPick = { vm.setMode(it.id); showModes = false }, onDismiss = { showModes = false }, onEdit = { showModes = false; nav.to("settings/modes") })
    if (showModels) ModelSheet(vm, target, onPick = { vm.setModel(it); showModels = false }, onDismiss = { showModels = false }, onManage = { showModels = false; nav.to("settings/models") })
    editing?.let { m ->
        TextInputDialog("Edit message", initial = m.content, singleLine = false, confirm = "Send", onDismiss = { editing = null }) { vm.editAndResend(m.id, it) }
    }
    runResult?.let { (code, r) ->
        AlertDialog(
            onDismissRequest = { vm.runResult.value = null },
            title = { Text(if (r.exitCode == 0) "Output" else "Error (exit ${r.exitCode})") },
            text = {
                Column {
                    Text("${r.where} · ${r.millis} ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text((r.output + (r.error?.let { "\n$it" } ?: "")).ifBlank { "(no output)" }, style = MonoStyle,
                            modifier = Modifier.heightIn(max = 360.dp).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(8.dp))
                    }
                }
            },
            confirmButton = { if (r.exitCode != 0) TextButton(onClick = { vm.fixWithAi(code, r) }) { Text("Fix with AI") } },
            dismissButton = { TextButton(onClick = { vm.runResult.value = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun ModelLabel(target: ModelTarget?, auto: Boolean, modifier: Modifier) {
    Text(
        when {
            target == null -> if (auto) "Auto model" else "Default model"
            target.kind == ModelTarget.Kind.LOCAL -> "On-device"
            else -> target.model.ifBlank { "Remote" }
        },
        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).padding(horizontal = 2.dp)
    )
}

@Composable
private fun EngineBanner(state: EngineState) {
    when (state) {
        is EngineState.Loading -> Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text("Loading ${state.name} into memory…", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 4.dp))
        }
        is EngineState.Failed -> Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
            Text(state.message, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
        }
        else -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Welcome(name: String, engine: EngineState, onSuggestion: (String) -> Unit, onModels: () -> Unit) {
    val app = LocalApp.current
    val models by app.models.models.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val hasModel = models.any { it.status == "ready" } || settings.endpoints.any { it.enabled }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text("F", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
        Text(if (name.isNotBlank()) "Hi $name. What do you need?" else "What do you need?", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text("Private by default — answers run on your phone unless you choose a laptop, VPS or API model.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (!hasModel) {
            Spacer(Modifier.height(20.dp))
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("No model yet", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text("Download a free on-device model (≈1 GB, one time) to chat fully offline. Reminders and memory commands already work.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onModels) { Text("Get a model") }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "Explain how compound interest works with an example",
                "Remind me to study every day at 7:30 PM",
                "Write a Python function to remove duplicates from a list",
                "Give me 5 maths questions on quadratic equations",
                "What do you remember about me?",
            ).forEach { s -> AssistChip(onClick = { onSuggestion(s) }, label = { Text(s, maxLines = 2) }) }
        }
        if (engine is EngineState.Unavailable) {
            Spacer(Modifier.height(16.dp))
            Text("The on-device engine could not start on this phone. You can still use a laptop/VPS model.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MessageList(
    messages: List<MessageEntity>,
    streaming: Map<Long, String>,
    busy: Boolean,
    showReasoning: Boolean,
    onEdit: (MessageEntity) -> Unit,
    onRegenerate: () -> Unit,
    onSpeak: (MessageEntity) -> Unit,
    onStopSpeak: () -> Unit,
    onCode: (CodeAction) -> Unit,
    vm: ChatViewModel,
    nav: Nav,
) {
    val state = rememberLazyListState()
    val app = LocalApp.current
    val speakingId by app.tts.speakingId.collectAsStateWithLifecycle()
    val lastAssistantId = messages.lastOrNull { it.role == Roles.ASSISTANT }?.id
    val streamLen = streaming.values.sumOf { it.length }
    // Follow the stream unless the user scrolled up.
    LaunchedEffect(messages.size, streamLen) {
        if (messages.isEmpty()) return@LaunchedEffect
        val lastVisible = state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (lastVisible >= messages.size - 2 || streamLen == 0) state.scrollToItem(messages.size - 1, Int.MAX_VALUE / 2)
    }
    LazyColumn(state = state, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.fillMaxSize()) {
        items(messages, key = { it.id }) { m ->
            when (m.role) {
                Roles.USER -> UserBubble(m, onEdit)
                Roles.CARD -> ChatCard.decode(m.content)?.let { CardView(m, it, vm, nav) }
                else -> AssistantMessage(
                    m, streaming[m.id], isLast = m.id == lastAssistantId, busy = busy, showReasoning = showReasoning,
                    speaking = speakingId == m.id, onRegenerate = onRegenerate, onSpeak = { onSpeak(m) }, onStopSpeak = onStopSpeak, onCode = onCode
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserBubble(m: MessageEntity, onEdit: (MessageEntity) -> Unit) {
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    val atts = remember(m.attachments) { decodeAttachments(m.attachments) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (atts.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 4.dp)) {
                atts.forEach { a -> Pill(a.name.take(24), icon = if (a.kind == "image") Icons.Outlined.Image else Icons.Outlined.Description) }
            }
        }
        Box {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp),
                modifier = Modifier.widthIn(max = 320.dp).combinedClickable(onClick = {}, onLongClick = { menu = true }),
            ) {
                Text(m.content, Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text("Copy") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = { clipboard.setText(AnnotatedString(m.content)); menu = false })
                if (m.status != MsgStatus.COMMAND) DropdownMenuItem(text = { Text("Edit & resend") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = { menu = false; onEdit(m) })
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    m: MessageEntity, streamText: String?, isLast: Boolean, busy: Boolean, showReasoning: Boolean, speaking: Boolean,
    onRegenerate: () -> Unit, onSpeak: () -> Unit, onStopSpeak: () -> Unit, onCode: (CodeAction) -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    val text = streamText ?: m.content
    val isStreaming = m.status == MsgStatus.STREAMING
    val stats = remember(m.stats) { m.stats?.let { runCatching { AppJson.decodeFromString(GenStats.serializer(), it) }.getOrNull() } }
    Column(Modifier.fillMaxWidth()) {
        SourceRow(m.source, stats, m.status)
        Spacer(Modifier.height(4.dp))
        when {
            m.status == MsgStatus.ERROR -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(14.dp)) {
                Text(m.content, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
            }
            isStreaming && text.isEmpty() -> TypingDots()
            else -> SelectionContainer { MarkdownText(text, showReasoning = showReasoning, streaming = isStreaming, onCodeAction = onCode) }
        }
        if (!isStreaming && m.status != MsgStatus.ERROR) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallAction(Icons.Outlined.ContentCopy, "Copy") { clipboard.setText(AnnotatedString(splitReasoning(m.content).second)) }
                if (speaking) SmallAction(Icons.Outlined.Stop, "Stop reading", onStopSpeak) else SmallAction(Icons.AutoMirrored.Outlined.VolumeUp, "Read aloud", onSpeak)
                SmallAction(Icons.Outlined.Share, "Share") { Share.text(ctx, splitReasoning(m.content).second) }
                if (isLast && !busy) SmallAction(Icons.Outlined.Refresh, "Regenerate", onRegenerate)
                if (m.status == MsgStatus.STOPPED) Text("Stopped", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stats?.finish == "length") Text("Reached max length", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else if (m.status == MsgStatus.ERROR && isLast && !busy) {
            TextButton(onClick = onRegenerate) { Text("Try again") }
        }
    }
}

@Composable
private fun SourceRow(source: String?, stats: GenStats?, status: String) {
    val loc = when {
        source == null -> null
        source.startsWith(ExecLocation.ON_DEVICE.label) -> ExecLocation.ON_DEVICE
        source.startsWith(ExecLocation.LOCAL_COMPUTER.label) -> ExecLocation.LOCAL_COMPUTER
        source.startsWith(ExecLocation.VPS.label) -> ExecLocation.VPS
        source.startsWith(ExecLocation.EXTERNAL_API.label) -> ExecLocation.EXTERNAL_API
        else -> null
    }
    val icon: ImageVector = when (loc) {
        ExecLocation.ON_DEVICE -> Icons.Outlined.PhoneAndroid
        ExecLocation.LOCAL_COMPUTER -> Icons.Outlined.Computer
        ExecLocation.VPS -> Icons.Outlined.Dns
        ExecLocation.EXTERNAL_API -> Icons.Outlined.Cloud
        null -> Icons.Outlined.PhoneAndroid
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(5.dp))
        val speed = stats?.takeIf { it.outputTokens > 0 && it.tokensPerSecond > 0 }?.let { " · %.1f tok/s".format(it.tokensPerSecond) } ?: ""
        Text((source ?: "Fendaro") + speed, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TypingDots() {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        repeat(3) { Box(Modifier.size(7.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), CircleShape)) }
    }
}

@Composable
private fun SmallAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(38.dp)) { Icon(icon, label, Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
}

// ---------------------------------------------------------------------- composer

@Composable
private fun Composer(vm: ChatViewModel, busy: Boolean, speechLanguage: String) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val draft by vm.draft.collectAsStateWithLifecycle()
    val atts by vm.attachments.collectAsStateWithLifecycle()
    val docs by vm.documents.collectAsStateWithLifecycle()
    val attaching by vm.attaching.collectAsStateWithLifecycle()
    val speech by app.speech.state.collectAsStateWithLifecycle()
    var plus by remember { mutableStateOf(false) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::addImage) }
    val pickDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::addDocument) }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) vm.message.value = "Microphone permission is needed for voice input."
    }
    LaunchedEffect(speech) { (speech as? SpeechInput.State.Error)?.let { vm.message.value = it.message; app.speech.cancel() } }

    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp)) {
        val docChips = docs.filter { d -> atts.none { it.docId == d.id } }
        if (atts.isNotEmpty() || docChips.isNotEmpty() || attaching) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (attaching) Pill("Reading file…")
                atts.forEach { a ->
                    InputChip(selected = false, onClick = { vm.removeAttachment(a) }, label = { Text(a.name.take(22)) },
                        leadingIcon = { Icon(if (a.kind == "image") Icons.Outlined.Image else Icons.Outlined.Description, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Outlined.Close, "Remove", Modifier.size(16.dp)) })
                }
                docChips.forEach { d ->
                    InputChip(selected = true, onClick = { vm.detachDocument(d) }, label = { Text(d.name.take(22)) },
                        leadingIcon = { Icon(Icons.Outlined.Description, null, Modifier.size(16.dp)) },
                        trailingIcon = { Icon(Icons.Outlined.Close, "Detach", Modifier.size(16.dp)) })
                }
            }
        }
        val listening = speech is SpeechInput.State.Listening
        if (listening) {
            Text((speech as SpeechInput.State.Listening).partial.ifBlank { "Listening… release to send to the text box" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, bottom = 4.dp))
        }
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(4.dp)) {
                Box {
                    IconButton(onClick = { plus = true }) { Icon(Icons.Outlined.Add, "Attach") }
                    DropdownMenu(plus, { plus = false }) {
                        DropdownMenuItem(text = { Text("Image or screenshot") }, leadingIcon = { Icon(Icons.Outlined.Image, null) }, onClick = {
                            plus = false; pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        })
                        DropdownMenuItem(text = { Text("Document (PDF, DOCX, TXT, CSV, MD)") }, leadingIcon = { Icon(Icons.Outlined.AttachFile, null) }, onClick = {
                            plus = false
                            pickDoc.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/*", "text/csv", "text/markdown", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "image/*"))
                        })
                    }
                }
                TextField(
                    value = draft, onValueChange = vm::onDraftChange,
                    placeholder = { Text("Message Fendaro") },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp, max = 180.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
                if (draft.isBlank() && atts.isEmpty() && !busy) {
                    // Push-to-talk: hold to speak, release to stop.
                    Box(
                        Modifier.size(48.dp).clip(CircleShape)
                            .background(if (listening) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .pointerInput(speechLanguage) {
                                awaitEachGesture {
                                    awaitFirstDown()
                                    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                                        micPerm.launch(Manifest.permission.RECORD_AUDIO)
                                    } else if (!app.speech.available()) {
                                        vm.message.value = "No speech recognition service on this phone."
                                    } else {
                                        app.speech.start(speechLanguage) { text -> vm.onDraftChange((vm.draft.value + " " + text).trim()) }
                                        waitForUpOrCancellation()
                                        app.speech.finish()
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Outlined.Mic, "Hold to talk", tint = if (listening) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (busy) {
                    FilledIconButton(onClick = vm::stop, modifier = Modifier.padding(4.dp)) { Icon(Icons.Outlined.Stop, "Stop") }
                } else {
                    FilledIconButton(onClick = vm::send, modifier = Modifier.padding(4.dp), enabled = !attaching) { Icon(Icons.AutoMirrored.Outlined.Send, "Send") }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- sheets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModeSheet(current: ResponseMode, onPick: (ResponseMode) -> Unit, onDismiss: () -> Unit, onEdit: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Response mode", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(8.dp))
        ResponseMode.entries.forEach { m ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(m) }.padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(m.title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (m == current) FontWeight.Bold else FontWeight.Normal)
                    Text(m.short, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (m == current) Pill("Current")
            }
        }
        TextButton(onClick = onEdit, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Edit custom prompt & defaults") }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(vm: ChatViewModel, current: ModelTarget?, onPick: (ModelTarget?) -> Unit, onDismiss: () -> Unit, onManage: () -> Unit) {
    val options by vm.modelOptions.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Model for this chat", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.height(8.dp))
        ModelRow("Auto", "Picks the model assigned to this mode in Settings", Icons.Outlined.PhoneAndroid, current == null) { onPick(null) }
        options.forEach { o ->
            val icon = when (o.location) {
                ExecLocation.ON_DEVICE -> Icons.Outlined.PhoneAndroid; ExecLocation.LOCAL_COMPUTER -> Icons.Outlined.Computer
                ExecLocation.VPS -> Icons.Outlined.Dns; ExecLocation.EXTERNAL_API -> Icons.Outlined.Cloud
            }
            ModelRow(o.title, o.subtitle + " · " + o.roles.joinToString { it.title }, icon, current == o.target) { onPick(o.target) }
        }
        if (options.isEmpty()) Text("No models yet. Download one or connect your laptop/VPS.", Modifier.padding(20.dp), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onManage, modifier = Modifier.padding(horizontal = 12.dp)) { Text("Manage models & connections") }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ModelRow(title: String, subtitle: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
        if (selected) Pill("Selected")
    }
}

// ---------------------------------------------------------------------- drawer

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationDrawer(vm: ChatViewModel, currentId: Long, onOpen: (Long) -> Unit, onNew: () -> Unit, onSettings: () -> Unit) {
    val list by vm.conversations.collectAsStateWithLifecycle()
    val q by vm.search.collectAsStateWithLifecycle()
    val archived by vm.showArchived.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<ConversationEntity?>(null) }
    var deleting by remember { mutableStateOf<ConversationEntity?>(null) }
    ModalDrawerSheet(Modifier.width(310.dp)) {
        Column(Modifier.statusBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Fendaro AI", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 8.dp))
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Settings") }
            }
            OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Icon(Icons.Outlined.EditNote, null); Spacer(Modifier.width(8.dp)); Text("New chat")
            }
            OutlinedTextField(
                q, { vm.search.value = it }, placeholder = { Text("Search chats") }, singleLine = true,
                leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)
            )
            Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !archived, onClick = { vm.showArchived.value = false }, label = { Text("Chats") })
                FilterChip(selected = archived, onClick = { vm.showArchived.value = true }, label = { Text("Archived") })
            }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            if (list.isEmpty()) item {
                Text(if (q.isBlank()) "No chats yet." else "No chats match \"$q\".", Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(list, key = { it.id }) { c ->
                var menu by remember { mutableStateOf(false) }
                Box {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (c.id == currentId) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .combinedClickable(onClick = { onOpen(c.id) }, onLongClick = { menu = true })
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (c.pinned) { Icon(Icons.Outlined.PushPin, "Pinned", Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)) }
                        if (c.incognito) { Icon(Icons.Outlined.Lock, "Private", Modifier.size(14.dp)); Spacer(Modifier.width(6.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Text(Fmt.relative(c.updatedAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.MoreVert, "Options", Modifier.size(18.dp)) }
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = { menu = false; renaming = c })
                        DropdownMenuItem(text = { Text(if (c.pinned) "Unpin" else "Pin") }, leadingIcon = { Icon(Icons.Outlined.PushPin, null) }, onClick = { menu = false; vm.togglePin(c) })
                        DropdownMenuItem(text = { Text(if (c.archived) "Unarchive" else "Archive") }, leadingIcon = { Icon(if (c.archived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, null) }, onClick = { menu = false; vm.toggleArchive(c) })
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error) }, onClick = { menu = false; deleting = c })
                    }
                }
            }
        }
    }
    renaming?.let { c -> TextInputDialog("Rename chat", c.title, "Title", onDismiss = { renaming = null }) { vm.rename(c, it) } }
    deleting?.let { c -> ConfirmDialog("Delete chat?", "\"${c.title}\" and its attached files will be permanently deleted from this phone.", "Delete", true, onDismiss = { deleting = null }) { vm.delete(c) } }
}
