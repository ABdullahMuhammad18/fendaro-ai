package online.fendaro.ai.ui.create

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import online.fendaro.ai.charts.Aggregate
import online.fendaro.ai.charts.ChartBuilder
import online.fendaro.ai.charts.ChartRenderer
import online.fendaro.ai.charts.ChartSpec
import online.fendaro.ai.charts.ChartType
import online.fendaro.ai.charts.ColType
import online.fendaro.ai.charts.DataTable
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.data.db.CreationEntity
import online.fendaro.ai.files.XlsxReader
import online.fendaro.ai.files.XlsxWriter
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.MarkdownText
import online.fendaro.ai.ui.components.PickerField
import online.fendaro.ai.ui.components.SectionLabel
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.theme.MonoStyle
import java.io.ByteArrayOutputStream

@Serializable
data class SavedChart(val title: String, val csv: String, val spec: ChartSpec)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChartScreen(nav: Nav, id: Long) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current.density
    val dark = MaterialTheme.colorScheme.background.red < 0.5f
    var creationId by remember { mutableLongStateOf(id) }
    var input by remember { mutableStateOf("") }
    var table by remember { mutableStateOf<DataTable?>(null) }
    var spec by remember { mutableStateOf(ChartSpec()) }
    var notes by remember { mutableStateOf<List<String>>(emptyList()) }
    var aiText by remember { mutableStateOf<String?>(null) }
    var aiBusy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(id) {
        if (id > 0) app.db.creations().get(id)?.let { c ->
            runCatching { AppJson.decodeFromString(SavedChart.serializer(), c.json) }.getOrNull()?.let { s ->
                input = s.csv; table = DataTable.parse(s.csv, forceHeader = true); spec = s.spec
            }
        }
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val name = app.documents.displayName(uri).lowercase()
                    ctx.contentResolver.openInputStream(uri)!!.use { s ->
                        if (name.endsWith(".xlsx")) DataTable.fromRows(XlsxReader.read(s)) else DataTable.parse(s.readBytes().toString(Charsets.UTF_8))
                    }
                }
            }.onSuccess { t -> table = t; input = t.toCsv(); spec = defaultSpec(t); error = null }.onFailure { error = "Couldn't read that file: ${it.message}" }
        }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val b = pending; pending = null
        if (uri != null && b != null) Share.toast(ctx, if (Share.write(ctx, uri, b)) "Exported" else "Couldn't export")
    }

    val t = table
    val data = remember(t, spec) { t?.let { ChartBuilder.build(it, spec) } }
    val explanation = remember(data, spec) { data?.let { ChartBuilder.explain(it, spec) } }

    fun persist() = scope.launch {
        val tt = table ?: return@launch
        val title = spec.title.ifBlank { "Chart · ${tt.header.getOrNull(spec.yCols.firstOrNull() ?: 0) ?: "data"}" }
        val json = AppJson.encodeToString(SavedChart.serializer(), SavedChart(title, tt.toCsv(), spec))
        if (creationId > 0) app.db.creations().get(creationId)?.let { app.db.creations().update(it.copy(title = title, json = json, updatedAt = System.currentTimeMillis())) }
        else creationId = app.db.creations().insert(CreationEntity(kind = "chart", title = title, json = json))
        Share.toast(ctx, "Saved")
    }

    Scaffold(topBar = {
        BackTopBar("Chart & data", { nav.back() }) {
            if (creationId > 0) IconButton(onClick = { scope.launch { app.db.creations().delete(creationId); nav.back() } }) { Icon(Icons.Outlined.Delete, "Delete") }
        }
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(input, { input = it }, label = { Text("Paste data (CSV, tab or ; separated, with a header row)") },
                placeholder = { Text("Month,Revenue,Costs\nJan,1200,800\nFeb,1350,820") }, minLines = 4, maxLines = 10,
                textStyle = MonoStyle, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { val p = DataTable.parse(input); if (p.header.isEmpty()) error = "No data found" else { table = p; spec = defaultSpec(p); error = null } }, enabled = input.isNotBlank()) { Text("Analyse") }
                OutlinedButton(onClick = { importFile.launch(arrayOf("text/*", "text/csv", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) }) { Text("Import CSV / XLSX") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (t != null) {
                SectionLabel("Columns (${t.rows.size} rows)", Modifier.padding(0.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    t.columns.forEach { c ->
                        val extra = listOfNotNull(c.missing.takeIf { it > 0 }?.let { "$it missing" }, c.invalid.takeIf { it > 0 }?.let { "$it invalid" }).joinToString(", ")
                        Surface(color = if (c.missing + c.invalid > 0) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(10.dp)) {
                            Column(Modifier.padding(8.dp)) {
                                Text(c.name, style = MaterialTheme.typography.labelLarge)
                                Text(c.type.name.lowercase() + if (extra.isNotBlank()) " · $extra" else "", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                TablePreview(t)
                val issues = remember(t) { t.issues(50) }
                if (issues.isNotEmpty()) {
                    Text("${issues.size}${if (issues.size == 50) "+" else ""} data issues (never auto-filled):", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                    issues.take(6).forEach { Text("Row ${it.row + 2}, ${t.header[it.col]}: ${it.kind}${if (it.value.isNotBlank()) " (\"${it.value}\")" else ""}", style = MaterialTheme.typography.bodySmall) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip(onClick = { val (c, n) = t.cleaned(false); table = c; notes = n; input = c.toCsv() }, label = { Text("Remove empty rows") })
                    AssistChip(onClick = { val (c, n) = t.cleaned(true); table = c; notes = n; input = c.toCsv() }, label = { Text("Remove duplicates") })
                }
                notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }

                SectionLabel("Chart", Modifier.padding(0.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ChartType.entries.forEach { ct -> FilterChip(spec.type == ct, { spec = spec.copy(type = ct) }, label = { Text(ct.title) }) }
                }
                ColumnPicker("X axis / categories", t, spec.xCol) { spec = spec.copy(xCol = it, yCols = spec.yCols - it) }
                Text("Values", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    t.columns.filter { it.index != spec.xCol && it.type == ColType.NUMBER }.forEach { c ->
                        val on = c.index in spec.yCols
                        FilterChip(on, { spec = spec.copy(yCols = if (on) spec.yCols - c.index else spec.yCols + c.index) }, label = { Text(c.name) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Aggregate.entries.forEach { a -> FilterChip(spec.aggregate == a, { spec = spec.copy(aggregate = a) }, label = { Text(a.title) }) }
                }
                OutlinedTextField(spec.title, { spec = spec.copy(title = it) }, label = { Text("Chart title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (data != null) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                        Canvas(Modifier.fillMaxWidth().height(320.dp)) {
                            drawIntoCanvas { ChartRenderer.draw(it.nativeCanvas, size.width, size.height, data, spec, dark, density) }
                        }
                    }
                    explanation?.let {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
                            Column(Modifier.padding(12.dp)) {
                                Text("What the data shows (calculated, not generated)", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                                Text(it, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            aiBusy = true; aiText = ""
                            scope.launch {
                                val sample = t.toCsv().lines().take(60).joinToString("\n")
                                app.chatEngine.complete(
                                    "You explain charts accurately. Use only the numbers given. If something can't be concluded from the data, say so.",
                                    "Chart: ${spec.type.title} of ${spec.yCols.joinToString { t.header[it] }} by ${t.header[spec.xCol]} (${spec.aggregate.title}).\n\nComputed facts:\n$explanation\n\nData (CSV, possibly truncated):\n$sample\n\nExplain the main insights in 4-6 bullet points for a non-expert.",
                                    maxTokens = 600,
                                ) { aiText = it }.onFailure { aiText = "⚠️ " + it.message }
                                aiBusy = false
                            }
                        }, enabled = !aiBusy) { Text("Explain with AI") }
                        if (aiBusy) CircularProgressIndicator(Modifier.padding(4.dp))
                        Button(onClick = { persist() }) { Text("Save") }
                    }
                    aiText?.takeIf { it.isNotBlank() }?.let { MarkdownText(it) }
                    SectionLabel("Export", Modifier.padding(0.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val base = spec.title.ifBlank { "chart" }.replace(Regex("[^\\w\\- ]"), "").take(40)
                        AssistChip(onClick = { pending = ByteArrayOutputStream().also { ChartRenderer.toPng(data, spec, it) }.toByteArray(); saveFile.launch("$base.png") }, label = { Text("PNG") })
                        AssistChip(onClick = { pending = ByteArrayOutputStream().also { ChartRenderer.toPdf(data, spec, explanation ?: "", it) }.toByteArray(); saveFile.launch("$base.pdf") }, label = { Text("PDF") })
                        AssistChip(onClick = { pending = t.toCsv().toByteArray(); saveFile.launch("$base.csv") }, label = { Text("CSV") })
                        AssistChip(onClick = { pending = XlsxWriter.write(base.ifBlank { "Data" }, t.header, t.rows); saveFile.launch("$base.xlsx") }, label = { Text("XLSX") })
                    }
                }
            }
            Spacer(Modifier.height(40.dp))
        }
    }
}

private fun defaultSpec(t: DataTable): ChartSpec {
    val x = t.columns.firstOrNull { it.type == ColType.TEXT || it.type == ColType.DATE }?.index ?: 0
    val ys = t.columns.filter { it.type == ColType.NUMBER && it.index != x }.map { it.index }.take(3)
    val type = if (t.columns.getOrNull(x)?.type == ColType.DATE) ChartType.LINE else ChartType.BAR
    return ChartSpec(type = type, xCol = x, yCols = ys.ifEmpty { listOf((x + 1).coerceAtMost(t.header.lastIndex)) })
}

@Composable
private fun ColumnPicker(label: String, t: DataTable, selected: Int, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PickerField(label, t.header.getOrElse(selected) { "" }, Icons.Outlined.ArrowDropDown) { open = true }
        DropdownMenu(open, { open = false }) {
            t.header.forEachIndexed { i, h -> DropdownMenuItem(text = { Text(h) }, onClick = { onPick(i); open = false }) }
        }
    }
}

@Composable
private fun TablePreview(t: DataTable) {
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(10.dp)).padding(6.dp)) {
            Row { t.header.forEach { Text(it, Modifier.width(110.dp).padding(4.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1) } }
            t.rows.take(8).forEach { r ->
                Row {
                    r.forEach { v ->
                        Text(v.ifBlank { "∅" }, Modifier.width(110.dp).padding(4.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            color = if (DataTable.isMissing(v)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
            if (t.rows.size > 8) Text("… ${t.rows.size - 8} more rows", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(4.dp))
        }
    }
}
