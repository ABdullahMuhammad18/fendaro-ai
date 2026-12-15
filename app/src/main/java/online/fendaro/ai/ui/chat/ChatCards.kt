package online.fendaro.ai.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import online.fendaro.ai.chat.ChatCard
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.ui.Nav

@Composable
private fun CardShell(icon: ImageVector, title: String, tone: Int = 0, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when (tone) {
        1 -> cs.errorContainer to cs.onErrorContainer
        2 -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.surfaceContainerHigh to cs.onSurface
    }
    Surface(color = bg, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, Modifier.size(18.dp), tint = fg)
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, color = fg)
            }
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

@Composable
fun CardView(m: MessageEntity, card: ChatCard, vm: ChatViewModel, nav: Nav) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when (card) {
        is ChatCard.Task -> {
            if (card.draft == null) {
                CardShell(Icons.Outlined.Alarm, "Reminder needs a time") {
                    Text(card.problem ?: "I couldn't understand that schedule.", style = MaterialTheme.typography.bodyMedium)
                    Row { TextButton(onClick = { nav.to("task/0") }) { Text("Create manually") }; TextButton(onClick = { vm.sendToAi(m, card) }) { Text("Ask the AI instead") } }
                }
                return
            }
            val d = card.draft
            val isAi = d.type == "ai_action"
            CardShell(if (isAi) Icons.Outlined.AutoAwesome else Icons.Outlined.Alarm, if (isAi) "Scheduled AI task" else "Reminder", tone = if (card.state == "created") 2 else 0) {
                Text(d.title, style = MaterialTheme.typography.bodyLarge)
                Text(d.recurrence.describe(), style = MaterialTheme.typography.bodyMedium, color = muted)
                if (isAi) Text("The AI will: ${d.aiPrompt}", style = MaterialTheme.typography.bodySmall, color = muted)
                if (d.preNotifyMinutes > 0) Text("Heads-up ${d.preNotifyMinutes} min before", style = MaterialTheme.typography.bodySmall, color = muted)
                Spacer(Modifier.height(8.dp))
                when (card.state) {
                    "pending" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { vm.confirmTask(m, card) }) { Text("Create") }
                        OutlinedButton(onClick = { nav.to("task/0?draft=" + d.toArg()) }) { Text("Edit") }
                        TextButton(onClick = { vm.dismissCard(m, card) }) { Text("Cancel") }
                    }
                    "created" -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Scheduled", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.weight(1f))
                        card.taskId?.let { id -> TextButton(onClick = { nav.to("task/$id") }) { Text("Open task") } }
                    }
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Cancelled", style = MaterialTheme.typography.labelLarge, color = muted)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { vm.sendToAi(m, card) }) { Text("Ask the AI instead") }
                    }
                }
            }
        }
        is ChatCard.MemorySave -> {
            val sensitive = card.sensitiveReason != null
            CardShell(if (sensitive && card.state == "pending") Icons.Outlined.Warning else Icons.Outlined.Psychology,
                when (card.state) { "saved" -> "Saved to memory"; "pending" -> "Save to memory?"; "blocked" -> "Not saved"; else -> "Memory not saved" },
                tone = if (card.state == "saved") 2 else if (sensitive && card.state == "pending") 1 else 0) {
                Text("[${card.category}] ${card.fact}", style = MaterialTheme.typography.bodyMedium)
                if (sensitive && card.state == "pending") Text("This looks like ${card.sensitiveReason}. It will be stored encrypted on this phone only. Save it?", style = MaterialTheme.typography.bodySmall)
                card.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
                Spacer(Modifier.height(6.dp))
                when (card.state) {
                    "pending" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.confirmMemorySave(m, card) }) { Text("Save") }
                        TextButton(onClick = { vm.dismissCard(m, card) }) { Text("Don't save") }
                    }
                    "saved" -> Row {
                        TextButton(onClick = { vm.undoMemorySave(m, card) }) { Text("Undo") }
                        TextButton(onClick = { nav.tab("memory") }) { Text("View memory") }
                    }
                }
            }
        }
        is ChatCard.MemoryForget -> {
            CardShell(Icons.Outlined.Psychology, when (card.state) { "deleted" -> "Forgotten"; "none" -> "Nothing to forget"; "cancelled" -> "Kept"; else -> "Forget this?" }) {
                when (card.state) {
                    "none" -> Text("I have nothing saved that matches \"${card.query}\".", style = MaterialTheme.typography.bodyMedium)
                    else -> {
                        card.matches.forEach { Text("• [${it.category}] ${it.content}", style = MaterialTheme.typography.bodyMedium) }
                        card.profileFields.forEach { Text("• Profile: $it", style = MaterialTheme.typography.bodyMedium) }
                        if (card.state == "pending") Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            Button(onClick = { vm.confirmForget(m, card) }) { Text("Delete") }
                            TextButton(onClick = { vm.dismissCard(m, card) }) { Text("Keep") }
                        }
                        if (card.state == "deleted") Text("Permanently deleted from this phone.", style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                }
            }
        }
        is ChatCard.Info -> {
            val icon = when (card.icon) { "memory" -> Icons.Outlined.Psychology; "private" -> Icons.Outlined.Lock; "person" -> Icons.Outlined.Person; "task" -> Icons.Outlined.TaskAlt; else -> Icons.Outlined.Info }
            CardShell(icon, card.title) { Text(card.text, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}
