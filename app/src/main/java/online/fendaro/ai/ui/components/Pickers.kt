package online.fendaro.ai.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import online.fendaro.ai.core.Fmt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** Read-only field that opens a dialog; avoids the keyboard for pickers. */
@Composable
fun PickerField(label: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onClear: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(modifier) {
        OutlinedTextField(
            value = value, onValueChange = {}, readOnly = true, label = { Text(label) },
            trailingIcon = {
                if (onClear != null && value.isNotBlank()) IconButton(onClick = onClear) { Icon(Icons.Outlined.Close, "Clear") }
                else Icon(icon, null)
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Box(Modifier.matchParentSize().clickable(onClick = onClick))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, hhmm: String, modifier: Modifier = Modifier, allowClear: Boolean = false, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    PickerField(label, if (hhmm.isBlank()) "" else Fmt.clock(hhmm), Icons.Outlined.Schedule, modifier, if (allowClear) ({ onChange("") }) else null) { open = true }
    if (open) {
        val (h, m) = runCatching { hhmm.split(":").map { it.toInt() } }.getOrDefault(listOf(9, 0)).let { (it.getOrElse(0) { 9 }) to (it.getOrElse(1) { 0 }) }
        val state = rememberTimePickerState(initialHour = h, initialMinute = m, is24Hour = false)
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = { TextButton(onClick = { onChange("%02d:%02d".format(state.hour, state.minute)); open = false }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
            text = { TimePicker(state) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, isoDate: String?, modifier: Modifier = Modifier, allowClear: Boolean = true, onChange: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val shown = isoDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { "${it.dayOfMonth} ${it.month.name.lowercase().replaceFirstChar { c -> c.uppercase() }} ${it.year}" } ?: ""
    PickerField(label, shown, Icons.Outlined.CalendarMonth, modifier, if (allowClear) ({ onChange(null) }) else null) { open = true }
    if (open) {
        val initial = isoDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()
        val state = rememberDatePickerState(initialSelectedDateMillis = initial)
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { onChange(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
}

val COMMON_ZONES = listOf(
    "Asia/Karachi", "Asia/Dubai", "Asia/Riyadh", "Asia/Kolkata", "Asia/Dhaka", "Asia/Kabul", "Asia/Tehran", "Asia/Istanbul",
    "Asia/Singapore", "Asia/Shanghai", "Asia/Tokyo", "Europe/London", "Europe/Berlin", "Europe/Paris", "Africa/Cairo",
    "America/New_York", "America/Chicago", "America/Denver", "America/Los_Angeles", "America/Toronto", "Australia/Sydney", "UTC",
)

@Composable
fun ZoneField(label: String, zone: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    PickerField(label, zone, Icons.Outlined.ArrowDropDown, modifier) { open = true }
    if (open) {
        val all = remember { (COMMON_ZONES + ZoneId.getAvailableZoneIds().sorted()).distinct() }
        val filtered = all.filter { it.contains(query, ignoreCase = true) }.take(200)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Time zone") },
            text = {
                androidx.compose.foundation.layout.Column {
                    OutlinedTextField(query, { query = it }, placeholder = { Text("Search, e.g. Karachi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(filtered) { z ->
                            Text(z, Modifier.fillMaxWidth().clickable { onChange(z); open = false }.padding12())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        )
    }
}

private fun Modifier.padding12() = this.padding(vertical = 12.dp, horizontal = 4.dp)
