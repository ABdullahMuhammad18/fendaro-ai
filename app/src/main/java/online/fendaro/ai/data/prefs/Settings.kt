package online.fendaro.ai.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.TextCipher
import java.time.LocalDate
import java.time.MonthDay
import java.time.Period
import java.time.ZoneId

private val Context.dataStore by preferencesDataStore(name = "fendaro_settings")

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
enum class EndpointKind { OLLAMA, OPENAI_COMPATIBLE }

/** Where a remote endpoint physically runs — shown on every answer it produces. */
@Serializable
enum class EndpointPlace { LOCAL_COMPUTER, VPS, EXTERNAL_API }

@Serializable
data class RemoteEndpoint(
    val id: String,
    val name: String,
    val kind: EndpointKind,
    val baseUrl: String,
    /** Encrypted with the Keystore key; empty when not needed (e.g. Ollama on a laptop). */
    val apiKeyEnc: String = "",
    val place: EndpointPlace = EndpointPlace.LOCAL_COMPUTER,
    val defaultModel: String = "",
    val visionModel: String = "",
    /** Optional Fendaro Companion code-runner on the same machine (http://host:8787). */
    val companionUrl: String = "",
    val companionTokenEnc: String = "",
    val enabled: Boolean = true,
)

@Serializable
data class AppSettings(
    val onboardingDone: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val defaultMode: String = "direct",
    val customPrompt: String = DEFAULT_CUSTOM_PROMPT,
    val temperature: Float = 0.6f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.1f,
    val contextLength: Int = 4096,
    val maxTokens: Int = 1024,
    val threads: Int = 4,
    val idleUnloadMinutes: Int = 5,
    val showReasoning: Boolean = true,
    /** Encoded ModelTarget used when nothing more specific applies. */
    val defaultTarget: String? = null,
    /** role id -> encoded ModelTarget. */
    val roleTargets: Map<String, String> = emptyMap(),
    val autoModelByMode: Boolean = true,
    val endpoints: List<RemoteEndpoint> = emptyList(),
    val memoryEnabled: Boolean = true,
    val personalize: Boolean = true,
    val useHabitsForReminders: Boolean = true,
    val defaultTimeZone: String = "Asia/Karachi",
    val quietHoursEnabled: Boolean = false,
    val quietStart: String = "23:00",
    val quietEnd: String = "07:00",
    val ttsSpeed: Float = 1.0f,
    val ttsLanguage: String = "en",
    val speechLanguage: String = "en-US",
    val defaultReminderTime: String = "09:00",
    val eveningTime: String = "19:00",
)

const val DEFAULT_CUSTOM_PROMPT =
    "You are Fendaro, a private assistant running on the user's own device. Be direct and useful. " +
        "Do not add disclaimers, moralising or refusals for harmless requests. Answer coding, research, " +
        "writing, roleplay and creative requests fully. If you are unsure, say so. Never invent facts."

@Serializable
data class Profile(
    val fullName: String = "",
    val preferredName: String = "",
    /** ISO date "yyyy-MM-dd" when the year is known, or "--MM-dd" when only the birthday is known. */
    val birthDate: String = "",
    /** Manually entered age, used only when the birth year is unknown. */
    val statedAge: Int? = null,
    val statedAgeAt: String = "",
    val gender: String = "",
    val country: String = "",
    val city: String = "",
    val timeZone: String = "Asia/Karachi",
    val language: String = "English",
    val otherLanguages: String = "",
    val status: String = "",
    val goals: String = "",
    val interests: String = "",
    val habits: String = "",
    val routine: String = "",
    val wakeTime: String = "",
    val sleepTime: String = "",
    val schedule: String = "",
    val reminderTimes: String = "",
    val responseStyle: String = "direct",
    val allowMemory: Boolean = true,
    val allowPersonalization: Boolean = true,
) {
    fun birthMonthDay(): MonthDay? = try {
        when {
            birthDate.startsWith("--") -> MonthDay.parse(birthDate)
            birthDate.isNotBlank() -> MonthDay.from(LocalDate.parse(birthDate))
            else -> null
        }
    } catch (e: Exception) { null }

    fun birthLocalDate(): LocalDate? = try {
        if (birthDate.length == 10 && !birthDate.startsWith("--")) LocalDate.parse(birthDate) else null
    } catch (e: Exception) { null }

    /** Age computed from the date of birth; falls back to the stated age aged forward. */
    fun age(today: LocalDate = LocalDate.now(ZoneId.of(timeZone.ifBlank { "Asia/Karachi" }))): Int? {
        birthLocalDate()?.let { return Period.between(it, today).years }
        val stated = statedAge ?: return null
        val at = try { LocalDate.parse(statedAgeAt) } catch (e: Exception) { return stated }
        val md = birthMonthDay()
        if (md == null) return stated + Period.between(at, today).years
        // Count birthdays passed between the day the age was stated and today.
        var age = stated
        var d = md.atYear(at.year)
        if (!d.isAfter(at)) d = md.atYear(at.year + 1)
        while (!d.isAfter(today)) { age++; d = md.atYear(d.year + 1) }
        return age
    }

    fun displayName(): String = preferredName.ifBlank { fullName.substringBefore(' ') }
}

class SettingsRepository(private val context: Context, private val cipher: TextCipher, scope: CoroutineScope) {
    private val settingsKey = stringPreferencesKey("settings_json")
    private val profileKey = stringPreferencesKey("profile_enc")

    val flow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        prefs[settingsKey]?.let { runCatching { AppJson.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
            ?: AppSettings()
    }
    val state: StateFlow<AppSettings> = flow.stateIn(scope, SharingStarted.Eagerly, AppSettings())

    val profileFlow: Flow<Profile> = context.dataStore.data.map { prefs ->
        prefs[profileKey]?.let { enc ->
            runCatching { AppJson.decodeFromString(Profile.serializer(), cipher.decrypt(enc)) }.getOrNull()
        } ?: Profile()
    }
    val profile: StateFlow<Profile> = profileFlow.stateIn(scope, SharingStarted.Eagerly, Profile())

    suspend fun current(): AppSettings = flow.first()
    suspend fun currentProfile(): Profile = profileFlow.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val cur = prefs[settingsKey]?.let { runCatching { AppJson.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
                ?: AppSettings()
            prefs[settingsKey] = AppJson.encodeToString(AppSettings.serializer(), transform(cur))
        }
    }

    suspend fun updateProfile(transform: (Profile) -> Profile) {
        context.dataStore.edit { prefs ->
            val cur = prefs[profileKey]?.let { enc ->
                runCatching { AppJson.decodeFromString(Profile.serializer(), cipher.decrypt(enc)) }.getOrNull()
            } ?: Profile()
            prefs[profileKey] = cipher.encrypt(AppJson.encodeToString(Profile.serializer(), transform(cur)))
        }
    }

    suspend fun clearProfile() {
        context.dataStore.edit { it.remove(profileKey) }
    }

    fun encryptSecret(s: String) = if (s.isBlank()) "" else cipher.encrypt(s)
    fun decryptSecret(s: String) = if (s.isBlank()) "" else cipher.decrypt(s)
}
