package online.fendaro.ai.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import online.fendaro.ai.data.prefs.Profile
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.DateField
import online.fendaro.ai.ui.components.TimeField
import online.fendaro.ai.ui.components.ZoneField
import java.time.LocalDate

private const val STEPS = 7

/**
 * First-run setup (7 short, skippable steps) — also reused as the profile editor.
 * Everything is stored encrypted on the phone; nothing leaves the device.
 */
@Composable
fun OnboardingScreen(editMode: Boolean, onDone: () -> Unit) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    var p by remember { mutableStateOf(app.settings.profile.value) }
    var step by remember { mutableIntStateOf(if (editMode) 1 else 0) }

    fun finish(save: Boolean) = scope.launch {
        if (save) {
            app.settings.updateProfile { p }
            val mode = when (p.responseStyle) { "friendly" -> "normal"; "detailed" -> "detailed"; "teacher" -> "teacher"; else -> "direct" }
            app.settings.update { it.copy(onboardingDone = true, defaultMode = if (editMode) it.defaultMode else mode, memoryEnabled = p.allowMemory, personalize = p.allowPersonalization, defaultTimeZone = p.timeZone.ifBlank { "Asia/Karachi" }) }
            // Onboarding answers are the user's explicit profile; mirror key routine facts as memories they can see and edit.
        } else {
            app.settings.update { it.copy(onboardingDone = true) }
        }
        onDone()
    }

    if (editMode) {
        Scaffold(topBar = { BackTopBar("Your profile", onDone) { TextButton(onClick = { finish(true) }) { Text("Save") } } }) { pad ->
            Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AboutYou(p) { p = it }
                LanguageTime(p) { p = it }
                Life(p) { p = it }
                Routine(p) { p = it }
                Style(p) { p = it }
                PrivacyStep(p) { p = it }
                Button(onClick = { finish(true) }, Modifier.fillMaxWidth()) { Text("Save profile") }
                Spacer(Modifier.height(24.dp))
            }
        }
        return
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (step > 0) LinearProgressIndicator(progress = { step / (STEPS - 1f) }, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
            else Spacer(Modifier.weight(1f))
            TextButton(onClick = { finish(step > 0) }) { Text(if (step == 0) "Skip setup" else "Skip the rest") }
        }
        AnimatedContent(step, transitionSpec = { fadeIn() togetherWith fadeOut() }, modifier = Modifier.weight(1f), label = "step") { s ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                when (s) {
                    0 -> Welcome()
                    1 -> { Header("About you", "All optional. Your birthday lets me calculate your age automatically."); AboutYou(p) { p = it } }
                    2 -> { Header("Language & time", "Reminders use this time zone (default Asia/Karachi)."); LanguageTime(p) { p = it } }
                    3 -> { Header("Study, work & goals", "Helps me tailor explanations and plans."); Life(p) { p = it } }
                    4 -> { Header("Your routine", "Used for smarter reminder suggestions — only if you allow it."); Routine(p) { p = it } }
                    5 -> { Header("How should I answer?", "You can switch modes in any chat."); Style(p) { p = it } }
                    else -> { Header("Memory & privacy", "You're in control. Change this any time in the Memory tab."); PrivacyStep(p) { p = it } }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (step > 0) TextButton(onClick = { step-- }) { Text("Back") }
            Spacer(Modifier.weight(1f))
            Button(onClick = { if (step < STEPS - 1) step++ else finish(true) }) {
                Text(when (step) { 0 -> "Get started"; STEPS - 1 -> "Finish"; else -> "Next" })
            }
        }
    }
    }
}

@Composable
private fun Welcome() {
    Spacer(Modifier.height(24.dp))
    Box(Modifier.size(84.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Text("F", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
    }
    Text("Welcome to Fendaro AI", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
    Text("A private assistant that runs on your phone. A few quick questions make it more useful — every step can be skipped.",
        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Feature(Icons.Outlined.PhoneAndroid, "Runs on-device", "Chats work offline with a local model. Your laptop or VPS is optional for heavier work.")
    Feature(Icons.Outlined.Lock, "Private by default", "No account, no analytics. Personal details are encrypted on this phone and never uploaded without your permission.")
    Feature(Icons.Outlined.Psychology, "Memory you control", "It only remembers what you save. View, edit, export or wipe it any time.")
}

@Composable
private fun Feature(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Header(title: String, sub: String) {
    Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Field(label: String, value: String, singleLine: Boolean = true, placeholder: String = "", onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, placeholder = { if (placeholder.isNotBlank()) Text(placeholder) },
        singleLine = singleLine, minLines = if (singleLine) 1 else 2, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { (id, label) -> FilterChip(selected = selected == id, onClick = { onSelect(if (selected == id) "" else id) }, label = { Text(label) }) }
    }
}

@Composable
private fun AboutYou(p: Profile, set: (Profile) -> Unit) {
    Field("Full name", p.fullName) { set(p.copy(fullName = it)) }
    Field("What should I call you?", p.preferredName, placeholder = "e.g. Abdullah") { set(p.copy(preferredName = it)) }
    val iso = p.birthDate.takeIf { it.length == 10 && !it.startsWith("--") }
    DateField("Date of birth", iso) { d -> set(p.copy(birthDate = d ?: "")) }
    val computed = p.age()
    if (iso != null && computed != null) {
        Text("Age: $computed (calculated from your birthday — updates automatically)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
    } else {
        Field("Age (only if you skip the date of birth)", p.statedAge?.toString() ?: "") { v ->
            set(p.copy(statedAge = v.filter { it.isDigit() }.take(3).toIntOrNull(), statedAgeAt = LocalDate.now().toString()))
        }
    }
    Text("Gender (optional)", style = MaterialTheme.typography.labelLarge)
    Chips(listOf("male" to "Male", "female" to "Female", "other" to "Other", "unsaid" to "Prefer not to say"), p.gender) { set(p.copy(gender = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.weight(1f)) { Field("City", p.city) { set(p.copy(city = it)) } }
        Box(Modifier.weight(1f)) { Field("Country", p.country) { set(p.copy(country = it)) } }
    }
}

@Composable
private fun LanguageTime(p: Profile, set: (Profile) -> Unit) {
    ZoneField("Time zone", p.timeZone.ifBlank { "Asia/Karachi" }) { set(p.copy(timeZone = it)) }
    Text("Preferred language", style = MaterialTheme.typography.labelLarge)
    Chips(listOf("English" to "English", "Urdu" to "اردو Urdu", "Roman Urdu" to "Roman Urdu", "Arabic" to "Arabic"), p.language) { set(p.copy(language = it.ifBlank { "English" })) }
    Field("Other languages", p.otherLanguages, placeholder = "e.g. Punjabi") { set(p.copy(otherLanguages = it)) }
}

@Composable
private fun Life(p: Profile, set: (Profile) -> Unit) {
    Text("Study / work", style = MaterialTheme.typography.labelLarge)
    Chips(listOf("Student" to "Student", "Working" to "Working", "Business owner" to "Business owner", "Freelancer" to "Freelancer", "Both study & work" to "Both"), p.status) { set(p.copy(status = it)) }
    Field("Main goals", p.goals, singleLine = false, placeholder = "e.g. Pass NUST NET, grow my agency") { set(p.copy(goals = it)) }
    Field("Interests", p.interests, singleLine = false, placeholder = "e.g. AI, web design, cricket") { set(p.copy(interests = it)) }
}

@Composable
private fun Routine(p: Profile, set: (Profile) -> Unit) {
    Field("Important habits", p.habits, singleLine = false, placeholder = "e.g. Study every evening, walk in the morning") { set(p.copy(habits = it)) }
    Field("Daily routine", p.routine, singleLine = false) { set(p.copy(routine = it)) }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TimeField("Wake-up", p.wakeTime, Modifier.weight(1f), allowClear = true) { set(p.copy(wakeTime = it)) }
        TimeField("Sleep", p.sleepTime, Modifier.weight(1f), allowClear = true) { set(p.copy(sleepTime = it)) }
    }
    Field("Study/work schedule", p.schedule, singleLine = false, placeholder = "e.g. Classes 8–2, study 7–10 PM") { set(p.copy(schedule = it)) }
    Field("Preferred reminder times", p.reminderTimes, placeholder = "e.g. 7 AM and 7 PM") { set(p.copy(reminderTimes = it)) }
}

@Composable
private fun Style(p: Profile, set: (Profile) -> Unit) {
    val options = listOf(
        "direct" to ("Direct" to "Exact answers, no sugar-coating"),
        "friendly" to ("Friendly" to "Warm and conversational"),
        "detailed" to ("Detailed" to "Thorough explanations"),
        "concise" to ("Concise" to "As short as possible"),
        "teacher" to ("Teacher" to "Step-by-step learning"),
    )
    options.forEach { (id, t) ->
        Surface(
            onClick = { set(p.copy(responseStyle = id)) },
            color = if (p.responseStyle == id) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(t.first, style = MaterialTheme.typography.titleSmall)
                Text(t.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun PrivacyStep(p: Profile, set: (Profile) -> Unit) {
    ToggleCard("Remember personal details", "Lets Fendaro keep your profile and facts you explicitly save (\"Remember that …\"). Nothing is saved silently.", p.allowMemory) { set(p.copy(allowMemory = it, allowPersonalization = if (!it) false else p.allowPersonalization)) }
    ToggleCard("Use them to personalise answers & reminders", "Your details are added to the on-device prompt only when relevant. They're never sent to a laptop/VPS/API model unless you chat with one.", p.allowPersonalization && p.allowMemory) { set(p.copy(allowPersonalization = it)) }
    Text("Stored only on this phone, encrypted with a hardware-backed key. Export, edit or delete everything from the Memory tab.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ToggleCard(title: String, body: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp), onClick = { onChange(!checked) }) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked, onChange)
        }
    }
}
