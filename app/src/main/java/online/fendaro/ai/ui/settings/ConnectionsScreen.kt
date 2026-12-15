package online.fendaro.ai.ui.settings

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.fendaro.ai.data.prefs.EndpointKind
import online.fendaro.ai.data.prefs.EndpointPlace
import online.fendaro.ai.data.prefs.RemoteEndpoint
import online.fendaro.ai.llm.remote.RemoteApi
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.EmptyState
import online.fendaro.ai.ui.components.PickerField
import online.fendaro.ai.ui.components.Pill
import java.util.UUID

@Composable
fun ConnectionsScreen(nav: Nav) {
    val app = LocalApp.current
    val s by app.settings.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<RemoteEndpoint?>(null) }
    if (editing != null) { EndpointEditor(editing!!, onDone = { editing = null }); return }
    Scaffold(
        topBar = { BackTopBar("Laptop, VPS & APIs", { nav.back() }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = {
                editing = RemoteEndpoint(UUID.randomUUID().toString(), "My laptop", EndpointKind.OLLAMA, "http://192.168.1.10:11434")
            }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("Add connection") })
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Optional. Use bigger models on your laptop or VPS (Ollama, llama.cpp server, LM Studio…) or an API. Normal chat keeps working offline on the phone. " +
                "Every answer shows where it was generated.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s.endpoints.isEmpty()) EmptyState(Icons.Outlined.Hub, "No connections", "Tip: with Tailscale on both devices, use your laptop's 100.x address from anywhere.")
            s.endpoints.forEach { e ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp), onClick = { editing = e }) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Row {
                            Text(e.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Pill(when (e.place) { EndpointPlace.LOCAL_COMPUTER -> "Local computer"; EndpointPlace.VPS -> "VPS"; EndpointPlace.EXTERNAL_API -> "External API" })
                        }
                        Text("${if (e.kind == EndpointKind.OLLAMA) "Ollama" else "OpenAI-compatible"} · ${e.baseUrl}", style = MaterialTheme.typography.bodySmall)
                        Text("Model: ${e.defaultModel.ifBlank { "not set" }}" + (if (e.visionModel.isNotBlank()) " · Vision: ${e.visionModel}" else "") + (if (e.companionUrl.isNotBlank()) " · Code companion" else "") + (if (!e.enabled) " · disabled" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(80.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndpointEditor(initial: RemoteEndpoint, onDone: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val exists = app.settings.state.value.endpoints.any { it.id == initial.id }
    var e by remember { mutableStateOf(initial) }
    var apiKey by remember { mutableStateOf(app.settings.decryptSecret(initial.apiKeyEnc)) }
    var token by remember { mutableStateOf(app.settings.decryptSecret(initial.companionTokenEnc)) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun save() = scope.launch {
        val stored = e.copy(baseUrl = e.baseUrl.trim().trimEnd('/'), apiKeyEnc = app.settings.encryptSecret(apiKey.trim()), companionTokenEnc = app.settings.encryptSecret(token.trim()), companionUrl = e.companionUrl.trim().trimEnd('/'))
        app.settings.update { s -> s.copy(endpoints = s.endpoints.filter { it.id != stored.id } + stored) }
        onDone()
    }

    Scaffold(topBar = { BackTopBar(if (exists) "Edit connection" else "New connection", onDone) { TextButton(onClick = { save() }) { Text("Save") } } }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(e.name, { e = e.copy(name = it) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("Server type", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(e.kind == EndpointKind.OLLAMA, { e = e.copy(kind = EndpointKind.OLLAMA) }, label = { Text("Ollama") })
                FilterChip(e.kind == EndpointKind.OPENAI_COMPATIBLE, { e = e.copy(kind = EndpointKind.OPENAI_COMPATIBLE) }, label = { Text("OpenAI-compatible") })
            }
            Text("Where does it run? (shown under every answer)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(EndpointPlace.LOCAL_COMPUTER to "My computer", EndpointPlace.VPS to "My VPS", EndpointPlace.EXTERNAL_API to "External API").forEach { (p, l) ->
                    FilterChip(e.place == p, { e = e.copy(place = p) }, label = { Text(l) })
                }
            }
            OutlinedTextField(e.baseUrl, { e = e.copy(baseUrl = it) }, label = { Text("Base URL") },
                placeholder = { Text(if (e.kind == EndpointKind.OLLAMA) "http://100.x.y.z:11434" else "http://host:8080/v1") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(apiKey, { apiKey = it }, label = { Text("API key (optional)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                supportingText = { Text("Stored encrypted with the Android Keystore. Never hard-coded or backed up.") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    testing = true; result = null
                    scope.launch {
                        RemoteApi.listModels(app.http, e.copy(baseUrl = e.baseUrl.trim()), apiKey.trim())
                            .onSuccess { models = it; result = "Connected · ${it.size} models available" }
                            .onFailure { result = "Failed: ${it.message}" }
                        testing = false
                    }
                }) { Text("Test & list models") }
                if (testing) CircularProgressIndicator(Modifier.padding(4.dp))
            }
            result?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (it.startsWith("Failed")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
            ModelField("Default chat model", e.defaultModel, models) { e = e.copy(defaultModel = it) }
            ModelField("Vision model (optional, for images)", e.visionModel, models) { e = e.copy(visionModel = it) }

            Text("Code companion (optional)", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
            Text("Runs Python/shell code you send from the Code workspace, inside a network-less Docker container on this machine. See docs/CONNECT.md.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(e.companionUrl, { e = e.copy(companionUrl = it) }, label = { Text("Companion URL") }, placeholder = { Text("http://100.x.y.z:8787") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(token, { token = it }, label = { Text("Companion token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row {
                Text("Enabled", Modifier.weight(1f).padding(top = 12.dp))
                Switch(e.enabled, { e = e.copy(enabled = it) })
            }
            Button(onClick = { save() }, modifier = Modifier.fillMaxWidth()) { Text("Save connection") }
            if (exists) TextButton(onClick = { confirmDelete = true }) { Text("Delete connection", color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmDelete) ConfirmDialog("Delete connection?", "Chats keep their history; they'll switch to another model.", "Delete", true, onDismiss = { confirmDelete = false }) {
        scope.launch { app.settings.update { s -> s.copy(endpoints = s.endpoints.filter { it.id != e.id }) }; onDone() }
    }
}

@Composable
private fun ModelField(label: String, value: String, models: List<String>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    if (models.isEmpty()) {
        OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth(), placeholder = { Text("e.g. qwen2.5:7b") })
    } else Box {
        PickerField(label, value.ifBlank { "Choose…" }, Icons.Outlined.ArrowDropDown) { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("None") }, onClick = { onChange(""); open = false })
            models.forEach { m -> DropdownMenuItem(text = { Text(m) }, onClick = { onChange(m); open = false }) }
        }
    }
}
