package online.fendaro.ai.files

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Pure-JVM Office Open XML helpers (no Android, no Apache POI) — unit-tested on the JVM. */
object Xml {
    fun esc(s: String): String = buildString(s.length + 16) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> if (ch.code < 0x20 && ch != '\n' && ch != '\t' && ch != '\r') append(' ') else append(ch)
        }
    }

    fun unesc(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().toChar().toString() }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { it.groupValues[1].toInt(16).toChar().toString() }
        .replace("&amp;", "&")
}

object Zip {
    fun read(input: InputStream): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (!e.isDirectory) out[e.name] = zis.readBytes()
            }
        }
        return out
    }

    fun write(entries: List<Pair<String, ByteArray>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, data) in entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}

/** Extracts plain text from a .docx (paragraphs, tabs, line breaks, tables). */
object DocxReader {
    private val reBody = Regex("<w:body>(.*)</w:body>", RegexOption.DOT_MATCHES_ALL)
    private val reToken = Regex("<w:p[ >]|</w:p>|<w:t(?: [^>]*)?>(.*?)</w:t>|<w:tab/>|<w:br[^>]*/>|</w:tc>|</w:tr>", RegexOption.DOT_MATCHES_ALL)

    fun text(docx: InputStream): String {
        val files = Zip.read(docx)
        val xml = files["word/document.xml"]?.toString(Charsets.UTF_8) ?: error("Not a Word document (word/document.xml missing)")
        val body = reBody.find(xml)?.groupValues?.get(1) ?: xml
        val sb = StringBuilder()
        for (m in reToken.findAll(body)) {
            val v = m.value
            when {
                v.startsWith("<w:t") -> sb.append(Xml.unesc(m.groupValues[1]))
                v == "<w:tab/>" -> sb.append('\t')
                v.startsWith("<w:br") -> sb.append('\n')
                v == "</w:p>" -> sb.append('\n')
                v == "</w:tc>" -> sb.append(" | ")
                v == "</w:tr>" -> sb.append('\n')
            }
        }
        return sb.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }
}

/**
 * Writes a .docx from lightweight Markdown: headings (#, ##, ###), bullet and numbered
 * lists, **bold**, *italic*, `code`, fenced code blocks and plain paragraphs.
 */
object DocxWriter {
    fun write(title: String, markdown: String): ByteArray {
        val body = StringBuilder()
        if (title.isNotBlank()) body.append(para(title, "Title"))
        var inCode = false
        for (raw in markdown.lines()) {
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) { inCode = !inCode; continue }
            when {
                inCode -> body.append(codeLine(line))
                line.isBlank() -> body.append("<w:p/>")
                line.startsWith("### ") -> body.append(para(line.drop(4), "Heading3"))
                line.startsWith("## ") -> body.append(para(line.drop(3), "Heading2"))
                line.startsWith("# ") -> body.append(para(line.drop(2), "Heading1"))
                Regex("^\\s*[-*•]\\s+").containsMatchIn(line) -> body.append(para("•\t" + line.replaceFirst(Regex("^\\s*[-*•]\\s+"), ""), "ListParagraph"))
                Regex("^\\s*\\d+[.)]\\s+").containsMatchIn(line) -> body.append(para(line.trim(), "ListParagraph"))
                line.startsWith("> ") -> body.append(para(line.drop(2), "Quote"))
                else -> body.append(para(line, null))
            }
        }
        val document = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="709" w:footer="709" w:gutter="0"/></w:sectPr></w:body></w:document>"""
        return Zip.write(
            listOf(
                "[Content_Types].xml" to CONTENT_TYPES.toByteArray(),
                "_rels/.rels" to RELS.toByteArray(),
                "word/_rels/document.xml.rels" to DOC_RELS.toByteArray(),
                "word/styles.xml" to STYLES.toByteArray(),
                "word/document.xml" to document.toByteArray(),
            )
        )
    }

    private fun codeLine(text: String) =
        "<w:p><w:pPr><w:pStyle w:val=\"Code\"/></w:pPr><w:r><w:t xml:space=\"preserve\">${Xml.esc(text)}</w:t></w:r></w:p>"

    private fun para(text: String, style: String?): String {
        val sb = StringBuilder("<w:p>")
        if (style != null) sb.append("<w:pPr><w:pStyle w:val=\"$style\"/></w:pPr>")
        for ((t, b, i, code) in inlineRuns(text)) {
            sb.append("<w:r>")
            if (b || i || code) {
                sb.append("<w:rPr>")
                if (code) sb.append("<w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/>")
                if (b) sb.append("<w:b/>")
                if (i) sb.append("<w:i/>")
                sb.append("</w:rPr>")
            }
            val parts = t.split('\t')
            parts.forEachIndexed { idx, p ->
                if (idx > 0) sb.append("<w:tab/>")
                sb.append("<w:t xml:space=\"preserve\">").append(Xml.esc(p)).append("</w:t>")
            }
            sb.append("</w:r>")
        }
        return sb.append("</w:p>").toString()
    }

    data class Run(val text: String, val bold: Boolean, val italic: Boolean, val code: Boolean)

    /** Splits **bold**, *italic* / _italic_ and `code` spans. */
    fun inlineRuns(s: String): List<Run> {
        val out = mutableListOf<Run>()
        val re = Regex("\\*\\*(.+?)\\*\\*|`([^`]+)`|\\*(?!\\s)(.+?)\\*|(?<![\\w])_(?!\\s)(.+?)_(?![\\w])")
        var last = 0
        for (m in re.findAll(s)) {
            if (m.range.first > last) out += Run(s.substring(last, m.range.first), false, false, false)
            when {
                m.groupValues[1].isNotEmpty() -> out += Run(m.groupValues[1], true, false, false)
                m.groupValues[2].isNotEmpty() -> out += Run(m.groupValues[2], false, false, true)
                m.groupValues[3].isNotEmpty() -> out += Run(m.groupValues[3], false, true, false)
                else -> out += Run(m.groupValues[4], false, true, false)
            }
            last = m.range.last + 1
        }
        if (last < s.length) out += Run(s.substring(last), false, false, false)
        return out.ifEmpty { listOf(Run("", false, false, false)) }
    }

    private const val CONTENT_TYPES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/><Override PartName="/word/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/></Types>"""

    private const val RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""

    private const val DOC_RELS = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>"""

    private const val STYLES = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:styles xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii="Calibri" w:hAnsi="Calibri" w:cs="Calibri"/><w:sz w:val="22"/></w:rPr></w:rPrDefault><w:pPrDefault><w:pPr><w:spacing w:after="120" w:line="276" w:lineRule="auto"/></w:pPr></w:pPrDefault></w:docDefaults><w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style><w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:after="240"/></w:pPr><w:rPr><w:b/><w:sz w:val="48"/><w:color w:val="3B2FB5"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="240" w:after="120"/><w:outlineLvl w:val="0"/></w:pPr><w:rPr><w:b/><w:sz w:val="34"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading2"><w:name w:val="heading 2"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:spacing w:before="200" w:after="100"/><w:outlineLvl w:val="1"/></w:pPr><w:rPr><w:b/><w:sz w:val="28"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Heading3"><w:name w:val="heading 3"/><w:basedOn w:val="Normal"/><w:pPr><w:keepNext/><w:outlineLvl w:val="2"/></w:pPr><w:rPr><w:b/><w:sz w:val="24"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="ListParagraph"><w:name w:val="List Paragraph"/><w:basedOn w:val="Normal"/><w:pPr><w:ind w:left="567" w:hanging="283"/></w:pPr></w:style><w:style w:type="paragraph" w:styleId="Quote"><w:name w:val="Quote"/><w:basedOn w:val="Normal"/><w:pPr><w:ind w:left="567"/></w:pPr><w:rPr><w:i/><w:color w:val="555555"/></w:rPr></w:style><w:style w:type="paragraph" w:styleId="Code"><w:name w:val="Code"/><w:basedOn w:val="Normal"/><w:pPr><w:spacing w:after="0" w:line="240" w:lineRule="auto"/><w:shd w:val="clear" w:color="auto" w:fill="F2F2F2"/></w:pPr><w:rPr><w:rFonts w:ascii="Consolas" w:hAnsi="Consolas"/><w:sz w:val="19"/></w:rPr></w:style></w:styles>"""
}

/** Reads the first worksheet of an .xlsx into rows of strings. */
object XlsxReader {
    private val reSi = Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
    private val reT = Regex("<t(?: [^>]*)?>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
    private val reRow = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
    private val reCell = Regex("<c ([^>]*?)(?:/>|>(.*?)</c>)", RegexOption.DOT_MATCHES_ALL)
    private val reRef = Regex("r=\"([A-Z]+)(\\d+)\"")
    private val reType = Regex("t=\"(\\w+)\"")
    private val reV = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)

    fun read(input: InputStream): List<List<String>> {
        val files = Zip.read(input)
        val shared = files["xl/sharedStrings.xml"]?.toString(Charsets.UTF_8)?.let { xml ->
            reSi.findAll(xml).map { si -> reT.findAll(si.groupValues[1]).joinToString("") { Xml.unesc(it.groupValues[1]) } }.toList()
        } ?: emptyList()
        val sheetName = files.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }.minByOrNull { it.length * 1000 + it.hashCode() % 1000 }
            ?: error("No worksheet found in this .xlsx")
        val xml = files["xl/worksheets/sheet1.xml"]?.toString(Charsets.UTF_8) ?: files[sheetName]!!.toString(Charsets.UTF_8)
        val rows = mutableListOf<List<String>>()
        for (r in reRow.findAll(xml)) {
            val cells = sortedMapOf<Int, String>()
            for (c in reCell.findAll(r.groupValues[1])) {
                val attrs = c.groupValues[1]
                val inner = c.groupValues[2]
                val col = reRef.find(attrs)?.groupValues?.get(1)?.let { colIndex(it) } ?: cells.size
                val type = reType.find(attrs)?.groupValues?.get(1)
                val v = reV.find(inner)?.groupValues?.get(1)?.let { Xml.unesc(it) }
                val value = when (type) {
                    "s" -> v?.toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                    "inlineStr" -> reT.findAll(inner).joinToString("") { Xml.unesc(it.groupValues[1]) }
                    "b" -> if (v == "1") "TRUE" else "FALSE"
                    else -> v ?: ""
                }
                cells[col] = value
            }
            if (cells.isEmpty()) { rows += emptyList<String>(); continue }
            val max = cells.lastKey()
            rows += (0..max).map { cells[it] ?: "" }
        }
        // Excel omits empty trailing cells: pad every row to the table width.
        val width = rows.maxOfOrNull { it.size } ?: 0
        return rows.map { r -> if (r.size < width) r + List(width - r.size) { "" } else r }
    }

    fun colIndex(letters: String): Int = letters.fold(0) { acc, ch -> acc * 26 + (ch - 'A' + 1) } - 1
    fun colName(index: Int): String {
        var i = index + 1
        val sb = StringBuilder()
        while (i > 0) { val r = (i - 1) % 26; sb.insert(0, ('A' + r)); i = (i - 1) / 26 }
        return sb.toString()
    }
}

/** Writes a single-sheet .xlsx; numeric strings become real numbers. */
object XlsxWriter {
    fun write(sheetName: String, header: List<String>, rows: List<List<String>>): ByteArray {
        val sb = StringBuilder()
        val all = listOf(header) + rows
        all.forEachIndexed { ri, row ->
            sb.append("<row r=\"${ri + 1}\">")
            row.forEachIndexed { ci, v ->
                val ref = XlsxReader.colName(ci) + (ri + 1)
                val num = if (ri > 0) v.trim().toDoubleOrNull() else null
                if (num != null && num.isFinite()) sb.append("<c r=\"$ref\"><v>${v.trim()}</v></c>")
                else if (v.isNotEmpty()) sb.append("<c r=\"$ref\" t=\"inlineStr\"${if (ri == 0) " s=\"1\"" else ""}><is><t xml:space=\"preserve\">${Xml.esc(v)}</t></is></c>")
            }
            sb.append("</row>")
        }
        val name = Xml.esc(sheetName.take(31).replace(Regex("[\\\\/?*\\[\\]:]"), " ").ifBlank { "Sheet1" })
        val sheet = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>$sb</sheetData></worksheet>"""
        val workbook = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="$name" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/></cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>"""
        return Zip.write(
            listOf(
                "[Content_Types].xml" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>""".toByteArray(),
                "_rels/.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""".toByteArray(),
                "xl/_rels/workbook.xml.rels" to """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>""".toByteArray(),
                "xl/workbook.xml" to workbook.toByteArray(),
                "xl/styles.xml" to styles.toByteArray(),
                "xl/worksheets/sheet1.xml" to sheet.toByteArray(),
            )
        )
    }
}
