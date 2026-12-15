package online.fendaro.ai.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.ModelEntity
import online.fendaro.ai.data.prefs.AppSettings
import online.fendaro.ai.llm.CatalogModel
import online.fendaro.ai.llm.LlmRouter
import online.fendaro.ai.llm.ModelCatalog
import online.fendaro.ai.llm.ModelOption
import online.fendaro.ai.llm.ModelRole
import online.fendaro.ai.llm.ModelTarget
import online.fendaro.ai.llm.local.EngineState
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.PickerField
import online.fendaro.ai.ui.components.Pill
import online.fendaro.ai.ui.components.SectionLabel
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.SwitchRow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelsScreen(nav: Nav) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val models by app.models.models.collectAsStateWithLifecycle(initialValue = emptyList())
    val s by app.settings.state.collectAsStateWithLifecycle()
    val engine by app.engine.state.collectAsStateWithLifecycle()
    var options by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var deleting by remember { mutableStateOf<ModelEntity?>(null) }
    var addUrl by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<Float?>(null) }
    var importRole by remember { mutableStateOf(ModelRole.CUSTOM) }
    LaunchedEffect(models, s.endpoints) { options = app.router.options() }
    fun upd(f: (AppSettings) -> AppSettings) = scope.launch { app.settings.update(f) }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            importProgress = 0f
            app.models.import(uri, importRole, thinking = false) { p -> importProgress = p }
                .onSuccess { Share.toast(ctx, "Imported ${it.name}") }
                .onFailure { Share.toast(ctx, it.message ?: "Import failed") }
            importProgress = null
        }
    }

    Scaffold(topBar = { BackTopBar("Models", { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text("Storage", style = MaterialTheme.typography.titleSmall)
                    Text("Models use ${Fmt.bytes(app.models.usedBytes())} · ${Fmt.bytes(app.models.freeBytes())} free on the phone", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when (val e = engine) {
                            is EngineState.Ready -> "Loaded: ${e.name} (context ${e.ctx})"
                            is EngineState.Generating -> "Generating with ${e.name}"
                            is EngineState.Loading -> "Loading ${e.name}…"
                            is EngineState.Failed -> "Last error: ${e.message}"
                            EngineState.Unavailable -> "On-device engine unavailable on this phone"
                            EngineState.Idle -> "No model in memory (loads on first message, unloads after ${s.idleUnloadMinutes} min idle)"
                        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (engine is EngineState.Ready) TextButton(onClick = { app.engine.unload() }) { Text("Unload now (free RAM)") }
                }
            }

            SectionLabel("Recommended for Galaxy A56", Modifier.padding(0.dp))
            ModelCatalog.models.forEach { cat -> CatalogRow(cat, models.firstOrNull { it.id == cat.id }, s, onDelete = { deleting = it }) }

            val custom = models.filter { m -> ModelCatalog.byId(m.id) == null }
            if (custom.isNotEmpty()) {
                SectionLabel("Your models", Modifier.padding(0.dp))
                custom.forEach { m -> CustomRow(m, s, onDelete = { deleting = m }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { addUrl = true }) { Text("Add GGUF from URL") }
                OutlinedButton(onClick = { importer.launch(arrayOf("*/*")) }, enabled = importProgress == null) { Text("Import .gguf file") }
            }
            importProgress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()); Text("Copying model…", style = MaterialTheme.typography.bodySmall) }
            Text("Any GGUF chat model works (Llama, Qwen, Gemma, Mistral, Phi, DeepSeek…). Q4_K_M quantisation of 0.5–4B models runs well on 12 GB RAM.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionLabel("Which model answers", Modifier.padding(0.dp))
            SwitchRow("Pick model by mode", "Coding mode uses your Coding model, Teacher/Study use Reasoning…", s.autoModelByMode) { v -> upd { it.copy(autoModelByMode = v) } }
            TargetPicker("Default model", s.defaultTarget, options) { t -> upd { it.copy(defaultTarget = t) } }
            ModelRole.entries.forEach { role ->
                TargetPicker("${role.title} — ${role.hint}", s.roleTargets[role.id], options) { t ->
                    upd { it.copy(roleTargets = if (t == null) it.roleTargets - role.id else it.roleTargets + (role.id to t)) }
                }
            }

            SectionLabel("Generation", Modifier.padding(0.dp))
            var temp by remember(s.temperature) { mutableFloatStateOf(s.temperature) }
            Text("Temperature: %.2f (lower = more exact)".format(temp), style = MaterialTheme.typography.labelLarge)
            Slider(temp, { temp = it }, valueRange = 0f..1.5f, onValueChangeFinished = { upd { it.copy(temperature = (temp * 20).toInt() / 20f) } })
            ChipRow("Context length (tokens)", listOf(2048, 4096, 8192, 16384), s.contextLength) { v -> upd { it.copy(contextLength = v) } }
            Text("Longer context remembers more of the chat but needs more RAM and is slower to start.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipRow("Maximum answer length (tokens)", listOf(512, 1024, 2048, 4096), s.maxTokens) { v -> upd { it.copy(maxTokens = v) } }
            ChipRow("CPU threads", listOf(2, 4, 6, 8), s.threads) { v -> upd { it.copy(threads = v) } }
            Text("4 = the A56's fast cores (best speed per watt). More threads can be slower.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ChipRow("Unload model after idle (minutes)", listOf(1, 5, 15, 60, 0), s.idleUnloadMinutes, label = { if (it == 0) "Never" else "$it" }) { v -> upd { it.copy(idleUnloadMinutes = v) } }
            Spacer(Modifier.height(32.dp))
        }
    }
    deleting?.let { m -> ConfirmDialog("Delete ${m.name}?", "Frees ${Fmt.bytes(m.sizeBytes)}. You can download it again later.", "Delete", true, onDismiss = { deleting = null }) {
        scope.launch {
            if (app.engine.state.value.let { it is EngineState.Ready && it.name == m.name }) app.engine.unload()
            app.models.delete(m.id)
        }
    } }
    if (addUrl) AddUrlDialog(onDismiss = { addUrl = false }) { name, url, role, thinking ->
        scope.launch { app.models.addFromUrl(name, url, role, thinking).onFailure { Share.toast(ctx, it.message ?: "Invalid URL") } }
    }
}

@Composable
private fun CatalogRow(cat: CatalogModel, m: ModelEntity?, s: AppSettings, onDelete: (ModelEntity) -> Unit) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row {
                Text(cat.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Pill(cat.role.title)
            }
            Text("${Fmt.bytes(cat.sizeBytes)} · ${cat.description}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ModelStatus(m, s, onDownload = { scope.launch { app.models.download(cat).onFailure { Share.toast(ctx, it.message ?: "Download failed") } } }, onDelete = onDelete)
        }
    }
}

@Composable
private fun CustomRow(m: ModelEntity, s: AppSettings, onDelete: (ModelEntity) -> Unit) {
    val app = LocalApp.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(m.name, style = MaterialTheme.typography.titleSmall)
            Text("${Fmt.bytes(m.sizeBytes)} · ${m.source} · roles: ${LlmRouter.rolesOf(m).joinToString { it.title }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ModelStatus(m, s, onDownload = { app.models.enqueue(m.id) }, onDelete = onDelete)
        }
    }
}

@Composable
private fun ModelStatus(m: ModelEntity?, s: AppSettings, onDownload: () -> Unit, onDelete: (ModelEntity) -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val target = m?.let { ModelTarget(ModelTarget.Kind.LOCAL, it.id).encode() }
    when (m?.status) {
        null -> Button(onClick = onDownload) { Text("Download") }
        "queued", "downloading" -> Column {
            val p = if (m.sizeBytes > 0) m.downloadedBytes.toFloat() / m.sizeBytes else 0f
            LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
            Row {
                Text(if (m.status == "queued") "Waiting for network…" else "${Fmt.bytes(m.downloadedBytes)} / ${Fmt.bytes(m.sizeBytes)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(top = 12.dp))
                TextButton(onClick = { scope.launch { app.models.cancel(m.id) } }) { Text("Pause") }
            }
        }
        "ready" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill("On phone · offline")
            Spacer(Modifier.weight(1f))
            if (s.defaultTarget == target) Pill("Default") else TextButton(onClick = { scope.launch { app.settings.update { it.copy(defaultTarget = target) } } }) { Text("Make default") }
            TextButton(onClick = { onDelete(m) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
        else -> Column {
            Text(if (m.status == "paused") "Paused" else "Failed: ${m.error}", style = MaterialTheme.typography.bodySmall, color = if (m.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Row {
                TextButton(onClick = { app.models.enqueue(m.id) }) { Text("Resume") }
                TextButton(onClick = { onDelete(m) }) { Text("Remove") }
            }
        }
    }
}

@Composable
private fun TargetPicker(label: String, current: String?, options: List<ModelOption>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val sel = options.firstOrNull { it.target.encode() == current }
    Box {
        PickerField(label, sel?.let { "${it.title} · ${it.location.label}" } ?: if (current != null) "Unavailable model" else "Automatic", Icons.Outlined.ArrowDropDown) { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Automatic") }, onClick = { onPick(null); open = false })
            options.forEach { o -> DropdownMenuItem(text = { Text("${o.title} · ${o.location.label}") }, onClick = { onPick(o.target.encode()); open = false }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(title: String, values: List<Int>, selected: Int, label: (Int) -> String = { it.toString() }, onPick: (Int) -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { values.forEach { v -> FilterChip(v == selected, { onPick(v) }, label = { Text(label(v)) }) } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddUrlDialog(onDismiss: () -> Unit, onAdd: (String, String, ModelRole, Boolean) -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var role by remember { mutableStateOf(ModelRole.CUSTOM) }
    var thinking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add model from URL") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("Direct .gguf URL") }, placeholder = { Text("https://huggingface.co/…/resolve/main/model-Q4_K_M.gguf") })
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ModelRole.entries.filter { it != ModelRole.VISION }.forEach { r -> FilterChip(role == r, { role = r }, label = { Text(r.title) }) } }
                FilterChip(thinking, { thinking = !thinking }, label = { Text("Reasoning (thinking) model") })
            }
        },
        confirmButton = { TextButton(onClick = { onAdd(name, url, role, thinking); onDismiss() }, enabled = url.isNotBlank()) { Text("Download") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
