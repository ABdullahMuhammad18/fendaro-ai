package online.fendaro.ai

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import online.fendaro.ai.data.prefs.AppSettings
import online.fendaro.ai.data.prefs.ThemeMode
import online.fendaro.ai.ui.AppRoot
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.theme.FendaroTheme

/** Content shared into the app from other apps ("Share → Fendaro AI"). */
data class IncomingShare(val text: String?, val uri: Uri?, val mime: String?)

class MainActivity : ComponentActivity() {
    val deepLink = MutableStateFlow<String?>(null)
    val share = MutableStateFlow<IncomingShare?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        handle(intent)
        val container = (application as FendaroApp).container
        setContent {
            val settings: AppSettings? by container.settings.flow.collectAsStateWithLifecycle(initialValue = null)
            val s = settings
            FendaroTheme(s?.theme ?: ThemeMode.SYSTEM, s?.dynamicColor ?: false) {
                CompositionLocalProvider(LocalApp provides container) {
                    if (s == null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    else AppRoot(s, deepLink, share)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.takeIf { it.scheme == "fendaro" }?.let { deepLink.value = it.toString() }
            Intent.ACTION_SEND -> {
                val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                share.value = IncomingShare(intent.getStringExtra(Intent.EXTRA_TEXT), stream, intent.type)
            }
        }
    }
}
