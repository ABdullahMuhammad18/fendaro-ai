package online.fendaro.ai.llm

import okhttp3.OkHttpClient
import online.fendaro.ai.data.db.ModelEntity
import online.fendaro.ai.data.prefs.AppSettings
import online.fendaro.ai.data.prefs.EndpointKind
import online.fendaro.ai.data.prefs.RemoteEndpoint
import online.fendaro.ai.data.prefs.SettingsRepository
import online.fendaro.ai.llm.local.LlamaEngine
import online.fendaro.ai.llm.local.LocalLlamaProvider
import online.fendaro.ai.llm.remote.OllamaProvider
import online.fendaro.ai.llm.remote.OpenAiCompatibleProvider
import online.fendaro.ai.llm.remote.toLocation

/** An entry in the model selector. */
data class ModelOption(
    val target: ModelTarget,
    val title: String,
    val subtitle: String,
    val location: ExecLocation,
    val roles: Set<ModelRole>,
)

data class Resolved(
    val provider: LlmProvider,
    val target: ModelTarget,
    val thinkingCapable: Boolean,
)

/** Decides which model answers a request: explicit choice → role → default → anything available. */
class LlmRouter(
    private val engine: LlamaEngine,
    private val models: ModelManager,
    private val settings: SettingsRepository,
    private val http: OkHttpClient,
) {
    suspend fun options(): List<ModelOption> {
        val s = settings.current()
        val local = models.ready().map { m ->
            ModelOption(
                ModelTarget(ModelTarget.Kind.LOCAL, m.id), m.name,
                "On-device · " + online.fendaro.ai.core.Fmt.bytes(m.sizeBytes),
                ExecLocation.ON_DEVICE, rolesOf(m)
            )
        }
        val remote = s.endpoints.filter { it.enabled }.flatMap { ep ->
            listOf(ep.defaultModel, ep.visionModel).filter { it.isNotBlank() }.distinct().map { model ->
                ModelOption(
                    ModelTarget(ModelTarget.Kind.REMOTE, ep.id, model), model,
                    "${ep.place.toLocation().label} · ${ep.name}", ep.place.toLocation(),
                    if (model == ep.visionModel) setOf(ModelRole.VISION) else setOf(ModelRole.GENERAL)
                )
            }
        }
        return local + remote
    }

    suspend fun resolve(mode: ResponseMode, override: ModelTarget?, needVision: Boolean = false): Result<Resolved> {
        val s = settings.current()
        val candidates = buildList {
            override?.let { add(it) }
            if (needVision) {
                ModelTarget.decode(s.roleTargets[ModelRole.VISION.id])?.let { add(it) }
                s.endpoints.filter { it.enabled && it.visionModel.isNotBlank() }
                    .forEach { add(ModelTarget(ModelTarget.Kind.REMOTE, it.id, it.visionModel)) }
            }
            if (s.autoModelByMode) ModelTarget.decode(s.roleTargets[mode.role.id])?.let { add(it) }
            ModelTarget.decode(s.defaultTarget)?.let { add(it) }
        }
        for (t in candidates) {
            build(t, s, mode)?.let { r ->
                if (!needVision || r.provider.supportsVision || t == override) return Result.success(r)
            }
        }
        // Fallbacks: best local model for the role, then any local model, then any remote endpoint.
        val ready = models.ready()
        val byRole = ready.firstOrNull { mode.role in rolesOf(it) }
            ?: ready.firstOrNull { ModelRole.GENERAL in rolesOf(it) }
            ?: ready.firstOrNull()
        byRole?.let { m -> return Result.success(Resolved(LocalLlamaProvider(engine, m), ModelTarget(ModelTarget.Kind.LOCAL, m.id), m.thinking)) }
        s.endpoints.firstOrNull { it.enabled && it.defaultModel.isNotBlank() }?.let { ep ->
            build(ModelTarget(ModelTarget.Kind.REMOTE, ep.id, ep.defaultModel), s, mode)?.let { return Result.success(it) }
        }
        return Result.failure(
            LlmUnavailableException(
                "No model is available yet. Download one in Settings → Models (works offline), " +
                    "or connect your laptop/VPS in Settings → Connections."
            )
        )
    }

    suspend fun providerFor(target: ModelTarget?): Resolved? {
        target ?: return null
        return build(target, settings.current(), ResponseMode.NORMAL)
    }

    private suspend fun build(t: ModelTarget, s: AppSettings, mode: ResponseMode): Resolved? = when (t.kind) {
        ModelTarget.Kind.LOCAL -> models.get(t.id)?.takeIf { it.status == "ready" && java.io.File(it.path).exists() }?.let {
            Resolved(LocalLlamaProvider(engine, it), t, it.thinking)
        }
        ModelTarget.Kind.REMOTE -> s.endpoints.firstOrNull { it.id == t.id && it.enabled }?.let { ep ->
            val model = t.model.ifBlank { ep.defaultModel }
            if (model.isBlank()) null else Resolved(remote(ep, model), t.copy(model = model), looksThinking(model))
        }
    }

    fun remote(ep: RemoteEndpoint, model: String): LlmProvider {
        val vision = model == ep.visionModel || looksVision(model)
        return when (ep.kind) {
            EndpointKind.OLLAMA -> OllamaProvider(http, ep, model, vision)
            EndpointKind.OPENAI_COMPATIBLE -> OpenAiCompatibleProvider(http, ep, settings.decryptSecret(ep.apiKeyEnc), model, vision)
        }
    }

    companion object {
        fun rolesOf(m: ModelEntity): Set<ModelRole> = m.roles.split(',').filter { it.isNotBlank() }.map { ModelRole.of(it.trim()) }.toSet()

        private val visionHints = listOf("llava", "-vl", "vl:", "vision", "gemma3", "gemma-3", "minicpm-v", "moondream", "gpt-4o", "gpt-4.1", "gpt-5", "pixtral", "qwen2.5vl", "qwen3-vl", "bakllava")
        fun looksVision(model: String) = visionHints.any { model.lowercase().contains(it) }
        fun looksThinking(model: String) = listOf("qwen3", "deepseek-r1", "r1-distill", "qwq", "gpt-oss", "magistral").any { model.lowercase().contains(it) }
    }
}
