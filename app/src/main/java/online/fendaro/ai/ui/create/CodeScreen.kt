package online.fendaro.ai.ui.create

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import online.fendaro.ai.chat.AttachmentRef
import online.fendaro.ai.code.Languages
import online.fendaro.ai.code.RunResult
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.CodeFileEntity
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.EmptyState
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.TextInputDialog
import online.fendaro.ai.ui.theme.MonoStyle

@Composable
fun CodeScreen(nav: Nav, id: Long) {
    if (id <= 0) CodeList(nav) else CodeEditor(nav, id)
}

@Composable
private fun CodeList(nav: Nav) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val files by app.db.creations().observeCode().collectAsStateWithLifecycle(initialValue = emptyList())
    var creating by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { BackTopBar("Code workspace", { nav.back() }) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { creating = true }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New file") }) },
    ) { pad ->
        if (files.isEmpty()) EmptyState(Icons.Outlined.Code, "No code files", "Create a file here or save code blocks from any chat with the box icon.", Modifier.padding(pad))
        else LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            files.groupBy { it.project }.forEach { (project, list) ->
                item { Text(project, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp)) }
                items(list, key = { it.id }) { f ->
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { nav.to("code/${f.id}") }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(f.name, style = MaterialTheme.typography.titleSmall)
                            Text("${f.language} · ${f.content.lines().size} lines · ${Fmt.relative(f.updatedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    if (creating) TextInputDialog("New file", "main.js", "File name with extension (e.g. app.py)", onDismiss = { creating = false }) { name ->
        scope.launch {
            val lang = when (name.substringAfterLast('.', "").lowercase()) {
                "js" -> "javascript"; "py" -> "python"; "kt" -> "kotlin"; "java" -> "java"; "ts" -> "typescript"; "sh" -> "bash"
                "c" -> "c"; "cpp" -> "cpp"; "html" -> "html"; "css" -> "css"; "sql" -> "sql"; "go" -> "go"; "rs" -> "rust"; else -> "text"
            }
            val id = app.db.creations().insertCode(CodeFileEntity(project = "Scratch", name = name.trim(), language = lang, content = ""))
            nav.to("code/$id")
        }
    }
}

@Composable
private fun CodeEditor(nav: Nav, id: Long) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf<CodeFileEntity?>(null) }
    var code by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<RunResult?>(null) }
    var running by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmRun by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) Share.toast(ctx, if (Share.write(ctx, uri, code.toByteArray())) "Downloaded" else "Couldn't save")
    }
    LaunchedEffect(id) { app.db.creations().getCode(id)?.let { file = it; code = it.content } }
    // Autosave while typing
    LaunchedEffect(code) {
        val f = file ?: return@LaunchedEffect
        delay(800)
        if (code != f.content) { val nf = f.copy(content = code, updatedAt = System.currentTimeMillis()); app.db.creations().updateCode(nf); file = nf }
    }
    val f = file ?: return
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val companion = settings.endpoints.firstOrNull { it.enabled && it.companionUrl.isNotBlank() }
    val canRunPhone = Languages.runnableOnPhone(f.language)
    val canRunCompanion = companion != null && Languages.runnableOnCompanion(f.language)

    fun run() = scope.launch {
        running = true
        result = if (canRunPhone) app.jsRunner.run(code)
        else app.remoteRunner.run(companion!!.companionUrl, app.settings.decryptSecret(companion.companionTokenEnc), f.language, code)
        running = false
    }

    Scaffold(topBar = {
        BackTopBar(f.name, { nav.back() }) {
            IconButton(onClick = { save.launch(f.name) }) { Icon(Icons.Outlined.Download, "Download") }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(f.language, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.weight(1f))
                if (canRunPhone || canRunCompanion) {
                    Button(onClick = { confirmRun = true }, enabled = !running && code.isNotBlank()) {
                        Icon(Icons.Outlined.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text(if (canRunPhone) "Run (sandbox)" else "Run on companion")
                    }
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        val cid = app.chatEngine.newConversation("coding")
                        val err = result?.let { "\n\nLast run (${it.where}, exit ${it.exitCode}):\n```\n${(it.error ?: "") + "\n" + it.output}\n```" } ?: ""
                        app.chatEngine.send(cid, "Review this ${f.language} file (${f.name}). Find bugs and give an improved version.\n\n```${f.language}\n$code\n```$err", emptyList<AttachmentRef>())
                        nav.chat(cid)
                    }
                }) { Icon(Icons.Outlined.AutoFixHigh, null); Spacer(Modifier.width(4.dp)); Text("Ask AI") }
            }
            if (!canRunPhone && !canRunCompanion) Text("Only JavaScript runs on the phone (isolated sandbox). Connect the Fendaro Companion on your laptop/VPS to run Python and shell scripts.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
                Row(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                    Text((1..maxOf(1, code.lines().size)).joinToString("\n"), style = MonoStyle, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
                    BasicTextField(
                        code, { code = it }, textStyle = MonoStyle.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    )
                }
            }
            if (running) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(8.dp)); Text("Running…") }
            result?.let { r ->
                Surface(color = if (r.exitCode == 0) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${r.where} · exit ${r.exitCode} · ${r.millis} ms", style = MaterialTheme.typography.labelSmall)
                        SelectionContainer { Text((r.output + (r.error?.let { "\n$it" } ?: "")).ifBlank { "(no output)" }, style = MonoStyle, modifier = Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState())) }
                        if (r.exitCode != 0) OutlinedButton(onClick = {
                            scope.launch {
                                val cid = app.chatEngine.newConversation("coding")
                                app.chatEngine.send(cid, "This ${f.language} code fails. Find the root cause and give the corrected code.\n\n```${f.language}\n$code\n```\n\nError:\n```\n${r.error}\n${r.output}\n```", emptyList())
                                nav.chat(cid)
                            }
                        }) { Text("Fix with AI") }
                    }
                }
            }
        }
    }
    if (confirmRun) ConfirmDialog(
        "Run this code?",
        if (canRunPhone) "It runs in Android's isolated JavaScript sandbox: no internet, no files, no access to your data, 8-second limit."
        else "It will be sent to the Fendaro Companion at ${companion?.companionUrl} and run in its sandbox (Docker with no network, if enabled there).",
        "Run", onDismiss = { confirmRun = false }) { run() }
    if (confirmDelete) ConfirmDialog("Delete ${f.name}?", "This removes the file from the workspace.", "Delete", true, onDismiss = { confirmDelete = false }) {
        scope.launch { app.db.creations().deleteCode(id); nav.back() }
    }
}
