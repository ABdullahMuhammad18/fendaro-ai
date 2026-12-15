package online.fendaro.ai.data.repo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.TextCipher
import online.fendaro.ai.data.db.MemoryDao
import online.fendaro.ai.data.db.MemoryEntity
import online.fendaro.ai.data.prefs.AppSettings
import online.fendaro.ai.data.prefs.Profile
import online.fendaro.ai.data.prefs.SettingsRepository

@Serializable
data class MemoryItem(
    val id: Long = 0,
    val category: String,
    val content: String,
    val key: String? = null,
    val sensitive: Boolean = false,
    val source: String = "manual",
    val updatedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class MemoryExport(
    val format: String = "fendaro-memory-v1",
    val exportedAt: Long = System.currentTimeMillis(),
    val profile: Profile? = null,
    val memories: List<MemoryItem> = emptyList(),
)

val MEMORY_CATEGORIES = listOf("Personal", "Habits", "Routine", "Goals", "Study", "Work", "Preferences", "People", "Projects", "Plans", "Other")

/**
 * Permanent personal memory. Every value is encrypted with the Keystore key before it
 * touches the database. Nothing is saved implicitly: only onboarding answers, explicit
 * "remember …" commands and edits in the Memory screen create entries.
 */
class MemoryRepository(
    private val dao: MemoryDao,
    private val cipher: TextCipher,
    private val settings: SettingsRepository,
) {
    val items: Flow<List<MemoryItem>> = dao.observe().map { list -> list.map { it.toItem() } }

    suspend fun all(): List<MemoryItem> = dao.all().map { it.toItem() }

    private fun MemoryEntity.toItem() = MemoryItem(id, category, cipher.decrypt(content), key, sensitive, source, updatedAt)

    suspend fun save(fact: String, category: String, key: String?, sensitive: Boolean, source: String): Long {
        val now = System.currentTimeMillis()
        if (key != null) {
            dao.byKey(key)?.let { existing ->
                dao.update(existing.copy(content = cipher.encrypt(fact), category = category, sensitive = sensitive, source = source, updatedAt = now))
                return existing.id
            }
        }
        return dao.insert(MemoryEntity(category = category, content = cipher.encrypt(fact), key = key, sensitive = sensitive, source = source, createdAt = now, updatedAt = now))
    }

    suspend fun update(item: MemoryItem) {
        val existing = dao.all().firstOrNull { it.id == item.id } ?: return
        dao.update(existing.copy(content = cipher.encrypt(item.content), category = item.category, sensitive = item.sensitive, updatedAt = System.currentTimeMillis()))
    }

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun deleteAll() {
        dao.deleteAll()
        settings.clearProfile()
    }

    private val stop = setOf("my", "the", "that", "i", "about", "a", "an", "is", "am", "was", "are", "me", "to", "of", "what", "said", "you", "remember", "please", "it", "and", "in", "on")

    /** Memories whose text contains every meaningful word of [query]. */
    suspend fun search(query: String): List<MemoryItem> {
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in stop }
        if (words.isEmpty()) return emptyList()
        val all = all()
        val strict = all.filter { m -> words.all { w -> m.content.lowercase().contains(w) || m.key?.contains(w) == true } }
        if (strict.isNotEmpty()) return strict
        return all.filter { m -> words.count { w -> m.content.lowercase().contains(w) } >= maxOf(1, words.size / 2 + words.size % 2) }
    }

    suspend fun export(includeProfile: Boolean = true): String =
        AppJson.encodeToString(MemoryExport.serializer(), MemoryExport(profile = if (includeProfile) settings.currentProfile() else null, memories = all()))

    /** Returns the number of memories imported. Existing keyed memories are replaced. */
    suspend fun import(json: String, replaceProfile: Boolean): Int {
        val data = runCatching { AppJson.decodeFromString(MemoryExport.serializer(), json) }.getOrElse {
            // Also accept a bare list of items.
            MemoryExport(memories = AppJson.decodeFromString(ListSerializer(MemoryItem.serializer()), json))
        }
        data.memories.forEach { save(it.content, it.category, it.key, it.sensitive, "import") }
        if (replaceProfile) data.profile?.let { p -> settings.updateProfile { p } }
        return data.memories.size
    }

    /**
     * Personal context injected into the system prompt, or null when memory is off,
     * personalisation is off, or the chat is private.
     */
    suspend fun promptBlock(s: AppSettings, profile: Profile, incognito: Boolean): String? {
        if (incognito || !s.memoryEnabled || !s.personalize || !profile.allowMemory || !profile.allowPersonalization) return null
        val lines = mutableListOf<String>()
        val name = profile.fullName.ifBlank { null }
        if (name != null || profile.preferredName.isNotBlank()) {
            lines += "Name: " + (name ?: profile.preferredName) + (if (profile.preferredName.isNotBlank() && name != null) " (call them \"${profile.preferredName}\")" else "")
        }
        profile.age()?.let { age ->
            val bd = profile.birthMonthDay()?.let { " (birthday ${it.dayOfMonth} ${it.month.name.lowercase().replaceFirstChar { c -> c.uppercase() }})" } ?: ""
            lines += "Age: $age$bd"
        }
        if (profile.gender.isNotBlank()) lines += "Gender: ${profile.gender}"
        val place = listOf(profile.city, profile.country).filter { it.isNotBlank() }.joinToString(", ")
        if (place.isNotBlank()) lines += "Location: $place"
        val langs = listOf(profile.language, profile.otherLanguages).filter { it.isNotBlank() }.joinToString("; also ")
        if (langs.isNotBlank()) lines += "Languages: $langs"
        if (profile.status.isNotBlank()) lines += "Study/work: ${profile.status}"
        if (profile.goals.isNotBlank()) lines += "Goals: ${profile.goals}"
        if (profile.interests.isNotBlank()) lines += "Interests: ${profile.interests}"
        if (profile.habits.isNotBlank()) lines += "Habits: ${profile.habits}"
        if (profile.routine.isNotBlank()) lines += "Daily routine: ${profile.routine}"
        if (profile.wakeTime.isNotBlank() || profile.sleepTime.isNotBlank()) lines += "Usually wakes ${profile.wakeTime.ifBlank { "?" }}, sleeps ${profile.sleepTime.ifBlank { "?" }}"
        if (profile.schedule.isNotBlank()) lines += "Study/work schedule: ${profile.schedule}"
        val mem = all()
        if (lines.isEmpty() && mem.isEmpty()) return null
        return buildString {
            append("What you know about the user (from their saved profile and memories). Use it only when it genuinely helps the answer; ")
            append("do not mention personal details unnecessarily, and never invent details that are not listed here.\n")
            lines.forEach { append("- ").append(it).append('\n') }
            if (mem.isNotEmpty()) {
                append("Facts the user asked you to remember (in their own words):\n")
                mem.take(60).forEach { append("- [").append(it.category).append("] ").append(it.content).append('\n') }
            }
        }
    }
}
