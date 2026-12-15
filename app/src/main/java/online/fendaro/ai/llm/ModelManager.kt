package online.fendaro.ai.llm

import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import online.fendaro.ai.FendaroApp
import online.fendaro.ai.R
import online.fendaro.ai.data.db.ModelDao
import online.fendaro.ai.data.db.ModelEntity
import online.fendaro.ai.tasks.NotificationHelper
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

data class CatalogModel(
    val id: String,
    val name: String,
    val role: ModelRole,
    val sizeBytes: Long,
    val url: String,
    val fileName: String,
    val description: String,
    val recommendedCtx: Int = 4096,
    val thinking: Boolean = false,
)

/** Curated GGUF models that run well on a 12 GB phone (Galaxy A56). Sizes verified on Hugging Face. */
object ModelCatalog {
    val models = listOf(
        CatalogModel(
            "qwen2.5-0.5b-q4km", "Qwen2.5 0.5B", ModelRole.FAST, 491_400_032L,
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "Tiny and very fast. Good for quick answers, reminders and simple rewrites. Weak at reasoning.",
            recommendedCtx = 4096
        ),
        CatalogModel(
            "qwen2.5-1.5b-q4km", "Qwen2.5 1.5B", ModelRole.GENERAL, 1_117_320_736L,
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "Best speed/quality balance for everyday chat. Recommended first download. English + Urdu basics.",
            recommendedCtx = 4096
        ),
        CatalogModel(
            "llama3.2-3b-q4km", "Llama 3.2 3B", ModelRole.GENERAL, 2_019_377_696L,
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "Higher quality writing and summaries. Slower (about half the speed of 1.5B models).",
            recommendedCtx = 4096
        ),
        CatalogModel(
            "qwen2.5-coder-1.5b-q4km", "Qwen2.5 Coder 1.5B", ModelRole.CODING, 1_117_320_768L,
            "https://huggingface.co/Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF/resolve/main/qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf",
            "Code generation, explanation and debugging in Python, Kotlin, JS, C/C++, SQL and more.",
            recommendedCtx = 4096
        ),
        CatalogModel(
            "qwen3-1.7b-q8", "Qwen3 1.7B (thinking)", ModelRole.REASONING, 1_834_426_016L,
            "https://huggingface.co/Qwen/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q8_0.gguf",
            "Qwen3-1.7B-Q8_0.gguf",
            "Thinks step by step before answering. Good for maths and logic; slower because it reasons first.",
            recommendedCtx = 4096, thinking = true
        ),
        CatalogModel(
            "qwen3-4b-q4km", "Qwen3 4B (thinking)", ModelRole.REASONING, 2_497_280_256L,
            "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            "Qwen3-4B-Q4_K_M.gguf",
            "Strongest model in the list for reasoning and study. Needs ~3.5 GB RAM; best with 12 GB phones.",
            recommendedCtx = 4096, thinking = true
        ),
    )

    fun byId(id: String) = models.firstOrNull { it.id == id }
}

/** Downloads, imports and deletes on-device models; reports storage. */
class ModelManager(private val context: Context, private val dao: ModelDao) {
    val modelsDir: File = File(context.filesDir, "models").apply { mkdirs() }

    val models: Flow<List<ModelEntity>> = dao.observe()

    suspend fun all() = dao.all()
    suspend fun get(id: String) = dao.byId(id)
    suspend fun ready() = dao.all().filter { it.status == "ready" && File(it.path).exists() }

    fun freeBytes(): Long = StatFs(modelsDir.path).availableBytes
    fun usedBytes(): Long = modelsDir.listFiles()?.sumOf { it.length() } ?: 0L

    suspend fun download(cat: CatalogModel): Result<Unit> {
        if (freeBytes() < cat.sizeBytes + 300L * 1024 * 1024) {
            return Result.failure(IllegalStateException("Not enough free storage: needs ${online.fendaro.ai.core.Fmt.bytes(cat.sizeBytes)} plus 300 MB headroom."))
        }
        val entity = ModelEntity(
            id = cat.id, name = cat.name, fileName = cat.fileName,
            path = File(modelsDir, cat.fileName).path, sizeBytes = cat.sizeBytes,
            roles = cat.role.id, source = "catalog", url = cat.url, status = "queued",
            recommendedCtx = cat.recommendedCtx, thinking = cat.thinking,
        )
        dao.upsert(entity)
        enqueue(entity.id)
        return Result.success(Unit)
    }

    suspend fun addFromUrl(name: String, url: String, role: ModelRole, thinking: Boolean): Result<Unit> {
        val u = url.trim()
        if (!u.startsWith("https://") && !u.startsWith("http://")) return Result.failure(IllegalArgumentException("Enter a full http(s) URL to a .gguf file"))
        val fileName = Uri.parse(u).lastPathSegment?.takeIf { it.endsWith(".gguf", true) }
            ?: return Result.failure(IllegalArgumentException("The URL must point directly to a .gguf file"))
        val id = "url-" + UUID.randomUUID().toString().take(8)
        dao.upsert(
            ModelEntity(
                id = id, name = name.ifBlank { fileName.removeSuffix(".gguf") }, fileName = fileName,
                path = File(modelsDir, "$id-$fileName").path, roles = role.id, source = "url", url = u,
                status = "queued", thinking = thinking,
            )
        )
        enqueue(id)
        return Result.success(Unit)
    }

    /** Copies a .gguf picked with the system file picker into app storage. */
    suspend fun import(uri: Uri, role: ModelRole, thinking: Boolean, onProgress: (Float) -> Unit): Result<ModelEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cr = context.contentResolver
                var name = "model.gguf"
                var size = -1L
                cr.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                        c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
                    }
                }
                require(name.endsWith(".gguf", true)) { "Pick a .gguf model file" }
                if (size > 0 && freeBytes() < size + 200L * 1024 * 1024) error("Not enough free storage to import ${online.fendaro.ai.core.Fmt.bytes(size)}")
                val id = "import-" + UUID.randomUUID().toString().take(8)
                val dest = File(modelsDir, "$id-$name")
                cr.openInputStream(uri)!!.use { input ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(1 shl 20)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            total += n
                            if (size > 0) onProgress(total.toFloat() / size)
                        }
                    }
                }
                if (!isGguf(dest)) { dest.delete(); error("That file is not a GGUF model") }
                val e = ModelEntity(
                    id = id, name = name.removeSuffix(".gguf"), fileName = name, path = dest.path,
                    sizeBytes = dest.length(), downloadedBytes = dest.length(), roles = role.id,
                    source = "import", status = "ready", thinking = thinking,
                )
                dao.upsert(e)
                e
            }
        }

    fun enqueue(id: String) {
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf("id" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).setRequiresStorageNotLow(true).build())
            .addTag("model-download")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("download-$id", ExistingWorkPolicy.KEEP, req)
    }

    suspend fun cancel(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork("download-$id")
        dao.setStatus(id, "paused", null)
    }

    suspend fun delete(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork("download-$id")
        dao.byId(id)?.let { m ->
            File(m.path).delete()
            File(m.path + ".part").delete()
        }
        dao.delete(id)
    }

    suspend fun setRoles(id: String, roles: Set<ModelRole>) {
        dao.byId(id)?.let { dao.upsert(it.copy(roles = roles.joinToString(",") { r -> r.id })) }
    }

    companion object {
        fun isGguf(f: File): Boolean = try {
            RandomAccessFile(f, "r").use { raf ->
                val b = ByteArray(4); raf.readFully(b); String(b, Charsets.US_ASCII) == "GGUF"
            }
        } catch (e: Exception) { false }
    }
}

/** Resumable model download with a progress notification. */
class ModelDownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val notifId = 7000 + (params.inputData.getString("id")?.hashCode() ?: 0) % 1000

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground("Preparing download…", 0, true)

    private fun foreground(text: String, progress: Int, indeterminate: Boolean): ForegroundInfo {
        val n = NotificationCompat.Builder(applicationContext, NotificationHelper.CH_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_stat_fendaro)
            .setContentTitle("Downloading model")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, progress, indeterminate)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(notifId, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(notifId, n)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext as FendaroApp
        val dao = app.container.db.models()
        val id = inputData.getString("id") ?: return@withContext Result.failure()
        val m = dao.byId(id) ?: return@withContext Result.failure()
        val url = m.url ?: return@withContext Result.failure()
        val part = File(m.path + ".part")
        val http: OkHttpClient = app.container.http.newBuilder()
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS).build()
        try {
            runCatching { setForeground(foreground(m.name, 0, true)) }
            var existing = if (part.exists()) part.length() else 0L
            val rb = Request.Builder().url(url).header("User-Agent", "FendaroAI/1.0")
            if (existing > 0) rb.header("Range", "bytes=$existing-")
            http.newCall(rb.build()).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                if (resp.code != 206) existing = 0L // server ignored the range: restart
                val body = resp.body ?: error("empty response")
                val total = if (resp.code == 206) existing + body.contentLength() else body.contentLength()
                dao.progress(id, existing, if (total > 0) total else m.sizeBytes, "downloading")
                RandomAccessFile(part, "rw").use { raf ->
                    raf.setLength(existing)
                    raf.seek(existing)
                    val src = body.byteStream()
                    val buf = ByteArray(256 * 1024)
                    var done = existing
                    var lastUpdate = 0L
                    while (true) {
                        if (isStopped) { dao.setStatus(id, "paused", null); return@withContext Result.failure() }
                        val n = src.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - lastUpdate > 700) {
                            lastUpdate = now
                            dao.progress(id, done, total, "downloading")
                            val pct = if (total > 0) (done * 100 / total).toInt() else 0
                            runCatching { setForeground(foreground("${m.name} · $pct%", pct, total <= 0)) }
                        }
                    }
                    dao.progress(id, done, done, "downloading")
                }
            }
            val dest = File(m.path)
            dest.delete()
            if (!part.renameTo(dest)) error("Could not move the downloaded file")
            if (!ModelManager.isGguf(dest)) { dest.delete(); error("Downloaded file is not a valid GGUF model") }
            dao.upsert(m.copy(status = "ready", sizeBytes = dest.length(), downloadedBytes = dest.length(), error = null))
            (applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notifId)
            NotificationHelper(applicationContext).simple("Model ready", "${m.name} is downloaded and works offline.", "fendaro://settings/models")
            Result.success()
        } catch (e: Exception) {
            dao.setStatus(id, "failed", e.message ?: e.javaClass.simpleName)
            if (runAttemptCount < 3 && e is java.io.IOException) Result.retry() else Result.failure()
        }
    }
}
