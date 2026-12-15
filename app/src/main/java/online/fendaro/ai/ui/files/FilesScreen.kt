package online.fendaro.ai.ui.files

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import online.fendaro.ai.core.Fmt
import online.fendaro.ai.data.db.DocChunkEntity
import online.fendaro.ai.data.db.DocumentEntity
import online.fendaro.ai.data.db.MessageEntity
import online.fendaro.ai.data.db.Roles
import online.fendaro.ai.files.DocxWriter
import online.fendaro.ai.files.PdfTextWriter
import online.fendaro.ai.chat.AttachmentRef
import online.fendaro.ai.ui.LocalApp
import online.fendaro.ai.ui.Nav
import online.fendaro.ai.ui.components.BackTopBar
import online.fendaro.ai.ui.components.ConfirmDialog
import online.fendaro.ai.ui.components.EmptyState
import online.fendaro.ai.ui.components.Pill
import online.fendaro.ai.ui.components.Share
import online.fendaro.ai.ui.components.TabTopBar
import online.fendaro.ai.ui.components.TextInputDialog
import java.io.ByteArrayOutputStream

@Composable
fun FilesScreen(nav: Nav) {
    val app = LocalApp.current
    val scope = rememberCoroutineScope()
    val docs by app.documents.documents.collectAsStateWithLifecycle(initialValue = emptyList())
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<DocChunkEntity>>(emptyList()) }
    var importing by remember { mutableStateOf(0) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> scope.launch { importing++; try { app.documents.import(u, null) } finally { importing-- } } }
    }
    LaunchedEffect(query) { hits = if (query.length >= 3) app.documents.search(query) else emptyList() }

    Scaffold(
        topBar = { TabTopBar("Files") },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { pick.launch(arrayOf("application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/*", "image/*", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) },
                icon = { Icon(Icons.Outlined.UploadFile, null) }, text = { Text("Upload") })
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                OutlinedTextField(query, { query = it }, placeholder = { Text("Search inside all documents") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
            }
            if (importing > 0) item { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(8.dp)); Text("Extracting text on-device…") } }
            if (query.length >= 3) {
                item { Text("${hits.size} matching passages", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                items(hits, key = { "h" + it.id }) { h ->
                    val doc = docs.firstOrNull { it.id == h.docId }
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().clickable { nav.to("doc/${h.docId}") }) {
                        Column(Modifier.padding(12.dp)) {
                            Text(doc?.name ?: "Document", style = MaterialTheme.typography.labelLarge)
                            Text(snippet(h.text, query), style = MaterialTheme.typography.bodySmall, maxLines = 4)
                        }
                    }
                }
            } else {
                if (docs.isEmpty() && importing == 0) item {
                    EmptyState(Icons.Outlined.Description, "No files yet", "Upload PDFs, Word files, text, CSV, Markdown or screenshots. Text is extracted on your phone — nothing is uploaded.", Modifier.padding(top = 40.dp))
                }
                items(docs, key = { it.id }) { d -> DocRow(d) { nav.to("doc/${d.id}") } }
            }
        }
    }
}

private fun snippet(text: String, q: String): String {
    val w = q.lowercase().split(' ').firstOrNull { it.length > 2 } ?: return text.take(200)
    val i = text.lowercase().indexOf(w)
    return if (i < 0) text.take(200) else "…" + text.substring(maxOf(0, i - 80), minOf(text.length, i + 160)).replace('\n', ' ') + "…"
}

fun docIcon(d: DocumentEntity) = when {
    d.mime == "application/pdf" -> Icons.Outlined.PictureAsPdf
    d.mime.startsWith("image/") -> Icons.Outlined.Image
    d.mime.contains("spreadsheet") || d.mime.contains("csv") -> Icons.Outlined.TableChart
    else -> Icons.Outlined.Description
}

@Composable
private fun DocRow(d: DocumentEntity, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(docIcon(d), null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                Text(
                    listOfNotNull(Fmt.bytes(d.sizeBytes), d.pageCount.takeIf { it > 0 }?.let { "$it pages" }, "${d.charCount} chars", Fmt.relative(d.createdAt)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            when (d.status) {
                "processing" -> CircularProgressIndicator(Modifier.padding(4.dp))
                "error" -> Pill("Error", color = MaterialTheme.colorScheme.errorContainer, textColor = MaterialTheme.colorScheme.onErrorContainer)
                else -> if (d.conversationId != null) Pill("In chat")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DocumentScreen(nav: Nav, id: Long) {
    val app = LocalApp.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val doc by app.documents.observe(id).collectAsStateWithLifecycle(initialValue = null)
    var text by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<String?>(null) }
    var pendingExport by remember { mutableStateOf<ByteArray?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val b = pendingExport; pendingExport = null
        if (uri != null && b != null) Share.toast(ctx, if (Share.write(ctx, uri, b)) "Exported" else "Couldn't export")
    }
    LaunchedEffect(doc?.status) { if (doc?.status == "ready") text = app.documents.fullText(id) }
    val d = doc ?: return

    /** Opens a new chat with this document attached and sends an instruction. */
    fun startChat(instruction: String, mode: String = "detailed") = scope.launch {
        val cid = app.chatEngine.newConversation(mode)
        app.documents.attach(id, cid)
        app.db.conversations().get(cid)?.let { app.db.conversations().update(it.copy(title = d.name.take(40))) }
        if (instruction.isNotBlank()) app.chatEngine.send(cid, instruction, listOf(AttachmentRef("document", d.name, d.mime, docId = d.id)))
        nav.chat(cid)
    }

    Scaffold(topBar = { BackTopBar(d.name, { nav.back() }) { IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, "Delete") } } }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp)) {
            Text(listOfNotNull(Fmt.bytes(d.sizeBytes), d.pageCount.takeIf { it > 0 }?.let { "$it pages" }, "${d.charCount} characters").joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            d.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (d.status == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.height(8.dp))
            if (d.status == "ready") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { startChat("Summarise this document in a short overview followed by the key sections.") }, label = { Text("Summarise") })
                    AssistChip(onClick = { startChat("List the key points of this document as concise bullets, with numbers and names kept exact.") }, label = { Text("Key points") })
                    AssistChip(onClick = { startChat("", "direct") }, label = { Text("Ask questions") })
                    AssistChip(onClick = { ask = "translate" }, label = { Text("Translate") })
                    AssistChip(onClick = { ask = "rewrite" }, label = { Text("Rewrite") })
                    AssistChip(onClick = { ask = "compare" }, label = { Text("Compare") })
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("PDF", "DOCX", "TXT", "MD").forEach { f ->
                        AssistChip(onClick = {
                            val base = d.name.substringBeforeLast('.')
                            pendingExport = when (f) {
                                "PDF" -> ByteArrayOutputStream().also { PdfTextWriter.write(base, text, it) }.toByteArray()
                                "DOCX" -> DocxWriter.write(base, text)
                                else -> text.toByteArray()
                            }
                            save.launch("$base.${f.lowercase()}")
                        }, label = { Text("Export $f") })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Extracted text", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp)) {
                SelectionContainer {
                    Text(text.ifBlank { if (d.status == "processing") "Extracting…" else "(no text)" }, Modifier.verticalScroll(rememberScrollState()).padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
    when (ask) {
        "translate" -> TextInputDialog("Translate to", "Urdu", "Language", onDismiss = { ask = null }) { lang -> startChat("Translate this entire document into $lang. Keep headings and lists. Do not summarise.") }
        "rewrite" -> TextInputDialog("Rewrite style", "clearer and more professional", "How should it be rewritten?", onDismiss = { ask = null }) { style -> startChat("Rewrite this document to be $style. Keep all facts and numbers unchanged.") }
        "compare" -> CompareDialog(id, onDismiss = { ask = null }) { other ->
            scope.launch {
                val cid = app.chatEngine.newConversation("detailed")
                app.documents.attach(id, cid); app.documents.attach(other.id, cid)
                app.chatEngine.send(cid, "Compare these two documents (\"${d.name}\" and \"${other.name}\"): what is the same, what differs, and anything that contradicts. Use a table where useful.",
                    listOf(AttachmentRef("document", d.name, d.mime, docId = d.id), AttachmentRef("document", other.name, other.mime, docId = other.id)))
                nav.chat(cid)
            }
        }
    }
    if (confirmDelete) ConfirmDialog("Delete file?", "\"${d.name}\" and its extracted text will be deleted from this phone.", "Delete", true, onDismiss = { confirmDelete = false }) {
        scope.launch { app.documents.delete(id); nav.back() }
    }
}

@Composable
private fun CompareDialog(exclude: Long, onDismiss: () -> Unit, onPick: (DocumentEntity) -> Unit) {
    val app = LocalApp.current
    val docs by app.documents.documents.collectAsStateWithLifecycle(initialValue = emptyList())
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Compare with…") },
        text = {
            Column {
                val others = docs.filter { it.id != exclude && it.status == "ready" }
                if (others.isEmpty()) Text("Upload another document first.")
                others.forEach { o -> Text(o.name, Modifier.fillMaxWidth().clickable { onPick(o); onDismiss() }.padding(vertical = 12.dp)) }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
