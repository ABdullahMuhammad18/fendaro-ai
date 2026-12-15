package online.fendaro.ai.ui.memory

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.repo.MEMORY_CATEGORIES
import online.fendaro.ai.data.repo.MemoryItem
import online.fendaro.ai.domain.MemoryCommandParser
import online.fendaro.ai.domain.SensitiveDetector
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.EmptyState
import online.fendaro.ai.ui.components.Pill
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.SwitchRow
import online.fendaro.ai.ui.components.TabTopBar

@Composable
fun MemoryScreen(nav: Nav) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by app.memory.items.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val profile by app.settings.profile.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<MemoryItem?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var importReplaceProfile by remember { mutableStateOf(false) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { Share.toast(ctx, if (Share.write(ctx, uri, app.memory.export().toByteArray())) "Exported (plain text — keep it safe)" else "Export failed") }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val json = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
                app.memory.import(json, importReplaceProfile)
            }.onSuccess { Share.toast(ctx, "Imported $it memories") }.onFailure { Share.toast(ctx, "Not a valid memory file") }
        }
    }

    Scaffold(
        topBar = {
            TabTopBar("Memory") {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Export memory (JSON)") }, leadingIcon = { Icon(Icons.Outlined.Download, null) }, onClick = { menu = false; export.launch("fendaro-memory.json") })
                    DropdownMenuItem(text = { Text("Import memory") }, leadingIcon = { Icon(Icons.Outlined.Upload, null) }, onClick = { menu = false; importReplaceProfile = false; import.launch(arrayOf("application/json", "text/*")) })
                    DropdownMenuItem(text = { Text("Import memory + profile") }, leadingIcon = { Icon(Icons.Outlined.Upload, null) }, onClick = { menu = false; importReplaceProfile = true; import.launch(arrayOf("application/json", "text/*")) })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Delete all memory", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { menu = false; confirmWipe = true })
                }
            }
        },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { editing = MemoryItem(category = "Other", content = "") }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("Add memory") }) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item {
                SwitchRow("Memory", if (settings.memoryEnabled) "On — used only when relevant; saved only when you ask" else "Off — nothing is used or saved", settings.memoryEnabled, Icons.Outlined.Psychology) { on ->
                    scope.launch { app.settings.update { it.copy(memoryEnabled = on) }; app.settings.updateProfile { it.copy(allowMemory = on) } }
                }
                SwitchRow("Personalise answers", "Add relevant profile details to the AI's instructions", settings.personalize && profile.allowPersonalization) { on ->
                    scope.launch { app.settings.update { it.copy(personalize = on) }; app.settings.updateProfile { it.copy(allowPersonalization = on) } }
                }
                SwitchRow("Use my habits for scheduled AI tasks", "e.g. study plans that know your routine", settings.useHabitsForReminders) { on ->
                    scope.launch { app.settings.update { it.copy(useHabitsForReminders = on) } }
                }
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(16.dp).clickable { nav.to("settings/profile") }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Person, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(profile.fullName.ifBlank { profile.preferredName.ifBlank { "Your profile" } }, style = MaterialTheme.typography.titleSmall)
                            Text(
                                listOfNotNull(profile.age()?.let { "Age $it" }, profile.birthMonthDay()?.let { "Birthday ${it.dayOfMonth}/${it.monthValue}" },
                                    profile.city.ifBlank { null }, profile.status.ifBlank { null }, "Tap to edit").joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(Icons.Outlined.Edit, null)
                    }
                }
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text("Encrypted on this phone with a hardware-backed key. Never uploaded silently.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (items.isEmpty()) item {
                EmptyState(Icons.Outlined.Psychology, "No saved memories", "Say \"Remember that I study every evening\" in a chat, or add one here.", Modifier.padding(top = 24.dp))
            }
            items.groupBy { it.category }.forEach { (cat, list) ->
                item { Text(cat, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)) }
                items(list, key = { it.id }) { m ->
                    Row(Modifier.fillMaxWidth().clickable { editing = m }.padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(m.content, style = MaterialTheme.typography.bodyLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("${m.source} · ${Fmt.relative(m.updatedAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (m.sensitive) Pill("Sensitive", icon = Icons.Outlined.Lock)
                            }
                        }
                        IconButton(onClick = { scope.launch { app.memory.delete(m.id) } }) { Icon(Icons.Outlined.Delete, "Delete") }
                    }
                }
            }
        }
    }
    editing?.let { m -> MemoryEditor(m, onDismiss = { editing = null }) { updated ->
        scope.launch {
            if (updated.id == 0L) app.memory.save(updated.content, updated.category, MemoryCommandParser.keyFor(updated.content), updated.sensitive, "manual")
            else app.memory.update(updated)
        }
    } }
    if (confirmWipe) ConfirmDialog("Delete all memory?", "Every saved memory and your profile will be permanently erased from this phone. Chats are not affected.", "Delete everything", true, onDismiss = { confirmWipe = false }) {
        scope.launch { app.memory.deleteAll(); Share.toast(ctx, "All memory deleted") }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemoryEditor(m: MemoryItem, onDismiss: () -> Unit, onSave: (MemoryItem) -> Unit) {
    var text by remember { mutableStateOf(m.content) }
    var cat by remember { mutableStateOf(m.category) }
    val sensitive = SensitiveDetector.reason(text)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (m.id == 0L) "Add memory" else "Edit memory") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(text, { text = it; if (m.id == 0L) cat = MemoryCommandParser.categorize(it) }, label = { Text("Fact") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { MEMORY_CATEGORIES.forEach { c -> FilterChip(cat == c, { cat = c }, label = { Text(c) }) } }
                if (sensitive != null) Text("This looks like $sensitive. It will be stored encrypted and marked sensitive.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(m.copy(content = text.trim(), category = cat, sensitive = sensitive != null || m.sensitive)); onDismiss() }, enabled = text.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
