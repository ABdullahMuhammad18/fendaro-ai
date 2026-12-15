package online.fendaro.ai.ui.create

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.SectionLabel
import online.fendaro.ai.ui.components.TabTopBar

@Composable
fun CreateScreen(nav: Nav) {
    val app = LocalApp.current
    val decks by app.db.creations().observe("presentation").collectAsStateWithLifecycle(initialValue = emptyList())
    val charts by app.db.creations().observe("chart").collectAsStateWithLifecycle(initialValue = emptyList())
    val code by app.db.creations().observeCode().collectAsStateWithLifecycle(initialValue = emptyList())
    Scaffold(topBar = { TabTopBar("Create") }) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Tile(Icons.Outlined.Slideshow, "Presentation", "Topic or document → real PPTX & PDF slides with speaker notes") { nav.to("presentation/0") } }
            item { Tile(Icons.Outlined.BarChart, "Chart & data", "Paste data or import CSV/XLSX → validated charts, PNG/PDF/XLSX export") { nav.to("chart/0") } }
            item { Tile(Icons.Outlined.Code, "Code workspace", "Files, editing, sandboxed JavaScript runs, fix-with-AI") { nav.to("code/0") } }
            if (decks.isNotEmpty()) { item { SectionLabel("Presentations", Modifier.padding(0.dp)) }; items(decks, key = { "d" + it.id }) { c -> Recent(c.title, Fmt.relative(c.updatedAt)) { nav.to("presentation/${c.id}") } } }
            if (charts.isNotEmpty()) { item { SectionLabel("Charts", Modifier.padding(0.dp)) }; items(charts, key = { "c" + it.id }) { c -> Recent(c.title, Fmt.relative(c.updatedAt)) { nav.to("chart/${c.id}") } } }
            if (code.isNotEmpty()) { item { SectionLabel("Code files", Modifier.padding(0.dp)) }; items(code.take(8), key = { "f" + it.id }) { f -> Recent(f.name, f.project + " · " + Fmt.relative(f.updatedAt)) { nav.to("code/${f.id}") } } }
        }
    }
}

@Composable
private fun Tile(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(14.dp)) {
                Icon(icon, null, Modifier.padding(12.dp).size(26.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Recent(title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp)) {
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
