package online.fendaro.ai.llm

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Where an answer was physically computed. Always shown under the answer. */
enum class ExecLocation(val label: String) {
    ON_DEVICE("On-device"),
    LOCAL_COMPUTER("Local computer"),
    VPS("VPS"),
    EXTERNAL_API("External API"),
}

enum class ModelRole(val id: String, val title: String, val hint: String) {
    FAST("fast", "Fast", "Short everyday answers"),
    GENERAL("general", "General", "Balanced responses"),
    CODING("coding", "Coding", "Programming and debugging"),
    REASONING("reasoning", "Reasoning", "Maths and logic"),
    VISION("vision", "Vision", "Screenshots and images"),
    CUSTOM("custom", "Custom", "Your own model for Custom mode");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: GENERAL }
}

/**
 * Which model answers: an on-device GGUF ([Kind.LOCAL], id = model id) or a model on a
 * remote endpoint ([Kind.REMOTE], id = endpoint id, model = model name on that server).
 */
data class ModelTarget(val kind: Kind, val id: String, val model: String = "") {
    enum class Kind { LOCAL, REMOTE }

    fun encode(): String = when (kind) {
        Kind.LOCAL -> "local:$id"
        Kind.REMOTE -> "remote:$id:$model"
    }

    companion object {
        fun decode(s: String?): ModelTarget? {
            if (s.isNullOrBlank()) return null
            return when {
                s.startsWith("local:") -> ModelTarget(Kind.LOCAL, s.removePrefix("local:"))
                s.startsWith("remote:") -> {
                    val rest = s.removePrefix("remote:")
                    val i = rest.indexOf(':')
                    if (i < 0) ModelTarget(Kind.REMOTE, rest, "") else ModelTarget(Kind.REMOTE, rest.substring(0, i), rest.substring(i + 1))
                }
                else -> null
            }
        }
    }
}

data class ChatTurn(
    val role: String,
    val content: String,
    /** JPEG/PNG bytes for vision-capable remote models. */
    val images: List<ByteArray> = emptyList(),
)

data class GenParams(
    val temperature: Float = 0.6f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val minP: Float = 0.05f,
    val repeatPenalty: Float = 1.1f,
    val maxTokens: Int = 1024,
    val contextLength: Int = 4096,
    val threads: Int = 4,
    val thinking: Boolean = false,
)

@Serializable
data class GenStats(
    val promptTokens: Int = 0,
    val reusedTokens: Int = 0,
    val outputTokens: Int = 0,
    val promptMs: Double = 0.0,
    val genMs: Double = 0.0,
    val finish: String = "stop",
) {
    val tokensPerSecond: Double get() = if (genMs > 0) outputTokens / (genMs / 1000.0) else 0.0
}

sealed interface LlmEvent {
    data class Delta(val text: String) : LlmEvent
    data class Finished(val stats: GenStats) : LlmEvent
    data class Failed(val message: String) : LlmEvent
}

interface LlmProvider {
    val location: ExecLocation
    /** Human label shown under answers, e.g. "On-device · Qwen2.5 1.5B". */
    val label: String
    val supportsVision: Boolean
    val requiresInternet: Boolean
    fun stream(turns: List<ChatTurn>, params: GenParams): Flow<LlmEvent>
}

class LlmUnavailableException(message: String) : Exception(message)

/** Strips a leading "<think>…</think>" block, returning (reasoning, answer). */
fun splitReasoning(text: String): Pair<String?, String> {
    val t = text.trimStart()
    if (!t.startsWith("<think>")) return null to text
    val end = t.indexOf("</think>")
    return if (end < 0) t.removePrefix("<think>").trim() to "" else
        t.substring(7, end).trim() to t.substring(end + 8).trimStart()
}
