package online.fendaro.ai.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import online.fendaro.ai.data.db.AppDatabase
import online.fendaro.ai.data.db.DocChunkEntity
import online.fendaro.ai.data.db.DocumentEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** On-device OCR (ML Kit, bundled Latin model — no network). */
class OcrEngine {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun recognize(bitmap: Bitmap): String = suspendCancellableCoroutine { cont ->
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { cont.resume(it.text) }
            .addOnFailureListener { cont.resumeWithException(it) }
    }
}

object ImageUtil {
    /** Decodes and downsamples an image so OCR/vision never loads a 50 MP photo at full size. */
    fun decode(context: Context, uri: Uri, maxSide: Int = 2048): Bitmap? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        return cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }

    fun decodeFile(path: String, maxSide: Int = 2048): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        var sample = 1
        while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun jpeg(b: Bitmap, quality: Int = 85): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
}

data class Extracted(val text: String, val pages: Int, val usedOcr: Boolean)

class TextExtractor(private val context: Context, private val ocr: OcrEngine) {
    @Volatile private var pdfboxReady = false

    suspend fun extract(file: File, mime: String): Extracted = withContext(Dispatchers.IO) {
        val name = file.name.lowercase()
        when {
            mime == "application/pdf" || name.endsWith(".pdf") -> pdf(file)
            name.endsWith(".docx") || mime.contains("wordprocessingml") -> Extracted(file.inputStream().use { DocxReader.text(it) }, 0, false)
            mime.startsWith("image/") || name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".webp") -> {
                val bmp = ImageUtil.decodeFile(file.path) ?: error("Could not decode image")
                Extracted(ocr.recognize(bmp).also { bmp.recycle() }, 1, true)
            }
            name.endsWith(".xlsx") -> Extracted(file.inputStream().use { XlsxReader.read(it) }.joinToString("\n") { it.joinToString("\t") }, 0, false)
            else -> Extracted(readText(file), 0, false)
        }
    }

    private fun readText(f: File): String {
        val bytes = f.readBytes()
        return when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16BE)
            else -> String(bytes, Charsets.UTF_8)
        }
    }

    private suspend fun pdf(f: File): Extracted {
        if (!pdfboxReady) { PDFBoxResourceLoader.init(context.applicationContext); pdfboxReady = true }
        var pages = 0
        val text = try {
            PDDocument.load(f).use { doc ->
                pages = doc.numberOfPages
                PDFTextStripper().getText(doc)
            }
        } catch (e: Exception) { "" }
        // Scanned PDFs have (almost) no text layer: render pages and OCR them.
        if (text.trim().length < 40 * maxOf(1, minOf(pages, 3))) {
            val ocrText = StringBuilder()
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { r ->
                    pages = r.pageCount
                    for (i in 0 until minOf(r.pageCount, 30)) {
                        r.openPage(i).use { page ->
                            val scale = 2f
                            val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            ocrText.append("--- Page ${i + 1} ---\n").append(ocr.recognize(bmp)).append("\n\n")
                            bmp.recycle()
                        }
                    }
                }
            }
            return Extracted(ocrText.toString().trim(), pages, true)
        }
        return Extracted(text, pages, false)
    }

    /** Renders one PDF page to a bitmap (for "PDF image analysis" with a vision model or OCR). */
    fun renderPdfPage(f: File, index: Int, maxSide: Int = 1600): Bitmap? =
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (index !in 0 until r.pageCount) return null
                r.openPage(index).use { page ->
                    val scale = maxSide.toFloat() / maxOf(page.width, page.height)
                    val bmp = Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
}

/** Splits text into ~1,200-character chunks on paragraph/sentence boundaries with overlap. */
object Chunker {
    fun chunk(text: String, size: Int = 1200, overlap: Int = 150): List<String> {
        val clean = text.replace("\r\n", "\n").replace(Regex("[ \t]+\n"), "\n").replace(Regex("\n{3,}"), "\n\n").trim()
        if (clean.length <= size) return if (clean.isBlank()) emptyList() else listOf(clean)
        val out = mutableListOf<String>()
        var start = 0
        while (start < clean.length) {
            var end = minOf(clean.length, start + size)
            if (end < clean.length) {
                val window = clean.substring(start, end)
                val cut = listOf(window.lastIndexOf("\n\n"), window.lastIndexOf(". "), window.lastIndexOf('\n'), window.lastIndexOf(' '))
                    .firstOrNull { it > size / 2 } ?: -1
                if (cut > 0) end = start + cut + 1
            }
            out += clean.substring(start, end).trim()
            if (end >= clean.length) break
            start = maxOf(end - overlap, start + 1)
        }
        return out.filter { it.isNotBlank() }
    }
}

class DocumentRepository(
    private val context: Context,
    private val db: AppDatabase,
    private val extractor: TextExtractor,
) {
    private val dir = File(context.filesDir, "documents").apply { mkdirs() }
    private val dao get() = db.documents()

    val documents: Flow<List<DocumentEntity>> = dao.observe()
    fun forConversation(cid: Long) = dao.observeForConversation(cid)
    suspend fun forConversationOnce(cid: Long) = dao.forConversation(cid)
    fun observe(id: Long) = dao.observeOne(id)
    suspend fun get(id: Long) = dao.get(id)

    fun displayName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: "file"
        }
        return uri.lastPathSegment ?: "file"
    }

    /** Copies the picked file into app storage, extracts text locally and indexes it. Nothing is uploaded. */
    suspend fun import(uri: Uri, conversationId: Long?): Long = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        val mime = context.contentResolver.getType(uri) ?: guessMime(name)
        val id = dao.insert(DocumentEntity(name = name, mime = mime, sizeBytes = 0, path = "", conversationId = conversationId))
        val dest = File(dir, "$id-" + name.replace(Regex("[^\\w.\\- ]"), "_"))
        try {
            context.contentResolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
            dao.update(dao.get(id)!!.copy(path = dest.path, sizeBytes = dest.length()))
            val ex = extractor.extract(dest, mime)
            val chunks = Chunker.chunk(ex.text)
            dao.insertChunks(chunks.mapIndexed { i, t -> DocChunkEntity(docId = id, idx = i, text = t) })
            dao.update(dao.get(id)!!.copy(status = "ready", charCount = ex.text.length, pageCount = ex.pages,
                error = if (ex.text.isBlank()) "No text found in this file" else if (ex.usedOcr) "Text recognised with on-device OCR" else null))
        } catch (e: Exception) {
            dao.update(dao.get(id)!!.copy(status = "error", error = e.message ?: e.javaClass.simpleName, path = dest.path))
        }
        id
    }

    suspend fun fullText(id: Long): String = dao.chunks(id).let { chunks ->
        if (chunks.isEmpty()) "" else mergeChunks(chunks.map { it.text })
    }

    private fun mergeChunks(chunks: List<String>): String {
        val sb = StringBuilder(chunks.first())
        for (c in chunks.drop(1)) {
            // remove the overlap (up to 150 chars) repeated at the start of each chunk
            val tail = sb.takeLast(200).toString()
            var cut = 0
            for (len in minOf(160, c.length) downTo 20) if (tail.endsWith(c.substring(0, len))) { cut = len; break }
            sb.append(if (cut > 0) c.substring(cut) else "\n$c")
        }
        return sb.toString()
    }

    suspend fun attach(id: Long, conversationId: Long) {
        dao.get(id)?.let { dao.update(it.copy(conversationId = conversationId)) }
    }

    suspend fun delete(id: Long) {
        dao.get(id)?.let { File(it.path).delete() }
        dao.delete(id)
    }

    suspend fun deleteAll() {
        dao.all().forEach { delete(it.id) }
    }

    /** Full-text search across all documents (or a subset). */
    suspend fun search(query: String, docIds: List<Long>? = null, limit: Int = 30): List<DocChunkEntity> {
        val words = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 2 }.distinct().take(12)
        if (words.isEmpty()) return emptyList()
        val fts = words.joinToString(" OR ") { "$it*" }
        val hits = try {
            if (docIds == null) dao.searchAll(fts, 200) else dao.searchIn(fts, docIds, 200)
        } catch (e: Exception) { emptyList() }
        return hits.sortedByDescending { c -> val l = c.text.lowercase(); words.sumOf { w -> Regex(Regex.escape(w)).findAll(l).count() } }.take(limit)
    }

    /**
     * Context for a chat about attached documents: the whole text when it fits, otherwise
     * the most relevant chunks for the question (plus each document's opening).
     */
    suspend fun contextFor(conversationId: Long, question: String, budgetChars: Int): String? {
        val docs = dao.forConversation(conversationId).filter { it.status == "ready" }
        if (docs.isEmpty()) return null
        val sb = StringBuilder()
        val perDoc = budgetChars / docs.size
        for (d in docs) {
            val full = fullText(d.id)
            sb.append("=== Document: ${d.name} ===\n")
            if (full.length <= perDoc) sb.append(full) else {
                val chunks = dao.chunks(d.id)
                val relevant = search(question, listOf(d.id), 12).map { it.idx }.toMutableList()
                val picked = (listOf(0) + relevant).distinct().sorted()
                var used = 0
                for (i in picked) {
                    val c = chunks.getOrNull(i)?.text ?: continue
                    if (used + c.length > perDoc) break
                    sb.append("[part ${i + 1}/${chunks.size}]\n").append(c).append("\n…\n")
                    used += c.length
                }
                sb.append("(Only the most relevant parts of this ${full.length}-character document are included.)\n")
            }
            sb.append("\n")
        }
        return sb.toString()
    }

    companion object {
        fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "csv" -> "text/csv"
            "md", "markdown" -> "text/markdown"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            else -> "text/plain"
        }
    }
}

/** Writes text/Markdown to PDF (A4) with headings, bullets and code blocks. */
object PdfTextWriter {
    fun write(title: String, markdown: String, out: OutputStream) {
        val doc = PdfDocument()
        val pageW = 595; val pageH = 842; val margin = 50f
        val width = pageW - 2 * margin
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = 0f
        fun newPage() {
            page?.let { doc.finishPage(it) }
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
            canvas = page!!.canvas
            y = margin
            val foot = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = 0xFF888888.toInt() }
            canvas!!.drawText("$title — page $pageNo", margin, pageH - 25f, foot)
        }
        fun paint(size: Float, bold: Boolean = false, mono: Boolean = false, col: Int = 0xFF111111.toInt()) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size; color = col
            typeface = when { mono -> Typeface.MONOSPACE; bold -> Typeface.DEFAULT_BOLD; else -> Typeface.DEFAULT }
        }
        fun lines(text: String, p: Paint, indent: Float, gapAfter: Float) {
            var rest = text
            if (rest.isEmpty()) { y += p.textSize * 0.6f; return }
            while (rest.isNotEmpty()) {
                if (y + p.textSize > pageH - margin) newPage()
                var n = p.breakText(rest, true, width - indent, null).coerceAtLeast(1)
                if (n < rest.length) {
                    val sp = rest.lastIndexOf(' ', n)
                    if (sp > n / 2) n = sp + 1
                }
                y += p.textSize * 1.25f
                canvas!!.drawText(rest, 0, n, margin + indent, y, p)
                rest = rest.substring(n)
            }
            y += gapAfter
        }
        newPage()
        if (title.isNotBlank()) lines(title, paint(20f, bold = true, col = 0xFF3B2FB5.toInt()), 0f, 10f)
        var inCode = false
        for (raw in markdown.lines()) {
            val l = raw.trimEnd()
            if (l.trimStart().startsWith("```")) { inCode = !inCode; y += 4f; continue }
            val plain = l.replace("**", "").replace(Regex("(?<![\\w*])\\*(?!\\s)(.+?)\\*"), "$1").replace("`", "")
            when {
                inCode -> lines(l, paint(9f, mono = true, col = 0xFF333333.toInt()), 12f, 0f)
                l.startsWith("### ") -> lines(plain.drop(4), paint(13f, bold = true), 0f, 4f)
                l.startsWith("## ") -> lines(plain.drop(3), paint(15f, bold = true), 0f, 5f)
                l.startsWith("# ") -> lines(plain.drop(2), paint(17f, bold = true), 0f, 6f)
                Regex("^\\s*[-*•]\\s+").containsMatchIn(l) -> lines("•  " + plain.replaceFirst(Regex("^\\s*[-*•]\\s+"), ""), paint(10.5f), 12f, 2f)
                else -> lines(plain, paint(10.5f), 0f, 3f)
            }
        }
        page?.let { doc.finishPage(it) }
        doc.writeTo(out)
        doc.close()
    }
}
