package online.fendaro.ai.llm.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flow
import online.fendaro.ai.data.db.ModelEntity
import online.fendaro.ai.llm.ChatTurn
import online.fendaro.ai.llm.ExecLocation
import online.fendaro.ai.llm.GenParams
import online.fendaro.ai.llm.LlmEvent
import online.fendaro.ai.llm.LlmProvider

/** On-device GGUF model through llama.cpp. Works fully offline. */
class LocalLlamaProvider(
    private val engine: LlamaEngine,
    private val model: ModelEntity,
) : LlmProvider {
    override val location = ExecLocation.ON_DEVICE
    override val label = "On-device · ${model.name}"
    override val supportsVision = false
    override val requiresInternet = false

    override fun stream(turns: List<ChatTurn>, params: GenParams): Flow<LlmEvent> = flow {
        val ctx = params.contextLength.coerceIn(512, 32768)
        val loaded = engine.ensureLoaded(model, ctx, params.threads)
        if (loaded.isFailure) {
            emit(LlmEvent.Failed(loaded.exceptionOrNull()?.message ?: "Model failed to load"))
            return@flow
        }
        val fitted = fitToContext(turns, params)
        if (fitted == null) {
            emit(LlmEvent.Failed("This message is too long for the model's context window (${engine.contextSize()} tokens). Shorten it or raise the context length."))
            return@flow
        }
        engine.generate(fitted, params).collect { ev ->
            if (ev is LlmEvent.Failed && ev.message == "PROMPT_TOO_LONG") {
                emit(LlmEvent.Failed("The conversation no longer fits in the context window. Start a new chat or raise the context length."))
            } else emit(ev)
        }
    }.flowOn(Dispatchers.IO)

    /**
     * Drops the oldest turns (keeping the system prompt and the latest user message) until
     * the rendered prompt leaves room for the answer. Uses the model's real tokenizer.
     */
    private fun fitToContext(turns: List<ChatTurn>, params: GenParams): List<ChatTurn>? {
        val nCtx = engine.contextSize().takeIf { it > 0 } ?: params.contextLength
        val reserve = minOf(params.maxTokens, nCtx / 3).coerceAtLeast(128)
        val budget = nCtx - reserve
        val list = turns.toMutableList()
        repeat(64) {
            val n = engine.countTokens(list, params.thinking)
            if (n < 0) return list // let native report the real error
            if (n <= budget) return list
            val firstDroppable = list.indexOfFirst { it.role != "system" }
            if (firstDroppable >= 0 && firstDroppable < list.lastIndex) {
                list.removeAt(firstDroppable)
            } else {
                // Only system + latest message left: shrink the longest one proportionally.
                val idx = list.indices.maxByOrNull { list[it].content.length } ?: return null
                val c = list[idx].content
                if (c.length < 400) return null
                val keep = (c.length * budget.toDouble() / n * 0.9).toInt().coerceAtLeast(200)
                list[idx] = list[idx].copy(content = c.take(keep) + "\n…[truncated to fit the context window]")
            }
        }
        return list
    }
}
