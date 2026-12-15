package online.fendaro.ai.ui.tasks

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
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.RunStatus
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskTypes
import online.fendaro.ai.domain.IntervalUnit
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.domain.Schedules
import online.fendaro.ai.domain.TaskDraft
import online.fendaro.ai.llm.ExecLocation
import online.fendaro.ai.llm.ModelOption
import online.fendaro.ai.llm.ModelTarget
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.DateField
import online.fendaro.ai.ui.components.PickerField
import online.fendaro.ai.ui.components.SectionLabel
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.SwitchRow
import online.fendaro.ai.ui.components.TimeField
import online.fendaro.ai.ui.components.ZoneField
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskEditorScreen(nav: Nav, taskId: Long, draftArg: String?) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var t by remember { mutableStateOf<TaskEntity?>(null) }
    var rec by remember { mutableStateOf(Recurrence(type = RecurrenceType.DAILY, time = settings.defaultReminderTime)) }
    var options by remember { mutableStateOf<List<ModelOption>>(emptyList()) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val runs by (if (taskId > 0) app.tasks.runs(taskId) else flowOf(emptyList())).collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(taskId, draftArg) {
        options = app.router.options()
        val zone = app.settings.currentProfile().timeZone.ifBlank { settings.defaultTimeZone }
        if (taskId > 0) {
            app.tasks.get(taskId)?.let { t = it; rec = Recurrence.decode(it.schedule) }
        } else {
            val d = draftArg?.let { runCatching { AppJson.decodeFromString(TaskDraft.serializer(), it) }.getOrNull() }
            t = TaskEntity(title = d?.title ?: "", type = d?.type ?: TaskTypes.REMINDER, aiPrompt = d?.aiPrompt, schedule = "", timeZone = zone, preNotifyMinutes = d?.preNotifyMinutes ?: 0)
            d?.let { rec = it.recurrence }
        }
    }
    val task = t ?: return
    fun upd(f: (TaskEntity) -> TaskEntity) { t = f(task) }
    val next = remember(rec, task.timeZone) { Schedules.next(rec, task.timeZone, Instant.now()) }
    val selectedOption = options.firstOrNull { it.target.encode() == task.modelTarget }
    val online = selectedOption?.location?.let { it != ExecLocation.ON_DEVICE } ?: false

    fun save() = scope.launch {
        if (task.title.isBlank()) { Share.toast(ctx, "Give the task a title"); return@launch }
        if (task.type == TaskTypes.AI_ACTION && task.aiPrompt.isNullOrBlank()) { Share.toast(ctx, "Write what the AI should do"); return@launch }
        val saved = app.tasks.save(task.copy(schedule = rec.encode(), requiresInternet = task.type == TaskTypes.AI_ACTION && online, updatedAt = System.currentTimeMillis()))
        Share.toast(ctx, saved.nextRunAt?.let { "Scheduled · next " + Fmt.dateTime(it, saved.timeZone) } ?: if (saved.enabled) "Saved, but this schedule has no upcoming time" else "Saved (off)")
        nav.back()
    }

    Scaffold(topBar = {
        BackTopBar(if (taskId > 0) "Edit task" else "New task", { nav.back() }) {
            TextButton(onClick = { save() }) { Text("Save") }
            if (taskId > 0) Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, "More") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("Duplicate") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = {
                        menu = false; scope.launch { app.tasks.duplicate(taskId)?.let { nav.back(); nav.to("task/${it.id}") } }
                    })
                    DropdownMenuItem(text = { Text("Skip next") }, leadingIcon = { Icon(Icons.Outlined.SkipNext, null) }, enabled = task.nextRunAt != null, onClick = {
                        menu = false; scope.launch { app.tasks.skipNext(taskId)?.let { t = it; Share.toast(ctx, it.nextRunAt?.let { n -> "Skipped. Next: " + Fmt.dateTime(n, it.timeZone) } ?: "Skipped. No more occurrences.") } }
                    })
                    if (task.type == TaskTypes.AI_ACTION) DropdownMenuItem(text = { Text("Run now (test)") }, leadingIcon = { Icon(Icons.Outlined.PlayArrow, null) }, onClick = {
                        menu = false; scope.launch { app.tasks.runNow(taskId); Share.toast(ctx, "Running… you'll get a notification with the result") }
                    })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { menu = false; confirmDelete = true })
                }
            }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(task.type == TaskTypes.REMINDER, { upd { it.copy(type = TaskTypes.REMINDER) } }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Reminder") }
                SegmentedButton(task.type == TaskTypes.AI_ACTION, { upd { it.copy(type = TaskTypes.AI_ACTION) } }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("AI task") }
            }
            OutlinedTextField(task.title, { v -> upd { it.copy(title = v) } }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (task.type == TaskTypes.AI_ACTION) {
                OutlinedTextField(task.aiPrompt.orEmpty(), { v -> upd { it.copy(aiPrompt = v) } }, label = { Text("What should the AI do?") },
                    placeholder = { Text("e.g. Ask me five maths questions on algebra with answers at the end") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                ModelPicker(options, selectedOption) { o -> upd { it.copy(modelTarget = o?.target?.encode()) } }
                if (online) {
                    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(14.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text("This task uses ${selectedOption?.subtitle} and needs internet. Your saved memory (if enabled for tasks) would be sent to that machine.", style = MaterialTheme.typography.bodySmall)
                            SwitchRow("Allow this task to go online", checked = task.allowOnline) { v -> upd { it.copy(allowOnline = v) } }
                        }
                    }
                }
            } else {
                OutlinedTextField(task.notes, { v -> upd { it.copy(notes = v) } }, label = { Text("Notes (shown in the notification)") }, modifier = Modifier.fillMaxWidth())
            }

            SectionLabel("Schedule", Modifier.padding(0.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(RecurrenceType.ONCE to "Once", RecurrenceType.DAILY to "Daily", RecurrenceType.WEEKLY to "Weekly", RecurrenceType.MONTHLY to "Monthly", RecurrenceType.YEARLY to "Yearly", RecurrenceType.INTERVAL to "Custom")
                    .forEach { (type, label) ->
                        FilterChip(rec.type == type, onClick = {
                            val today = LocalDate.now()
                            rec = when (type) {
                                RecurrenceType.ONCE -> rec.copy(type = type, date = rec.date ?: today.toString())
                                RecurrenceType.WEEKLY -> rec.copy(type = type, daysOfWeek = rec.daysOfWeek.ifEmpty { listOf(today.dayOfWeek.value) })
                                RecurrenceType.MONTHLY -> rec.copy(type = type, dayOfMonth = rec.dayOfMonth ?: today.dayOfMonth)
                                RecurrenceType.YEARLY -> rec.copy(type = type, monthDay = rec.monthDay ?: "%02d-%02d".format(today.monthValue, today.dayOfMonth))
                                RecurrenceType.INTERVAL -> rec.copy(type = type, startDate = rec.startDate ?: today.toString())
                                else -> rec.copy(type = type)
                            }
                        }, label = { Text(label) })
                    }
            }
            when (rec.type) {
                RecurrenceType.ONCE -> DateField("Date", rec.date, allowClear = false) { rec = rec.copy(date = it) }
                RecurrenceType.WEEKLY -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..7).forEach { d ->
                        val on = d in rec.daysOfWeek
                        FilterChip(on, onClick = {
                            val set = if (on) rec.daysOfWeek - d else rec.daysOfWeek + d
                            if (set.isNotEmpty()) rec = rec.copy(daysOfWeek = set.sorted())
                        }, label = { Text(DayOfWeek.of(d).getDisplayName(TextStyle.SHORT, Locale.ENGLISH)) })
                    }
                }
                RecurrenceType.MONTHLY -> OutlinedTextField((rec.dayOfMonth ?: 1).toString(), { v -> v.toIntOrNull()?.takeIf { it in 1..31 }?.let { rec = rec.copy(dayOfMonth = it) } },
                    label = { Text("Day of month (31 = last day in short months)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                RecurrenceType.YEARLY -> DateField("Date (year ignored)", rec.monthDay?.let { "2026-$it" }, allowClear = false) { d -> d?.let { rec = rec.copy(monthDay = it.substring(5)) } }
                RecurrenceType.INTERVAL -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(rec.interval.toString(), { v -> v.toIntOrNull()?.takeIf { it in 1..999 }?.let { rec = rec.copy(interval = it) } },
                        label = { Text("Every") }, singleLine = true, modifier = Modifier.weight(1f))
                    FlowRow(Modifier.weight(2f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IntervalUnit.entries.forEach { u -> FilterChip(rec.intervalUnit == u, onClick = { rec = rec.copy(intervalUnit = u) }, label = { Text(u.name.lowercase()) }) }
                    }
                }
                else -> Unit
            }
            if (!(rec.type == RecurrenceType.INTERVAL && (rec.intervalUnit == IntervalUnit.MINUTES || rec.intervalUnit == IntervalUnit.HOURS))) {
                TimeField(if (rec.type == RecurrenceType.INTERVAL) "Starting time" else "Time", rec.time) { rec = rec.copy(time = it) }
            }
            if (rec.type != RecurrenceType.ONCE) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DateField("Start date", rec.startDate, Modifier.weight(1f)) { rec = rec.copy(startDate = it) }
                DateField("End date", rec.endDate, Modifier.weight(1f)) { rec = rec.copy(endDate = it) }
            }
            ZoneField("Time zone", task.timeZone) { z -> upd { it.copy(timeZone = z) } }
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
                Text(rec.describe() + "\n" + (next?.let { "Next: " + Fmt.dateTime(it.toEpochMilli(), task.timeZone) } ?: "No upcoming time — check the date/time."),
                    Modifier.padding(12.dp).fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }

            SectionLabel("Notification", Modifier.padding(0.dp))
            Text("Heads-up before", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0 to "None", 5 to "5 min", 10 to "10 min", 15 to "15 min", 30 to "30 min", 60 to "1 hour", 1440 to "1 day").forEach { (m, l) ->
                    FilterChip(task.preNotifyMinutes == m, onClick = { upd { it.copy(preNotifyMinutes = m) } }, label = { Text(l) })
                }
            }
            Text("Sound", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("default" to "Notification", "alarm" to "Alarm (loud)", "silent" to "Silent").forEach { (v, l) ->
                    FilterChip(task.sound == v, onClick = { upd { it.copy(sound = v) } }, label = { Text(l) })
                }
            }
            SwitchRow("Vibrate", checked = task.vibrate) { v -> upd { it.copy(vibrate = v) } }
            SwitchRow("Persistent notification", "Stays until you tap Done", checked = task.persistent) { v -> upd { it.copy(persistent = v) } }
            SwitchRow("Enabled", checked = task.enabled) { v -> upd { it.copy(enabled = v) } }
            Button(onClick = { save() }, modifier = Modifier.fillMaxWidth()) { Text("Save task") }

            if (taskId > 0) {
                SectionLabel("History", Modifier.padding(0.dp))
                if (runs.isEmpty()) Text("Nothing yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                runs.forEach { r ->
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Row {
                                Text(Fmt.dateTime(r.scheduledAt, task.timeZone), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text(statusLabel(r.status), style = MaterialTheme.typography.labelLarge, color = statusColor(r.status))
                            }
                            r.result?.takeIf { it.isNotBlank() }?.let { Text(it.take(240), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 4) }
                            r.conversationId?.let { cid -> TextButton(onClick = { nav.chat(cid) }) { Text("Open result chat") } }
                        }
                    }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
    if (confirmDelete) ConfirmDialog("Delete task?", "\"${task.title}\" and its history will be deleted and its alarms cancelled.", "Delete", true, onDismiss = { confirmDelete = false }) {
        scope.launch { app.tasks.delete(taskId); nav.back() }
    }
}

@Composable
private fun ModelPicker(options: List<ModelOption>, selected: ModelOption?, onPick: (ModelOption?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PickerField("Model", selected?.let { it.title + " · " + it.location.label } ?: "Auto (default model)", Icons.Outlined.MoreVert) { open = true }
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem(text = { Text("Auto (default model)") }, onClick = { onPick(null); open = false })
            options.forEach { o -> DropdownMenuItem(text = { Text(o.title + " · " + o.location.label) }, onClick = { onPick(o); open = false }) }
        }
    }
}

private fun statusLabel(s: String) = when (s) {
    RunStatus.FIRED -> "Notified"; RunStatus.DONE -> "Done"; RunStatus.SNOOZED -> "Snoozed"; RunStatus.MISSED -> "Missed"
    RunStatus.SKIPPED -> "Skipped"; RunStatus.FAILED -> "Failed"; RunStatus.RUNNING -> "Running"; RunStatus.COMPLETED -> "Completed"
    else -> s
}

@Composable
private fun statusColor(s: String) = when (s) {
    RunStatus.MISSED, RunStatus.FAILED -> MaterialTheme.colorScheme.error
    RunStatus.DONE, RunStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
