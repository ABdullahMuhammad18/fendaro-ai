package online.fendaro.ai.llm.local

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import online.fendaro.ai.data.db.ModelEntity
import online.fendaro.ai.llm.ChatTurn
import online.fendaro.ai.llm.GenParams
import online.fendaro.ai.llm.GenStats
import online.fendaro.ai.llm.LlmEvent
import java.io.File

/** Receives streamed UTF-8 bytes from native code. Return false to stop generation. */
fun interface TokenSink {
    fun onToken(bytes: ByteArray): Boolean
}

/** Thin JNI surface. Implemented in src/main/cpp/fendaro_llama.cpp. */
class LlamaNative {
    external fun nativeInit(nativeLibDir: String)
    external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, nBatch: Int, useMmap: Boolean): Int
    external fun nativeIsLoaded(): Boolean
    external fun nativeModelInfo(): String
    external fun nativeContextSize(): Int
    external fun nativeCountTokens(roles: Array<String>, contents: Array<ByteArray>, thinking: Boolean): Int
    external fun nativeGenerate(
        roles: Array<String>, contents: Array<ByteArray>,
        temp: Float, topP: Float, topK: Int, minP: Float, repeatPenalty: Float,
        maxTokens: Int, thinking: Boolean, sink: TokenSink,
    ): Int
    external fun nativeStop()
    external fun nativeStats(): DoubleArray
    external fun nativeClearCache()
    external fun nativeUnload()
    external fun nativeSystemInfo(): String

    companion object {
        const val ST_DONE = 0
        const val ST_MAX_TOKENS = 1
        const val ST_STOPPED = 2
        const val ST_CONTEXT_FULL = 3
        const val ERR_NOT_LOADED = -1
        const val ERR_TEMPLATE = -2
        const val ERR_PROMPT_LONG = -3
        const val ERR_DECODE = -4
        const val ERR_EXCEPTION = -5
        const val ERR_LOAD_MODEL = -10
        const val ERR_LOAD_CONTEXT = -11
    }
}

sealed interface EngineState {
    data object Unavailable : EngineState
    data object Idle : EngineState
    data class Loading(val name: String) : EngineState
    data class Ready(val name: String, val ctx: Int) : EngineState
    data class Generating(val name: String) : EngineState
    data class Failed(val message: String) : EngineState
}

/**
 * Owns the single on-device model. Loads lazily on first use, keeps it warm while the
 * user is chatting and unloads it after [idleMinutes] without use (or when Android asks
 * for memory) so the phone stays responsive and the battery is not drained.
 */
class LlamaEngine(private val context: Context, private val scope: CoroutineScope) {
    private val native = LlamaNative()
    private val loadMutex = Mutex()
    private var idleJob: Job? = null
    @Volatile private var loadedKey: String? = null
    @Volatile private var loadedName: String = ""

    private val _state = MutableStateFlow<EngineState>(EngineState.Idle)
    val state: StateFlow<EngineState> = _state.asStateFlow()

    var idleMinutes: Int = 5

    val available: Boolean by lazy {
        try {
            System.loadLibrary("fendaro_llama")
            native.nativeInit(context.applicationInfo.nativeLibraryDir)
            true
        } catch (t: Throwable) {
            Log.e("LlamaEngine", "native library unavailable", t)
            _state.value = EngineState.Unavailable
            false
        }
    }

    fun systemInfo(): String = if (available) native.nativeSystemInfo() else "native engine unavailable"

    suspend fun ensureLoaded(model: ModelEntity, nCtx: Int, threads: Int): Result<Unit> = withContext(Dispatchers.IO) {
        if (!available) return@withContext Result.failure(IllegalStateException("The on-device engine failed to load on this phone."))
        loadMutex.withLock {
            val key = "${model.path}|$nCtx|$threads"
            if (loadedKey == key && native.nativeIsLoaded()) return@withLock Result.success(Unit)
            val file = File(model.path)
            if (!file.exists()) return@withLock Result.failure(IllegalStateException("Model file is missing. Download it again in Settings → Models."))
            _state.value = EngineState.Loading(model.name)
            val rc = native.nativeLoad(model.path, nCtx, threads.coerceIn(1, 8), 256, true)
            if (rc != 0) {
                loadedKey = null
                val msg = when (rc) {
                    LlamaNative.ERR_LOAD_MODEL -> "Could not open ${model.name}. The file may be corrupt or not a GGUF model."
                    LlamaNative.ERR_LOAD_CONTEXT -> "Not enough memory for a $nCtx-token context. Lower the context length in Settings → Models."
                    else -> "Model load failed (code $rc)."
                }
                _state.value = EngineState.Failed(msg)
                return@withLock Result.failure(IllegalStateException(msg))
            }
            loadedKey = key
            loadedName = model.name
            _state.value = EngineState.Ready(model.name, native.nativeContextSize())
            Result.success(Unit)
        }
    }

    fun contextSize(): Int = if (available && native.nativeIsLoaded()) native.nativeContextSize() else 0

    fun countTokens(turns: List<ChatTurn>, thinking: Boolean): Int {
        val (roles, contents) = toArrays(turns)
        return native.nativeCountTokens(roles, contents, thinking)
    }

    fun generate(turns: List<ChatTurn>, params: GenParams): Flow<LlmEvent> = callbackFlow {
        idleJob?.cancel()
        _state.value = EngineState.Generating(loadedName)
        val (roles, contents) = toArrays(turns)
        val sink = TokenSink { bytes ->
            trySend(LlmEvent.Delta(String(bytes, Charsets.UTF_8))).isSuccess
        }
        val rc = native.nativeGenerate(
            roles, contents, params.temperature, params.topP, params.topK, params.minP,
            params.repeatPenalty, params.maxTokens, params.thinking, sink
        )
        val s = native.nativeStats()
        val finish = when (rc) {
            LlamaNative.ST_DONE -> "stop"
            LlamaNative.ST_MAX_TOKENS -> "length"
            LlamaNative.ST_STOPPED -> "stopped"
            LlamaNative.ST_CONTEXT_FULL -> "context_full"
            else -> "error"
        }
        if (rc < 0) {
            val msg = when (rc) {
                LlamaNative.ERR_NOT_LOADED -> "The model is not loaded."
                LlamaNative.ERR_TEMPLATE -> "This model's chat template could not be applied."
                LlamaNative.ERR_PROMPT_LONG -> "PROMPT_TOO_LONG"
                LlamaNative.ERR_DECODE -> "The model failed while processing (out of memory?). Try a smaller context length."
                else -> "On-device generation failed (code $rc)."
            }
            send(LlmEvent.Failed(msg))
        } else {
            send(
                LlmEvent.Finished(
                    GenStats(
                        promptTokens = s[0].toInt(), reusedTokens = s[1].toInt(), outputTokens = s[2].toInt(),
                        promptMs = s[3], genMs = s[4], finish = finish
                    )
                )
            )
        }
        _state.value = EngineState.Ready(loadedName, native.nativeContextSize())
        scheduleIdleUnload()
        close()
        awaitClose { native.nativeStop() }
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    fun stop() { if (available) native.nativeStop() }

    fun unload() {
        if (!available) return
        idleJob?.cancel()
        scope.launch(Dispatchers.IO) {
            loadMutex.withLock {
                native.nativeUnload()
                loadedKey = null
                _state.value = EngineState.Idle
            }
        }
    }

    private fun scheduleIdleUnload() {
        idleJob?.cancel()
        if (idleMinutes <= 0) return
        idleJob = scope.launch {
            delay(idleMinutes * 60_000L)
            unload()
        }
    }

    private fun toArrays(turns: List<ChatTurn>): Pair<Array<String>, Array<ByteArray>> =
        turns.map { it.role }.toTypedArray() to turns.map { it.content.toByteArray(Charsets.UTF_8) }.toTypedArray()
}
