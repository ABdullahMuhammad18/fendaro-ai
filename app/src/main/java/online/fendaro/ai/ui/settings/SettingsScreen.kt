package online.fendaro.ai.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.fendaro.ai.data.prefs.ThemeMode
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.SectionLabel
import online.fendaro.ai.ui.components.SettingRow
import online.fendaro.ai.ui.components.SwitchRow

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(nav: Nav) {
    val app = LocalApp.current
    val s by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    fun upd(f: (online.fendaro.ai.data.prefs.AppSettings) -> online.fendaro.ai.data.prefs.AppSettings) = scope.launch { app.settings.update(f) }

    Scaffold(topBar = { BackTopBar("Settings", { nav.back() }) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionLabel("You")
            SettingRow("Profile", "Name, birthday, routine, goals", Icons.Outlined.Person, onClick = { nav.to("settings/profile") })
            SettingRow("Memory", "View, edit, export or delete what's remembered", Icons.Outlined.Psychology, onClick = { nav.tab("memory") })

            SectionLabel("AI")
            SettingRow("Models", "Download, delete, roles, generation settings", Icons.Outlined.Memory, onClick = { nav.to("settings/models") })
            SettingRow("Laptop, VPS & APIs", "Ollama / OpenAI-compatible servers, code companion", Icons.Outlined.Hub, onClick = { nav.to("settings/connections") })
            SettingRow("Response modes", "Default mode and your custom system prompt", Icons.Outlined.Tune, onClick = { nav.to("settings/modes") })

            SectionLabel("Reminders")
            SettingRow("Reminders & notifications", "Time zone, quiet hours, exact alarms, battery", Icons.Outlined.Alarm, onClick = { nav.to("settings/reminders") })

            SectionLabel("Voice")
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Speech input language", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("en-US" to "English (US)", "en-GB" to "English (UK)", "en-IN" to "English (India)", "ur-PK" to "Urdu").forEach { (tag, l) ->
                        FilterChip(s.speechLanguage == tag, { upd { it.copy(speechLanguage = tag) } }, label = { Text(l) })
                    }
                }
                Text("Read-aloud voice", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("en" to "English", "ur" to "Urdu").forEach { (tag, l) -> FilterChip(s.ttsLanguage == tag, { upd { it.copy(ttsLanguage = tag) } }, label = { Text(l) }) }
                }
                Text("Playback speed: %.2fx".format(s.ttsSpeed), style = MaterialTheme.typography.labelLarge)
                Slider(s.ttsSpeed, { v -> upd { it.copy(ttsSpeed = (v * 20).toInt() / 20f) } }, valueRange = 0.5f..2.0f)
            }

            SectionLabel("Appearance")
            Column(Modifier.padding(horizontal = 20.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ThemeMode.entries.forEach { m -> FilterChip(s.theme == m, { upd { it.copy(theme = m) } }, label = { Text(m.name.lowercase().replaceFirstChar { c -> c.uppercase() }) }) }
                }
            }
            SwitchRow("Material You colours", "Use your wallpaper colours (Android 12+)", s.dynamicColor) { v -> upd { it.copy(dynamicColor = v) } }
            SwitchRow("Show model reasoning", "Collapsible 'thinking' from reasoning models", s.showReasoning) { v -> upd { it.copy(showReasoning = v) } }

            SectionLabel("Privacy")
            SettingRow("Privacy, data & backup", "What's stored where, backup/restore, delete everything", Icons.Outlined.Security, onClick = { nav.to("settings/privacy") })
            SettingRow("About", "Version, engine, licences", Icons.Outlined.Info, onClick = { nav.to("settings/about") })
            androidx.compose.foundation.layout.Spacer(Modifier.padding(24.dp))
        }
    }
}
