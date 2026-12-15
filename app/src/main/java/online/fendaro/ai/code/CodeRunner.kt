package online.fendaro.ai.code

import android.content.Context
import androidx.javascriptengine.IsolateStartupParameters
import androidx.javascriptengine.JavaScriptSandbox
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import online.fendaro.ai.core.AppJson
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class RunResult(val output: String, val error: String?, val exitCode: Int, val millis: Long, val where: String)

private suspend fun <T> ListenableFuture<T>.awaitResult(): T = suspendCancellableCoroutine { cont ->
    addListener({
        try { cont.resume(get()) } catch (e: java.util.concurrent.ExecutionException) { cont.resumeWithException(e.cause ?: e) } catch (e: Exception) { cont.resumeWithException(e) }
    }, Executors.newSingleThreadExecutor())
    cont.invokeOnCancellation { cancel(true) }
}

/**
 * Runs JavaScript in Android's JavaScriptSandbox: a separate, isolated process with no
 * network, file-system or app access, a heap limit and a timeout. Code only ever runs
 * after the user taps "Run".
 */
class JsSandboxRunner(private val context: Context) {
    fun supported(): Boolean = runCatching { JavaScriptSandbox.isSupported() }.getOrDefault(false)

    suspend fun run(code: String, timeoutMs: Long = 8_000): RunResult = withContext(Dispatchers.IO) {
        if (!supported()) return@withContext RunResult("", "JavaScriptSandbox is not supported by this phone's WebView. Update 'Android System WebView' from the Play Store.", 1, 0, "Phone sandbox")
        val started = System.currentTimeMillis()
        val sandbox = JavaScriptSandbox.createConnectedInstanceAsync(context.applicationContext).awaitResult()
        try {
            val params = IsolateStartupParameters()
            if (sandbox.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) params.maxHeapSizeBytes = 64L * 1024 * 1024
            val isolate = sandbox.createIsolate(params)
            try {
                val wrapped = WRAPPER.replace("/*__CODE__*/", code)
                val out = withTimeout(timeoutMs) { isolate.evaluateJavaScriptAsync(wrapped).awaitResult() }
                val err = out.lines().filter { it.startsWith("Uncaught ") }.joinToString("\n").ifBlank { null }
                RunResult(out, err, if (err == null) 0 else 1, System.currentTimeMillis() - started, "Phone sandbox (isolated JS)")
            } finally { runCatching { isolate.close() } }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            RunResult("", "Stopped after ${timeoutMs / 1000}s (infinite loop?)", 124, System.currentTimeMillis() - started, "Phone sandbox (isolated JS)")
        } catch (e: Exception) {
            RunResult("", e.message ?: e.javaClass.simpleName, 1, System.currentTimeMillis() - started, "Phone sandbox (isolated JS)")
        } finally { runCatching { sandbox.close() } }
    }

    companion object {
        private val WRAPPER = """
            (function () {
              const __out = [];
              const __fmt = (a) => a.map(x => (typeof x === 'object' && x !== null) ? (() => { try { return JSON.stringify(x); } catch (e) { return String(x); } })() : String(x)).join(' ');
              const console = { log: (...a) => __out.push(__fmt(a)), info: (...a) => __out.push(__fmt(a)), warn: (...a) => __out.push('Warning: ' + __fmt(a)), error: (...a) => __out.push('Error: ' + __fmt(a)) };
              let __r;
              try { __r = (function () {
            /*__CODE__*/
              })(); } catch (e) { __out.push('Uncaught ' + (e && e.stack ? e.stack : e)); }
              if (__r !== undefined) __out.push('=> ' + __fmt([__r]));
              return __out.join('\n');
            })()
        """.trimIndent()
    }
}

/**
 * Sends code to the optional Fendaro Companion on the user's laptop/VPS (see
 * companion/fendaro_companion.py), which runs it in a network-less Docker container.
 */
class RemoteCodeRunner(private val http: OkHttpClient) {
    suspend fun run(baseUrl: String, token: String, language: String, code: String, stdin: String = ""): RunResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val body = buildJsonObject { put("language", language); put("code", code); put("stdin", stdin); put("timeout", 20) }
            val req = Request.Builder().url(baseUrl.trimEnd('/') + "/run")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
                .build()
            val client = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
            client.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (!r.isSuccessful) return@withContext RunResult("", "Companion HTTP ${r.code}: ${text.take(300)}", 1, System.currentTimeMillis() - started, "Companion")
                val o = AppJson.parseToJsonElement(text).jsonObject
                RunResult(
                    output = o["stdout"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    error = o["stderr"]?.jsonPrimitive?.contentOrNull?.ifBlank { null },
                    exitCode = o["exit_code"]?.jsonPrimitive?.intOrNull ?: 0,
                    millis = System.currentTimeMillis() - started,
                    where = "Companion · " + (o["sandbox"]?.jsonPrimitive?.contentOrNull ?: "?"),
                )
            }
        } catch (e: Exception) {
            RunResult("", "Could not reach the companion at $baseUrl (${e.message})", 1, System.currentTimeMillis() - started, "Companion")
        }
    }
}

object Languages {
    /** File extension for downloads, from a code-fence language tag. */
    fun extension(lang: String): String = when (lang.lowercase()) {
        "kotlin", "kt" -> "kt"; "java" -> "java"; "python", "py" -> "py"; "javascript", "js" -> "js"
        "typescript", "ts" -> "ts"; "c" -> "c"; "cpp", "c++" -> "cpp"; "csharp", "c#", "cs" -> "cs"
        "go" -> "go"; "rust", "rs" -> "rs"; "swift" -> "swift"; "php" -> "php"; "ruby", "rb" -> "rb"
        "html" -> "html"; "css" -> "css"; "sql" -> "sql"; "bash", "sh", "shell", "zsh" -> "sh"
        "json" -> "json"; "yaml", "yml" -> "yaml"; "xml" -> "xml"; "markdown", "md" -> "md"
        "dart" -> "dart"; "r" -> "r"; "lua" -> "lua"; "powershell", "ps1" -> "ps1"
        else -> "txt"
    }

    fun runnableOnPhone(lang: String) = lang.lowercase() in setOf("javascript", "js")
    fun runnableOnCompanion(lang: String) = lang.lowercase() in setOf("python", "py", "javascript", "js", "bash", "sh", "shell")
}
