package online.fendaro.ai

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import online.fendaro.ai.charts.Aggregate
import online.fendaro.ai.charts.ChartSpec
import online.fendaro.ai.charts.ChartType
import online.fendaro.ai.chat.ChatCard
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.core.PlainCipher
import online.fendaro.ai.create.Deck
import online.fendaro.ai.create.DeckFormat
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.ConversationEntity
import online.fendaro.ai.data.db.CreationEntity
import online.fendaro.ai.data.db.DocumentEntity
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.data.db.ModelEntity
import online.fendaro.ai.data.db.MsgStatus
import online.fendaro.ai.data.db.Roles
import online.fendaro.ai.data.db.TaskEntity
import online.fendaro.ai.data.db.TaskTypes
import online.fendaro.ai.data.prefs.ThemeMode
import online.fendaro.ai.domain.Recurrence
import online.fendaro.ai.domain.RecurrenceType
import online.fendaro.ai.domain.TaskDraft
import online.fendaro.ai.llm.GenStats
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.chat.ChatScreen
import online.fendaro.ai.ui.create.ChartScreen
import online.fendaro.ai.ui.create.CreateScreen
import online.fendaro.ai.ui.create.PresentationScreen
import online.fendaro.ai.ui.create.SavedChart
import online.fendaro.ai.ui.files.FilesScreen
import online.fendaro.ai.ui.memory.MemoryScreen
import online.fendaro.ai.ui.onboarding.OnboardingScreen
import online.fendaro.ai.ui.settings.ModelsScreen
import online.fendaro.ai.ui.settings.SettingsScreen
import online.fendaro.ai.ui.tasks.TaskEditorScreen
import online.fendaro.ai.ui.tasks.TasksScreen
import online.fendaro.ai.ui.theme.FendaroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the real app screens (real Compose code, real Room data) on the JVM with
 * Robolectric native graphics and saves PNGs to app/build/screenshots — a preview of the
 * app at Galaxy A56 size (411 × 891 dp), dark theme.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun seed(app: AppContainer): Long = runBlocking {
        app.settings.update { it.copy(onboardingDone = true, theme = ThemeMode.DARK) }
        app.settings.updateProfile {
            it.copy(fullName = "Abdullah Muhammad", preferredName = "Abdullah", birthDate = "2007-07-16", city = "Lahore", country = "Pakistan",
                status = "Student", goals = "Pass NUST NET; grow Fendaro", interests = "AI, web design", habits = "Study every evening", wakeTime = "06:30", sleepTime = "23:00")
        }
        val dir = File(app.app.filesDir, "models").apply { mkdirs() }
        File(dir, "qwen2.5-1.5b-instruct-q4_k_m.gguf").writeBytes("GGUF".toByteArray())
        app.db.models().upsert(ModelEntity("qwen2.5-1.5b-q4km", "Qwen2.5 1.5B", "qwen2.5-1.5b-instruct-q4_k_m.gguf", File(dir, "qwen2.5-1.5b-instruct-q4_k_m.gguf").path, 1_117_320_736, 1_117_320_736, "general", status = "ready"))
        app.db.models().upsert(ModelEntity("qwen2.5-coder-1.5b-q4km", "Qwen2.5 Coder 1.5B", "c.gguf", File(dir, "c.gguf").path, 1_117_320_768, 402_000_000, "coding", status = "downloading"))

        val cid = app.db.conversations().insert(ConversationEntity(title = "Binary search complexity", mode = "direct"))
        app.db.conversations().insert(ConversationEntity(title = "Weekly study plan", mode = "study", pinned = true))
        app.db.messages().insert(MessageEntity(conversationId = cid, role = Roles.USER, content = "What's the time complexity of binary search? Show Kotlin."))
        app.db.messages().insert(
            MessageEntity(
                conversationId = cid, role = Roles.ASSISTANT, source = "On-device · Qwen2.5 1.5B", mode = "direct",
                stats = AppJson.encodeToString(GenStats.serializer(), GenStats(promptTokens = 180, outputTokens = 210, genMs = 14_800.0)),
                content = """
                    **O(log n)** time, **O(1)** extra space (iterative).

                    | Case | Comparisons |
                    |---|---|
                    | Best | 1 |
                    | Worst | ⌊log₂ n⌋ + 1 |

                    ```kotlin
                    fun search(a: IntArray, x: Int): Int {
                        var lo = 0; var hi = a.lastIndex
                        while (lo <= hi) {
                            val mid = (lo + hi) ushr 1
                            when {
                                a[mid] == x -> return mid
                                a[mid] < x -> lo = mid + 1
                                else -> hi = mid - 1
                            }
                        }
                        return -1
                    }
                    ```
                    The array **must be sorted**; otherwise the result is wrong.
                """.trimIndent()
            )
        )
        app.db.messages().insert(MessageEntity(conversationId = cid, role = Roles.USER, content = "Remind me to study every day at 7:30 PM", status = MsgStatus.COMMAND))
        app.db.messages().insert(MessageEntity(conversationId = cid, role = Roles.CARD, content = ChatCard.Task(
            "Remind me to study every day at 7:30 PM", TaskDraft("Study", "reminder", null, Recurrence(RecurrenceType.DAILY, "19:30")), state = "created", taskId = 1).encode()))

        app.tasks.save(TaskEntity(title = "Study", schedule = Recurrence(RecurrenceType.DAILY, "19:30").encode()))
        app.tasks.save(TaskEntity(title = "Ask me five maths questions", type = TaskTypes.AI_ACTION, aiPrompt = "Ask me five maths questions.", schedule = Recurrence(RecurrenceType.DAILY, "19:00").encode()))
        app.tasks.save(TaskEntity(title = "Prepare my weekly study plan", type = TaskTypes.AI_ACTION, aiPrompt = "Prepare my weekly study plan.", schedule = Recurrence(RecurrenceType.WEEKLY, "09:00", daysOfWeek = listOf(7)).encode()))
        app.tasks.save(TaskEntity(title = "Your birthday is in 1 week", schedule = Recurrence(RecurrenceType.YEARLY, "09:00", monthDay = "07-09").encode()))

        app.memory.save("I study every evening", "Study", null, false, "chat")
        app.memory.save("My birthday is 16 July", "Personal", "birthday", false, "chat")
        app.memory.save("Preparing for NUST NET (BS Computer Science)", "Goals", null, false, "manual")
        app.memory.save("Prefer answers with examples and formulas", "Preferences", null, false, "onboarding")

        app.db.documents().insert(DocumentEntity(name = "NET-syllabus-2027.pdf", mime = "application/pdf", sizeBytes = 845_000, path = "/x", status = "ready", charCount = 18_400, pageCount = 12))
        app.db.documents().insert(DocumentEntity(name = "Client brief.docx", mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document", sizeBytes = 42_000, path = "/y", status = "ready", charCount = 6_100))

        val deck = Deck(title = "Photosynthesis Basics", audience = "Grade 9", theme = "midnight", slides = DeckFormat.parse(
            "# Slide 1: Photosynthesis Basics\n- How plants turn light into food\n# Slide 2: What is Photosynthesis?\n- Plants convert **light energy** into chemical energy\n- Happens in chloroplasts\n- Produces glucose and oxygen\nNotes: Define the process.\nVisual: Diagram of a chloroplast\n# Slide 3: Summary\n- Light becomes chemical energy"))
        app.db.creations().insert(CreationEntity(id = 1, kind = "presentation", title = deck.title, json = AppJson.encodeToString(Deck.serializer(), deck)))
        val chart = SavedChart("Revenue vs costs", "Month,Revenue,Costs\nJan,1200,800\nFeb,1350,820\nMar,,900\nApr,1500,880\nMay,1720,940\nJun,1640,910\n",
            ChartSpec(ChartType.COMPARISON, 0, listOf(1, 2), Aggregate.NONE, "Revenue vs costs (PKR k)"))
        app.db.creations().insert(CreationEntity(id = 2, kind = "chart", title = chart.title, json = AppJson.encodeToString(SavedChart.serializer(), chart)))
        cid
    }

    @Test fun captureScreens() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        WorkManagerTestInitHelper.initializeTestWorkManager(application, Configuration.Builder().build())
        val db = Room.inMemoryDatabaseBuilder(application, AppDatabase::class.java).allowMainThreadQueries().build()
        val app = AppContainer(application, PlainCipher, db)
        val cid = seed(app)
        val out = File("build/screenshots").apply { mkdirs() }

        val screens = listOf("01-onboarding", "02-chat", "03-tasks", "04-task-editor", "05-memory", "06-files", "07-create", "08-presentation", "09-chart", "09b-chart-view", "10-models", "11-settings")
        var current by mutableIntStateOf(0)
        compose.setContent {
            val nav = Nav(rememberNavController())
            FendaroTheme(ThemeMode.DARK, false) {
                CompositionLocalProvider(LocalApp provides app) {
                    when (screens[current]) {
                        "01-onboarding" -> OnboardingScreen(editMode = false, onDone = {})
                        "02-chat" -> ChatScreen(nav, cid, MutableStateFlow(null))
                        "03-tasks" -> TasksScreen(nav)
                        "04-task-editor" -> TaskEditorScreen(nav, 2, null)
                        "05-memory" -> MemoryScreen(nav)
                        "06-files" -> FilesScreen(nav)
                        "07-create" -> CreateScreen(nav)
                        "08-presentation" -> PresentationScreen(nav, 1)
                        "09-chart", "09b-chart-view" -> ChartScreen(nav, 2)
                        "10-models" -> ModelsScreen(nav)
                        "11-settings" -> SettingsScreen(nav)
                    }
                }
            }
        }
        val waitFor = mapOf(
            "02-chat" to "O(log n)", "03-tasks" to "Study", "04-task-editor" to "Ask me five maths questions", "05-memory" to "I study every evening",
            "06-files" to "NET-syllabus-2027.pdf", "07-create" to "Photosynthesis Basics", "08-presentation" to "Export PPTX",
            "09-chart" to "Revenue", "10-models" to "Qwen2.5 1.5B", "11-settings" to "Models",
        )
        screens.forEachIndexed { i, name ->
            current = i
            compose.waitForIdle()
            waitFor[name]?.let { text ->
                runCatching { compose.waitUntil(8_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() } }
            }
            if (name == "09b-chart-view") runCatching { compose.onNodeWithText("What the data shows", substring = true).performScrollTo() }
            Thread.sleep(300)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            // Software-draw the window (PixelCopy-based captureToImage isn't available on Robolectric).
            val view = compose.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(android.graphics.Canvas(bmp)) }
            File(out, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        db.close()
    }
}
