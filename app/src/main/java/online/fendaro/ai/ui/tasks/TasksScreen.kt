package online.fendaro.ai.ui.tasks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskTypes
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.ScheduleContext
import online.fendaro.ai.domain.ScheduleParse
import online.fendaro.ai.domain.ScheduleParser
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.chat.toArg
import online.fendaro.ai.ui.components.EmptyState
import online.fendaro.ai.ui.components.Pill
import online.fendaro.ai.ui.components.TabTopBar
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

@Composable
fun TasksScreen(nav: Nav) {
    val app = LocalApp.current
    val tasks by app.tasks.tasks.collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val profile by app.settings.profile.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var quick by remember { mutableStateOf("") }
    var quickError by remember { mutableStateOf<String?>(null) }
    val exact = app.scheduler.canExact()
    val battery = app.scheduler.isIgnoringBatteryOptimizations()

    fun parseQuick() {
        val text = quick.trim()
        if (text.isEmpty()) return
        val zone = profile.timeZone.ifBlank { settings.defaultTimeZone }
        val now = ZonedDateTime.now(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.of("Asia/Karachi")))
        val ctx = ScheduleContext(now, profile.birthMonthDay(),
            morning = runCatching { LocalTime.parse(profile.wakeTime) }.getOrNull()?.plusMinutes(15) ?: LocalTime.of(7, 0),
            evening = runCatching { LocalTime.parse(settings.eveningTime) }.getOrDefault(LocalTime.of(19, 0)),
            defaultTime = runCatching { LocalTime.parse(settings.defaultReminderTime) }.getOrDefault(LocalTime.of(9, 0)))
        val input = if (ScheduleParser.looksLikeSchedule(text)) text else "Remind me to $text"
        when (val r = ScheduleParser.parse(input, ctx)) {
            is ScheduleParse.Draft -> { quick = ""; quickError = null; nav.to("task/0?draft=" + r.draft.toArg()) }
            is ScheduleParse.Problem -> quickError = r.message
            ScheduleParse.NotACommand -> quickError = "Try: \"Study every day at 7:30 PM\" or \"Ask me 5 maths questions every evening\"."
        }
    }

    Scaffold(
        topBar = { TabTopBar("Tasks") { IconButton(onClick = { nav.to("settings/reminders") }) { Icon(Icons.Outlined.Settings, "Reminder settings") } } },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { nav.to("task/0") }, icon = { Icon(Icons.Outlined.Add, null) }, text = { Text("New task") })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                OutlinedTextField(
                    quick, { quick = it; quickError = null },
                    placeholder = { Text("e.g. Study every day at 7:30 PM") },
                    label = { Text("Describe a reminder or AI task") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                    trailingIcon = { IconButton(onClick = { parseQuick() }) { Icon(Icons.AutoMirrored.Outlined.Send, "Create") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { parseQuick() }),
                    isError = quickError != null,
                    supportingText = quickError?.let { { Text(it) } },
                )
            }
            if (!exact || !battery) item {
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(16.dp), onClick = { nav.to("settings/reminders") }) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.BatteryAlert, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (!exact) "Exact alarms are off — reminders may be late. Tap to fix."
                            else "Samsung battery saving may delay reminders. Tap to allow Fendaro to run in the background.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }
            }
            if (tasks.isEmpty()) item {
                EmptyState(Icons.Outlined.TaskAlt, "No tasks yet", "Create reminders and scheduled AI tasks here, or just type \"Remind me to…\" in any chat.", Modifier.padding(top = 40.dp))
            }
            items(tasks, key = { it.id }) { t ->
                TaskRow(t, onClick = { nav.to("task/${t.id}") }, onToggle = { on -> scope.launch { app.tasks.setEnabled(t.id, on) } })
            }
        }
    }
}

@Composable
private fun TaskRow(t: TaskEntity, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val rec = Recurrence.decode(t.schedule)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (t.type == TaskTypes.AI_ACTION) Icons.Outlined.AutoAwesome else Icons.Outlined.Alarm, null,
                tint = if (t.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2)
                Text(rec.describe(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    when {
                        !t.enabled && t.nextRunAt == null && t.lastRunAt != null -> Pill("Done")
                        !t.enabled -> Pill("Off")
                        t.nextRunAt != null -> Pill("Next: " + Fmt.dateTime(t.nextRunAt, t.timeZone))
                        else -> Pill("No upcoming time")
                    }
                    if (t.type == TaskTypes.AI_ACTION && t.requiresInternet) Pill("Internet", icon = Icons.Outlined.Cloud)
                }
            }
            Switch(t.enabled, onToggle)
        }
    }
}
