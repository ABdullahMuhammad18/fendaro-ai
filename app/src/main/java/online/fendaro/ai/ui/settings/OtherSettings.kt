package online.fendaro.ai.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import online.fendaro.ai.BuildConfig
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.llm.ResponseMode
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.SectionLabel
import online.fendaro.ai.ui.components.SettingRow
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.SwitchRow
import online.fendaro.ai.ui.components.TimeField
import online.fendaro.ai.ui.components.ZoneField
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// ---------------------------------------------------------------------- modes

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModesScreen(nav: Nav) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val s by app.settings.state.collectAsStateWithLifecycle()
    var custom by remember(s.customPrompt) { mutableStateOf(s.customPrompt) }
    Scaffold(topBar = { BackTopBar("Response modes", { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Default mode for new chats", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ResponseMode.entries.forEach { m -> FilterChip(s.defaultMode == m.id, { scope.launch { app.settings.update { it.copy(defaultMode = m.id) } } }, label = { Text(m.title) }) }
            }
            SectionLabel("Custom mode prompt", Modifier.padding(0.dp))
            Text("Your own system prompt for Custom mode. Pair it with any local GGUF model you like in Settings → Models → Custom.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(custom, { custom = it }, minLines = 6, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { app.settings.update { it.copy(customPrompt = custom) }; nav.back() } }) { Text("Save") }
                OutlinedButton(onClick = { custom = online.fendaro.ai.data.prefs.DEFAULT_CUSTOM_PROMPT }) { Text("Reset") }
            }
            SectionLabel("Built-in modes", Modifier.padding(0.dp))
            ResponseMode.entries.filter { it != ResponseMode.CUSTOM }.forEach { m ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text("${m.title} · uses your ${m.role.title} model", style = MaterialTheme.typography.titleSmall)
                        Text(m.prompt, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ---------------------------------------------------------------------- reminders

@Composable
fun RemindersSettingsScreen(nav: Nav) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by app.settings.state.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) } // re-read permission state on resume
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { tick++ } }
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val exact = remember(tick) { app.scheduler.canExact() }
    val battery = remember(tick) { app.scheduler.isIgnoringBatteryOptimizations() }
    val notif = remember(tick) { app.notifier.canPost() }

    Scaffold(topBar = { BackTopBar("Reminders & notifications", { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionLabel("Permissions")
            SettingRow("Notifications", if (notif) "Allowed" else "Not allowed — reminders can't appear", Icons.Outlined.Notifications, onClick = {
                if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                else ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            })
            SettingRow("Alarms & reminders (exact timing)", if (exact) "Allowed — reminders fire on the minute" else "Off — reminders may be several minutes late", Icons.Outlined.Alarm, onClick = {
                if (Build.VERSION.SDK_INT >= 31) ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
            })
            SettingRow("Battery: unrestricted", if (battery) "Unrestricted — reliable on Samsung" else "Optimised — Samsung may delay or kill reminders. Tap to allow.", Icons.Outlined.BatteryChargingFull, onClick = {
                @Suppress("BatteryLife")
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
            })
            Text("On Galaxy phones also check: Settings → Battery → Background usage limits → make sure Fendaro AI is not in \"Sleeping\" or \"Deep sleeping\" apps.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))

            SectionLabel("Defaults")
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ZoneField("Default time zone", s.defaultTimeZone) { z -> scope.launch { app.settings.update { it.copy(defaultTimeZone = z) }; app.settings.updateProfile { it.copy(timeZone = z) } } }
                TimeField("Default reminder time (when none is said)", s.defaultReminderTime) { v -> scope.launch { app.settings.update { it.copy(defaultReminderTime = v) } } }
                TimeField("\"Evening\" means", s.eveningTime) { v -> scope.launch { app.settings.update { it.copy(eveningTime = v) } } }
            }
            SectionLabel("Quiet hours")
            SwitchRow("Quiet hours", "Reminders arrive silently during this window", s.quietHoursEnabled) { v -> scope.launch { app.settings.update { it.copy(quietHoursEnabled = v) } } }
            if (s.quietHoursEnabled) Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TimeField("From", s.quietStart, Modifier.weight(1f)) { v -> scope.launch { app.settings.update { it.copy(quietStart = v) } } }
                TimeField("Until", s.quietEnd, Modifier.weight(1f)) { v -> scope.launch { app.settings.update { it.copy(quietEnd = v) } } }
            }
            SectionLabel("Test")
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    scope.launch {
                        val at = LocalDateTime.now().plusMinutes(1)
                        app.tasks.save(TaskEntity(
                            title = "Test reminder", notes = "If you see this, reminders work. You can delete this task.",
                            schedule = Recurrence(RecurrenceType.ONCE, time = at.format(DateTimeFormatter.ofPattern("HH:mm")), date = at.toLocalDate().toString()).encode(),
                            timeZone = java.time.ZoneId.systemDefault().id,
                        ))
                        Share.toast(ctx, "A test reminder will fire in about a minute. Try locking the phone.")
                    }
                }) { Text("Schedule a test reminder (1 minute)") }
                OutlinedButton(onClick = { scope.launch { app.scheduler.rescheduleAll("manual"); Share.toast(ctx, "All alarms re-armed") } }) { Text("Re-arm all alarms") }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ---------------------------------------------------------------------- privacy, data & backup

@Composable
fun PrivacyScreen(nav: Nav) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var askPassword by remember { mutableStateOf<String?>(null) } // "export" or "import"
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    var includeImages by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { tick++ } }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val pw = password; password = ""
        scope.launch { app.backup.export(uri, pw.ifBlank { null }, includeImages).onSuccess { Share.toast(ctx, "Backup saved ($it chats)") }.onFailure { Share.toast(ctx, "Backup failed: ${it.message}") } }
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            if (app.backup.isEncrypted(uri)) { pendingRestore = uri; askPassword = "import" }
            else app.backup.restore(uri, null).onSuccess { Share.toast(ctx, it) }.onFailure { Share.toast(ctx, it.message ?: "Restore failed") }
        }
    }

    Scaffold(topBar = { BackTopBar("Privacy, data & backup", { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionLabel("What is stored, and where")
            Text(
                """
                • Chats, files, tasks, presentations, charts, code: this phone only (app-private storage, excluded from Google backup).
                • Profile & memories: this phone only, encrypted with AES-256 using a key in the Android Keystore that can't be exported.
                • API keys / companion tokens: encrypted the same way; never included in backups.
                • Models: downloaded from Hugging Face once, then run offline.
                • Nothing is sent anywhere unless you chat with a laptop/VPS/API connection — then that chat's messages (and your personal context if memory is on) go to that server. Each answer shows where it ran.
                • No account, no analytics, no ads, no crash reporting.
                """.trimIndent(),
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 20.dp)
            )
            SectionLabel("Permissions")
            PermissionRow("Notifications", if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null, tick)
            PermissionRow("Microphone (voice input, only while holding the mic)", Manifest.permission.RECORD_AUDIO, tick)
            SettingRow("Open Android app settings", "Revoke or grant any permission", Icons.Outlined.Mic, onClick = {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName)))
            })

            SectionLabel("Backup & restore")
            SwitchRow("Include chat images", checked = includeImages) { includeImages = it }
            SettingRow("Create backup", "Chats, memory, tasks, creations, settings (no API keys or models)", Icons.Outlined.Download, onClick = { askPassword = "export" })
            SettingRow("Restore backup", "Merges into current data", Icons.Outlined.Upload, onClick = { restoreLauncher.launch(arrayOf("*/*")) })

            SectionLabel("Delete")
            SettingRow("Delete all chats", "Including attached files", Icons.Outlined.Delete, onClick = { confirm = "chats" })
            SettingRow("Delete all memory & profile", null, Icons.Outlined.Delete, onClick = { confirm = "memory" })
            SettingRow("Delete all tasks", null, Icons.Outlined.Delete, onClick = { confirm = "tasks" })
            SettingRow("Delete everything", "Everything above plus files, creations, settings and models", Icons.Outlined.Delete, onClick = { confirm = "all" })
            Spacer(Modifier.height(32.dp))
        }
    }

    askPassword?.let { mode ->
        AlertDialog(
            onDismissRequest = { askPassword = null; password = "" },
            title = { Text(if (mode == "export") "Protect backup with a password?" else "Backup password") },
            text = {
                Column {
                    Text(if (mode == "export") "Recommended: the backup contains your memories in readable form once decrypted. Leave empty for no password." else "This backup is encrypted.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    askPassword = null
                    if (mode == "export") exportLauncher.launch("fendaro-backup-" + java.time.LocalDate.now() + ".fbak")
                    else pendingRestore?.let { u ->
                        val pw = password; password = ""
                        scope.launch { app.backup.restore(u, pw).onSuccess { Share.toast(ctx, it) }.onFailure { Share.toast(ctx, it.message ?: "Restore failed") } }
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { askPassword = null; password = "" }) { Text("Cancel") } },
        )
    }
    confirm?.let { what ->
        ConfirmDialog("Are you sure?", "This permanently deletes data from this phone and cannot be undone.", "Delete", true, onDismiss = { confirm = null }) {
            scope.launch {
                when (what) {
                    "chats" -> { app.documents.deleteAll(); app.db.conversations().deleteAll() }
                    "memory" -> app.memory.deleteAll()
                    "tasks" -> app.tasks.deleteAll()
                    "all" -> {
                        app.engine.unload()
                        app.tasks.deleteAll(); app.documents.deleteAll(); app.memory.deleteAll()
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.db.clearAllTables() }
                        app.models.all().forEach { app.models.delete(it.id) }
                        java.io.File(ctx.filesDir, "images").deleteRecursively()
                        app.settings.update { online.fendaro.ai.data.prefs.AppSettings() }
                    }
                }
                Share.toast(ctx, "Deleted")
            }
        }
    }
}

@Composable
private fun PermissionRow(title: String, permission: String?, tick: Int) {
    val ctx = LocalContext.current
    val granted = remember(tick) { permission == null || ContextCompat.checkSelfPermission(ctx, permission) == PackageManager.PERMISSION_GRANTED }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    SettingRow(title, if (granted) "Granted" else "Not granted — tap to request", onClick = { if (!granted && permission != null) launcher.launch(permission) })
}

// ---------------------------------------------------------------------- about

@Composable
fun AboutScreen(nav: Nav) {
    val app = LocalApp.current
    Scaffold(topBar = { BackTopBar("About", { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Fendaro AI ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleLarge)
            Text("Local-first personal assistant by Fendaro (fendaro.online).", style = MaterialTheme.typography.bodyMedium)
            Text("On-device engine", style = MaterialTheme.typography.titleSmall)
            Text(app.engine.systemInfo(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Open-source components", style = MaterialTheme.typography.titleSmall)
            Text("llama.cpp / ggml (MIT) · Jetpack Compose, Room, WorkManager, DataStore (Apache 2.0) · OkHttp (Apache 2.0) · " +
                "kotlinx.serialization (Apache 2.0) · PdfBox-Android (Apache 2.0) · ML Kit Text Recognition (Google ML Kit terms) · " +
                "AndroidX JavaScriptEngine (Apache 2.0). Models are downloaded under their own licences (Qwen: Apache 2.0 / Qwen licence; Llama 3.2: Llama Community Licence).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
