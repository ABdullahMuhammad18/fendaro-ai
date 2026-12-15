package online.fendaro.ai

import android.app.Application
import android.content.ComponentCallbacks2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import online.fendaro.ai.backup.BackupManager
import online.fendaro.ai.chat.ChatEngine
import online.fendaro.ai.code.JsSandboxRunner
import online.fendaro.ai.code.RemoteCodeRunner
import online.fendaro.ai.core.ConnectivityObserver
import online.fendaro.ai.core.KeystoreCipher
import online.fendaro.ai.core.TextCipher
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.prefs.SettingsRepository
import online.fendaro.ai.data.repo.MemoryRepository
import online.fendaro.ai.data.repo.TaskRepository
import online.fendaro.ai.files.DocumentRepository
import online.fendaro.ai.files.OcrEngine
import online.fendaro.ai.files.TextExtractor
import online.fendaro.ai.llm.LlmRouter
import online.fendaro.ai.llm.ModelManager
import online.fendaro.ai.llm.local.LlamaEngine
import online.fendaro.ai.tasks.NotificationHelper
import online.fendaro.ai.tasks.TaskScheduler
import online.fendaro.ai.voice.SpeechInput
import online.fendaro.ai.voice.TtsPlayer
import java.util.concurrent.TimeUnit

/** Manual dependency container — no reflection-based DI, keeps startup fast. */
class AppContainer(
    val app: Application,
    val cipher: TextCipher = KeystoreCipher(),
    val db: AppDatabase = AppDatabase.build(app),
) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = SettingsRepository(app, cipher, appScope)
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES) // long generations on remote servers
        .retryOnConnectionFailure(true)
        .build()
    val connectivity = ConnectivityObserver(app)
    val notifier = NotificationHelper(app)
    val engine = LlamaEngine(app, appScope)
    val models = ModelManager(app, db.models())
    val router = LlmRouter(engine, models, settings, http)
    val memory = MemoryRepository(db.memories(), cipher, settings)
    val ocr = OcrEngine()
    val documents = DocumentRepository(app, db, TextExtractor(app, ocr))
    val scheduler = TaskScheduler(app, db, settings, notifier)
    val tasks = TaskRepository(db, scheduler)
    val chatEngine = ChatEngine(app, db, settings, memory, router, documents, ocr, connectivity, appScope)
    val tts by lazy { TtsPlayer(app) }
    val speech by lazy { SpeechInput(app) }
    val jsRunner = JsSandboxRunner(app)
    val remoteRunner = RemoteCodeRunner(http)
    val backup = BackupManager(app, db, settings, memory, scheduler)
}

class FendaroApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.createChannels()
        container.appScope.launch(Dispatchers.IO) {
            // Messages left "streaming" by a killed process are marked stopped.
            container.db.messages().markInterrupted()
            // Re-arm alarms and record anything missed while the app was not running.
            container.scheduler.rescheduleAll("app_start")
        }
        container.appScope.launch {
            container.settings.flow.map { it.idleUnloadMinutes }.distinctUntilChanged().collect { container.engine.idleMinutes = it }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Release the model when Android is short on memory and we're in the background.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND && container.engine.state.value !is online.fendaro.ai.llm.local.EngineState.Generating) {
            container.engine.unload()
        }
    }
}
