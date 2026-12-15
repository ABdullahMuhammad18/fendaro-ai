package online.fendaro.ai.llm.remote

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.data.prefs.EndpointKind
import online.fendaro.ai.data.prefs.EndpointPlace
import online.fendaro.ai.data.prefs.RemoteEndpoint
import online.fendaro.ai.llm.ChatTurn
import online.fendaro.ai.llm.ExecLocation
import online.fendaro.ai.llm.GenParams
import online.fendaro.ai.llm.GenStats
import online.fendaro.ai.llm.LlmEvent
import online.fendaro.ai.llm.LlmProvider
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

fun EndpointPlace.toLocation() = when (this) {
    EndpointPlace.LOCAL_COMPUTER -> ExecLocation.LOCAL_COMPUTER
    EndpointPlace.VPS -> ExecLocation.VPS
    EndpointPlace.EXTERNAL_API -> ExecLocation.EXTERNAL_API
}

private val JSON_MT = "application/json".toMediaType()

private fun String.trimSlash() = trimEnd('/')

/** OpenAI-style base: accepts "http://host:1234" or "http://host:1234/v1". */
private fun openAiBase(url: String): String = url.trimSlash().let { if (it.endsWith("/v1")) it else "$it/v1" }

/**
 * Streams from an Ollama server (laptop, VPS or Tailscale address) using /api/chat.
 * Vision models (llava, qwen2.5vl, gemma3 …) receive images as base64.
 */
class OllamaProvider(
    private val http: OkHttpClient,
    private val endpoint: RemoteEndpoint,
    private val model: String,
    override val supportsVision: Boolean,
) : LlmProvider {
    override val location = endpoint.place.toLocation()
    override val label = "${location.label} · ${endpoint.name} · $model"
    override val requiresInternet = true

    override fun stream(turns: List<ChatTurn>, params: GenParams): Flow<LlmEvent> = callbackFlow {
        val body = buildJsonObject {
            put("model", model)
            put("stream", true)
            put("messages", buildJsonArray {
                turns.forEach { t ->
                    add(buildJsonObject {
                        put("role", t.role)
                        put("content", t.content)
                        if (t.images.isNotEmpty()) put("images", buildJsonArray {
                            t.images.forEach { add(kotlinx.serialization.json.JsonPrimitive(Base64.encodeToString(it, Base64.NO_WRAP))) }
                        })
                    })
                }
            })
            put("options", buildJsonObject {
                put("temperature", params.temperature)
                put("top_p", params.topP)
                put("top_k", params.topK)
                put("num_ctx", params.contextLength)
                put("num_predict", params.maxTokens)
                put("repeat_penalty", params.repeatPenalty)
            })
            if (!params.thinking) put("think", false)
        }
        val req = Request.Builder()
            .url(endpoint.baseUrl.trimSlash() + "/api/chat")
            .post(body.toString().toRequestBody(JSON_MT))
            .build()
        val call = http.newCall(req)
        val started = System.currentTimeMillis()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) trySend(LlmEvent.Failed(networkError(endpoint, e)))
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        trySend(LlmEvent.Failed("${endpoint.name}: HTTP ${r.code} ${r.body?.string()?.take(300).orEmpty()}"))
                        close(); return
                    }
                    val src = r.body?.source() ?: run { close(); return }
                    var outTokens = 0
                    var promptTokens = 0
                    var thinkingOpen = false
                    try {
                        while (!src.exhausted()) {
                            val line = src.readUtf8Line() ?: break
                            if (line.isBlank()) continue
                            val obj = AppJson.parseToJsonElement(line).jsonObject
                            obj["error"]?.jsonPrimitive?.contentOrNull?.let { trySend(LlmEvent.Failed("${endpoint.name}: $it")); break }
                            val msg = obj["message"]?.jsonObject
                            val thinking = msg?.get("thinking")?.jsonPrimitive?.contentOrNull.orEmpty()
                            val content = msg?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (thinking.isNotEmpty()) {
                                if (!thinkingOpen) { trySend(LlmEvent.Delta("<think>")); thinkingOpen = true }
                                trySend(LlmEvent.Delta(thinking))
                            }
                            if (content.isNotEmpty()) {
                                if (thinkingOpen) { trySend(LlmEvent.Delta("</think>\n")); thinkingOpen = false }
                                trySend(LlmEvent.Delta(content))
                            }
                            if (obj["done"]?.jsonPrimitive?.contentOrNull == "true") {
                                outTokens = obj["eval_count"]?.jsonPrimitive?.intOrNull ?: 0
                                promptTokens = obj["prompt_eval_count"]?.jsonPrimitive?.intOrNull ?: 0
                                val evalNs = obj["eval_duration"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
                                val promptNs = obj["prompt_eval_duration"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
                                trySend(
                                    LlmEvent.Finished(
                                        GenStats(
                                            promptTokens = promptTokens, outputTokens = outTokens,
                                            promptMs = promptNs / 1e6,
                                            genMs = if (evalNs > 0) evalNs / 1e6 else (System.currentTimeMillis() - started).toDouble(),
                                            finish = obj["done_reason"]?.jsonPrimitive?.contentOrNull ?: "stop"
                                        )
                                    )
                                )
                                break
                            }
                        }
                    } catch (e: Exception) {
                        if (!call.isCanceled()) trySend(LlmEvent.Failed("${endpoint.name}: stream interrupted (${e.message})"))
                    }
                }
                close()
            }
        })
        awaitClose { call.cancel() }
    }.flowOn(Dispatchers.IO)
}

/**
 * Any OpenAI-compatible server: llama.cpp server, LM Studio, vLLM, LocalAI, OpenRouter,
 * OpenAI itself … Streams Server-Sent Events from /v1/chat/completions.
 */
class OpenAiCompatibleProvider(
    private val http: OkHttpClient,
    private val endpoint: RemoteEndpoint,
    private val apiKey: String,
    private val model: String,
    override val supportsVision: Boolean,
) : LlmProvider {
    override val location = endpoint.place.toLocation()
    override val label = "${location.label} · ${endpoint.name} · $model"
    override val requiresInternet = true

    override fun stream(turns: List<ChatTurn>, params: GenParams): Flow<LlmEvent> = callbackFlow {
        val body = buildJsonObject {
            put("model", model)
            put("stream", true)
            put("temperature", params.temperature)
            put("top_p", params.topP)
            put("max_tokens", params.maxTokens)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            put("messages", buildJsonArray {
                turns.forEach { t ->
                    add(buildJsonObject {
                        put("role", t.role)
                        if (t.images.isEmpty()) put("content", t.content) else put("content", buildJsonArray {
                            add(buildJsonObject { put("type", "text"); put("text", t.content) })
                            t.images.forEach { img ->
                                add(buildJsonObject {
                                    put("type", "image_url")
                                    put("image_url", buildJsonObject {
                                        put("url", "data:image/jpeg;base64," + Base64.encodeToString(img, Base64.NO_WRAP))
                                    })
                                })
                            }
                        })
                    })
                }
            })
        }
        val rb = Request.Builder()
            .url(openAiBase(endpoint.baseUrl) + "/chat/completions")
            .post(body.toString().toRequestBody(JSON_MT))
            .header("Accept", "text/event-stream")
        if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer $apiKey")
        val call = http.newCall(rb.build())
        val started = System.currentTimeMillis()
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) trySend(LlmEvent.Failed(networkError(endpoint, e)))
                close()
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        trySend(LlmEvent.Failed("${endpoint.name}: HTTP ${r.code} ${r.body?.string()?.take(300).orEmpty()}"))
                        close(); return
                    }
                    val src = r.body?.source() ?: run { close(); return }
                    var out = 0
                    var promptTokens = 0
                    var finish = "stop"
                    var reasoningOpen = false
                    try {
                        while (!src.exhausted()) {
                            val line = src.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            val obj = AppJson.parseToJsonElement(data).jsonObject
                            obj["usage"]?.let { u ->
                                if (u is JsonObject) {
                                    out = u["completion_tokens"]?.jsonPrimitive?.intOrNull ?: out
                                    promptTokens = u["prompt_tokens"]?.jsonPrimitive?.intOrNull ?: promptTokens
                                }
                            }
                            val choices = obj["choices"] as? JsonArray ?: continue
                            val ch = choices.firstOrNull()?.jsonObject ?: continue
                            ch["finish_reason"]?.jsonPrimitive?.contentOrNull?.let { finish = it }
                            val delta = ch["delta"]?.jsonObject ?: continue
                            val reasoning = (delta["reasoning_content"] ?: delta["reasoning"])?.jsonPrimitive?.contentOrNull.orEmpty()
                            val content = delta["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (reasoning.isNotEmpty()) {
                                if (!reasoningOpen) { trySend(LlmEvent.Delta("<think>")); reasoningOpen = true }
                                trySend(LlmEvent.Delta(reasoning))
                            }
                            if (content.isNotEmpty()) {
                                if (reasoningOpen) { trySend(LlmEvent.Delta("</think>\n")); reasoningOpen = false }
                                trySend(LlmEvent.Delta(content)); out++
                            }
                        }
                        trySend(
                            LlmEvent.Finished(
                                GenStats(
                                    promptTokens = promptTokens, outputTokens = out,
                                    genMs = (System.currentTimeMillis() - started).toDouble(), finish = finish
                                )
                            )
                        )
                    } catch (e: Exception) {
                        if (!call.isCanceled()) trySend(LlmEvent.Failed("${endpoint.name}: stream interrupted (${e.message})"))
                    }
                }
                close()
            }
        })
        awaitClose { call.cancel() }
    }.flowOn(Dispatchers.IO)
}

private fun networkError(ep: RemoteEndpoint, e: IOException): String {
    val where = when (ep.place) {
        EndpointPlace.LOCAL_COMPUTER -> "your computer"
        EndpointPlace.VPS -> "your VPS"
        EndpointPlace.EXTERNAL_API -> ep.name
    }
    return "Could not reach $where at ${ep.baseUrl} (${e.message ?: e.javaClass.simpleName}). " +
        "Check that the server is running and reachable (same Wi-Fi or Tailscale)."
}

/** Model listing and health checks for the Connections screen. */
object RemoteApi {
    suspend fun listModels(http: OkHttpClient, ep: RemoteEndpoint, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = when (ep.kind) {
                    EndpointKind.OLLAMA -> ep.baseUrl.trimSlash() + "/api/tags"
                    EndpointKind.OPENAI_COMPATIBLE -> openAiBase(ep.baseUrl) + "/models"
                }
                val rb = Request.Builder().url(url).get()
                if (apiKey.isNotBlank()) rb.header("Authorization", "Bearer $apiKey")
                http.newCall(rb.build()).execute().use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    val root = AppJson.parseToJsonElement(r.body!!.string()).jsonObject
                    when (ep.kind) {
                        EndpointKind.OLLAMA -> root["models"]!!.jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
                        EndpointKind.OPENAI_COMPATIBLE -> root["data"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
                    }.sorted()
                }
            }
        }

    @Suppress("unused")
    private fun JsonObject.intField(k: String) = this[k]?.jsonPrimitive?.int
}
