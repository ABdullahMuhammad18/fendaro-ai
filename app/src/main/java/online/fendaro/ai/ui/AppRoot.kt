package online.fendaro.ai.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.MutableStateFlow
import online.fendaro.ai.AppContainer
import online.fendaro.ai.IncomingShare
import online.fendaro.ai.data.prefs.AppSettings
import online.fendaro.ai.ui.chat.ChatScreen
import online.fendaro.ai.ui.create.ChartScreen
import online.fendaro.ai.ui.create.CodeScreen
import online.fendaro.ai.ui.create.CreateScreen
import online.fendaro.ai.ui.create.PresentationScreen
import online.fendaro.ai.ui.files.DocumentScreen
import online.fendaro.ai.ui.files.FilesScreen
import online.fendaro.ai.ui.memory.MemoryScreen
import online.fendaro.ai.ui.onboarding.OnboardingScreen
import online.fendaro.ai.ui.settings.AboutScreen
import online.fendaro.ai.ui.settings.ConnectionsScreen
import online.fendaro.ai.ui.settings.ModelsScreen
import online.fendaro.ai.ui.settings.ModesScreen
import online.fendaro.ai.ui.settings.PrivacyScreen
import online.fendaro.ai.ui.settings.RemindersSettingsScreen
import online.fendaro.ai.ui.settings.SettingsScreen
import online.fendaro.ai.ui.tasks.TaskEditorScreen
import online.fendaro.ai.ui.tasks.TasksScreen

val LocalApp = staticCompositionLocalOf<AppContainer> { error("AppContainer not provided") }

private data class Tab(val route: String, val label: String, val icon: ImageVector, val selected: ImageVector)

private val tabs = listOf(
    Tab("chats", "Chats", Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble),
    Tab("tasks", "Tasks", Icons.Outlined.TaskAlt, Icons.Filled.TaskAlt),
    Tab("files", "Files", Icons.Outlined.Folder, Icons.Filled.Folder),
    Tab("create", "Create", Icons.Outlined.AutoAwesome, Icons.Filled.AutoAwesome),
    Tab("memory", "Memory", Icons.Outlined.Psychology, Icons.Filled.Psychology),
)

/** Navigation helpers shared by all screens. */
class Nav(val controller: NavHostController) {
    fun back() { controller.popBackStack() }
    fun to(route: String) = controller.navigate(route) { launchSingleTop = true }
    fun tab(route: String) = controller.navigate(route) {
        popUpTo(controller.graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
    fun chat(id: Long) = controller.navigate("chats?conv=$id") {
        popUpTo(controller.graph.findStartDestination().id) { inclusive = true }
        launchSingleTop = true
    }
}

@Composable
fun AppRoot(settings: AppSettings, deepLink: MutableStateFlow<String?>, share: MutableStateFlow<IncomingShare?>) {
    val controller = rememberNavController()
    val nav = Nav(controller)
    val backStack by controller.currentBackStackEntryAsState()
    val route = backStack?.destination?.route.orEmpty()
    val showBar = settings.onboardingDone && tabs.any { route == it.route || route.startsWith(it.route + "?") }

    // Reminders need notifications (Android 13+): ask once, right after setup.
    val ctx = LocalContext.current
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    var askedNotif by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(settings.onboardingDone) {
        if (settings.onboardingDone && !askedNotif && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) { askedNotif = true; notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
    }

    val link by deepLink.collectAsState()
    LaunchedEffect(link, settings.onboardingDone) {
        val l = link ?: return@LaunchedEffect
        if (!settings.onboardingDone) return@LaunchedEffect
        val uri = Uri.parse(l)
        val id = uri.pathSegments.firstOrNull()?.toLongOrNull()
        when (uri.host) {
            "chat" -> id?.let { nav.chat(it) }
            "task" -> id?.let { nav.to("task/$it") }
            "settings" -> nav.to("settings/" + (uri.pathSegments.firstOrNull() ?: ""))
            "files" -> nav.tab("files")
        }
        deepLink.value = null
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (showBar) NavigationBar {
                tabs.forEach { t ->
                    val sel = route == t.route || route.startsWith(t.route + "?")
                    NavigationBarItem(
                        selected = sel,
                        onClick = { if (t.route == "chats") nav.tab("chats") else nav.tab(t.route) },
                        icon = { Icon(if (sel) t.selected else t.icon, t.label) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            NavHost(controller, startDestination = if (settings.onboardingDone) "chats?conv={conv}" else "onboarding") {
                composable("onboarding") { OnboardingScreen(editMode = false, onDone = { nav.chat(-1) }) }
                composable(
                    "chats?conv={conv}",
                    arguments = listOf(navArgument("conv") { type = NavType.LongType; defaultValue = -1L })
                ) { e -> ChatScreen(nav, e.arguments?.getLong("conv") ?: -1L, share) }
                composable("tasks") { TasksScreen(nav) }
                composable("files") { FilesScreen(nav) }
                composable("create") { CreateScreen(nav) }
                composable("memory") { MemoryScreen(nav) }
                composable(
                    "task/{id}?draft={draft}",
                    arguments = listOf(
                        navArgument("id") { type = NavType.LongType },
                        navArgument("draft") { type = NavType.StringType; nullable = true; defaultValue = null },
                    )
                ) { e -> TaskEditorScreen(nav, e.arguments?.getLong("id") ?: 0L, e.arguments?.getString("draft")) }
                composable("doc/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e -> DocumentScreen(nav, e.arguments!!.getLong("id")) }
                composable("presentation/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e -> PresentationScreen(nav, e.arguments!!.getLong("id")) }
                composable("chart/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e -> ChartScreen(nav, e.arguments!!.getLong("id")) }
                composable("code/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) { e -> CodeScreen(nav, e.arguments!!.getLong("id")) }
                composable("settings") { SettingsScreen(nav) }
                composable("settings/models") { ModelsScreen(nav) }
                composable("settings/connections") { ConnectionsScreen(nav) }
                composable("settings/modes") { ModesScreen(nav) }
                composable("settings/privacy") { PrivacyScreen(nav) }
                composable("settings/reminders") { RemindersSettingsScreen(nav) }
                composable("settings/about") { AboutScreen(nav) }
                composable("settings/profile") { OnboardingScreen(editMode = true, onDone = { nav.back() }) }
                composable("settings/") { SettingsScreen(nav) }
            }
        }
    }
}
