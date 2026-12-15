package online.fendaro.ai.ui.create

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import online.fendaro.ai.core.AppJson
import online.fendaro.ai.create.Deck
import online.fendaro.ai.create.DeckFormat
import online.fendaro.ai.create.DeckTemplate
import online.fendaro.ai.create.DeckThemes
import online.fendaro.ai.create.PptxWriter
import online.fendaro.ai.create.Slide
import online.fendaro.ai.create.SlideKind
import online.fendaro.ai.create.SlideRenderer
import online.fendaro.ai.data.db.CreationEntity
import online.fendaro.ai.data.db.DocumentEntity
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.Mime
import online.fendaro.ai.ui.components.PickerField
import online.fendaro.ai.ui.components.Share
import java.io.ByteArrayOutputStream

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PresentationScreen(nav: Nav, id: Long) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var creationId by remember { mutableLongStateOf(id) }
    var deck by remember { mutableStateOf<Deck?>(null) }
    var topic by remember { mutableStateOf("") }
    var form by remember { mutableStateOf(Deck(title = "", audience = "", template = "education", theme = "forest")) }
    var count by remember { mutableStateOf(8) }
    var sourceDoc by remember { mutableStateOf<DocumentEntity?>(null) }
    var raw by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<ByteArray?>(null) }
    val docs by app.documents.documents.collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(id) {
        if (id > 0) app.db.creations().get(id)?.let { c -> deck = runCatching { AppJson.decodeFromString(Deck.serializer(), c.json) }.getOrNull() }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val b = pending; pending = null
        if (uri != null && b != null) Share.toast(ctx, if (Share.write(ctx, uri, b)) "Exported" else "Couldn't export")
    }

    fun persist(d: Deck) = scope.launch {
        val json = AppJson.encodeToString(Deck.serializer(), d)
        if (creationId > 0) app.db.creations().get(creationId)?.let { app.db.creations().update(it.copy(title = d.title, json = json, updatedAt = System.currentTimeMillis())) }
        else creationId = app.db.creations().insert(CreationEntity(kind = "presentation", title = d.title, json = json))
    }

    fun generate() {
        error = null; raw = ""
        generating = scope.launch {
            val s = app.settings.current()
            val source = sourceDoc?.let { app.documents.fullText(it.id).take((s.contextLength * 2.2).toInt().coerceAtLeast(3000)) }
            val f = form.copy(title = form.title.ifBlank { topic.take(60) })
            val prompt = DeckFormat.prompt(topic, source, f, count)
            val result = app.chatEngine.complete(
                "You write clear, accurate slide decks. Follow the requested output format exactly.", prompt,
                maxTokens = (count * 170).coerceIn(900, 4000)
            ) { raw = it }
            result.onSuccess { text ->
                val slides = DeckFormat.parse(text)
                if (slides.isEmpty()) error = "The model's reply couldn't be turned into slides. Try again, use fewer slides, or a larger model."
                else {
                    val d = f.copy(title = f.title.ifBlank { slides.first().title }, slides = slides)
                    deck = d; persist(d)
                }
            }.onFailure { error = it.message }
            generating = null
        }
    }

    val d = deck
    Scaffold(topBar = {
        BackTopBar(d?.title?.ifBlank { "Presentation" } ?: "New presentation", { nav.back() }) {
            if (d != null) {
                IconButton(onClick = { Share.bytes(ctx, PptxWriter.write(d), safe(d.title) + ".pptx", Mime.PPTX) }) { Icon(Icons.Outlined.Share, "Share PPTX") }
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") }
            }
        }
    }) { pad ->
        if (d == null) {
            Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(topic, { topic = it }, label = { Text("Topic or brief") }, placeholder = { Text("e.g. Photosynthesis for grade 9") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                DocPicker(docs.filter { it.status == "ready" }, sourceDoc) { sourceDoc = it }
                OutlinedTextField(form.title, { form = form.copy(title = it) }, label = { Text("Title (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(form.audience, { form = form.copy(audience = it) }, label = { Text("Audience") }, placeholder = { Text("e.g. classmates, investors, clients") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(form.language, { form = form.copy(language = it) }, label = { Text("Language") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(form.tone, { form = form.copy(tone = it) }, label = { Text("Tone") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("Slides: $count", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(5, 6, 8, 10, 12, 15).forEach { n -> FilterChip(count == n, { count = n }, label = { Text("$n") }) } }
                Text("Template", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeckTemplate.entries.forEach { t -> FilterChip(form.template == t.id, { form = form.copy(template = t.id, theme = t.theme) }, label = { Text(t.title) }) }
                }
                Text("Design", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DeckThemes.all.forEach { t -> FilterChip(form.theme == t.id, { form = form.copy(theme = t.id) }, label = { Text(t.name) }) }
                }
                if (generating != null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Writing slides… ${DeckFormat.parse(raw).size}/$count", style = MaterialTheme.typography.bodySmall)
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(12.dp)) {
                        Text(raw.takeLast(1200), Modifier.padding(10.dp).heightIn(max = 220.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = { generating?.cancel(); generating = null }) { Text("Stop") }
                } else {
                    Button(onClick = { generate() }, enabled = topic.isNotBlank() || sourceDoc != null, modifier = Modifier.fillMaxWidth()) { Text("Generate slides") }
                    TextButton(onClick = {
                        val t = form.title.ifBlank { topic.ifBlank { "Untitled" } }
                        val blank = form.copy(title = t, slides = listOf(Slide(t, listOf(form.audience.ifBlank { "Subtitle" }), kind = SlideKind.TITLE), Slide("Slide title", listOf("First point", "Second point"))))
                        deck = blank; persist(blank)
                    }) { Text("Start with blank slides instead") }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        } else {
            DeckEditor(d, Modifier.padding(pad),
                onChange = { nd -> deck = nd; persist(nd) },
                onExportPptx = { pending = PptxWriter.write(d); saveFile.launch(safe(d.title) + ".pptx") },
                onExportPdf = { pending = ByteArrayOutputStream().also { SlideRenderer.toPdf(d, it) }.toByteArray(); saveFile.launch(safe(d.title) + ".pdf") },
                onRegenerate = { deck = null })
        }
    }
    if (confirmDelete) ConfirmDialog("Delete presentation?", "This removes it from the app. Exported files are not affected.", "Delete", true, onDismiss = { confirmDelete = false }) {
        scope.launch { if (creationId > 0) app.db.creations().delete(creationId); nav.back() }
    }
}

private fun safe(s: String) = s.replace(Regex("[^\\w\\- ]"), "").trim().take(50).ifBlank { "presentation" }

@Composable
private fun DocPicker(docs: List<DocumentEntity>, selected: DocumentEntity?, onPick: (DocumentEntity?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        PickerField("Source document (optional)", selected?.name ?: "None — use the topic", Icons.Outlined.Add, onClear = selected?.let { { onPick(null) } }) { open = true }
        DropdownMenu(open, { open = false }) {
            if (docs.isEmpty()) DropdownMenuItem(text = { Text("Upload documents in the Files tab first") }, onClick = { open = false })
            docs.forEach { d -> DropdownMenuItem(text = { Text(d.name) }, onClick = { onPick(d); open = false }) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeckEditor(d: Deck, modifier: Modifier, onChange: (Deck) -> Unit, onExportPptx: () -> Unit, onExportPdf: () -> Unit, onRegenerate: () -> Unit) {
    LazyColumn(modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onExportPptx, modifier = Modifier.weight(1f)) { Text("Export PPTX") }
                OutlinedButton(onClick = onExportPdf, modifier = Modifier.weight(1f)) { Text("Export PDF") }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeckThemes.all.forEach { t -> FilterChip(d.theme == t.id, { onChange(d.copy(theme = t.id)) }, label = { Text(t.name) }) }
            }
            TextButton(onClick = onRegenerate) { Text("Generate again with different settings") }
        }
        itemsIndexed(d.slides) { i, s ->
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Canvas(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        drawIntoCanvas { SlideRenderer.draw(it.nativeCanvas, size.width, size.height, d, s, i + 1, d.slides.size) }
                    }
                    Row {
                        Text("Slide ${i + 1}", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f).padding(top = 12.dp))
                        IconButton(onClick = { if (i > 0) onChange(d.copy(slides = d.slides.toMutableList().apply { add(i - 1, removeAt(i)) })) }, enabled = i > 0) { Icon(Icons.Outlined.ArrowUpward, "Move up") }
                        IconButton(onClick = { if (i < d.slides.lastIndex) onChange(d.copy(slides = d.slides.toMutableList().apply { add(i + 1, removeAt(i)) })) }, enabled = i < d.slides.lastIndex) { Icon(Icons.Outlined.ArrowDownward, "Move down") }
                        IconButton(onClick = { onChange(d.copy(slides = d.slides.filterIndexed { j, _ -> j != i })) }, enabled = d.slides.size > 1) { Icon(Icons.Outlined.Delete, "Delete slide") }
                    }
                    fun upd(ns: Slide) = onChange(d.copy(slides = d.slides.toMutableList().also { it[i] = ns }, title = if (i == 0) ns.title else d.title))
                    OutlinedTextField(s.title, { upd(s.copy(title = it)) }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(s.bullets.joinToString("\n"), { upd(s.copy(bullets = it.split('\n'))) }, label = { Text(if (s.kind == SlideKind.TITLE) "Subtitle" else "Bullets (one per line)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(s.notes, { upd(s.copy(notes = it)) }, label = { Text("Speaker notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    if (s.kind == SlideKind.BULLETS) OutlinedTextField(s.visual, { upd(s.copy(visual = it)) }, label = { Text("Suggested visual") }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
        item {
            OutlinedButton(onClick = { onChange(d.copy(slides = d.slides + Slide("New slide", listOf("Point")))) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, null); Text("Add slide")
            }
        }
    }
}
