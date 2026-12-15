package online.fendaro.ai.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import online.fendaro.ai.ui.theme.MonoStyle

sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Item(val text: String, val marker: String, val depth: Int) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Code(val lang: String, val code: String, val closed: Boolean) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data class Think(val text: String, val closed: Boolean) : MdBlock
    data object Rule : MdBlock
}

sealed interface CodeAction {
    data class Save(val lang: String, val code: String) : CodeAction
    data class Run(val lang: String, val code: String) : CodeAction
    data class ToWorkspace(val lang: String, val code: String) : CodeAction
}

object MarkdownParser {
    private val reOl = Regex("^(\\s*)(\\d+)[.)]\\s+(.*)$")
    private val reUl = Regex("^(\\s*)[-*+•]\\s+(.*)$")
    private val reHeading = Regex("^(#{1,6})\\s+(.*)$")
    private val reRule = Regex("^\\s*([-*_])(\\s*\\1){2,}\\s*$")
    private val reTableSep = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(src: String): List<MdBlock> {
        val out = mutableListOf<MdBlock>()
        var text = src
        // Reasoning blocks from thinking models
        val t = text.trimStart()
        if (t.startsWith("<think>")) {
            val end = t.indexOf("</think>")
            if (end < 0) { out += MdBlock.Think(t.removePrefix("<think>").trim(), false); return out }
            out += MdBlock.Think(t.substring(7, end).trim(), true)
            text = t.substring(end + 8)
        }
        val lines = text.lines()
        var i = 0
        val para = StringBuilder()
        fun flushPara() { if (para.isNotBlank()) out += MdBlock.Paragraph(para.toString().trim()); para.setLength(0) }
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                    flushPara()
                    val fence = trimmed.take(3)
                    val lang = trimmed.drop(3).trim().substringBefore(' ')
                    val code = StringBuilder()
                    i++
                    var closed = false
                    while (i < lines.size) {
                        if (lines[i].trim().startsWith(fence)) { closed = true; break }
                        code.append(lines[i]).append('\n')
                        i++
                    }
                    out += MdBlock.Code(lang, code.toString().trimEnd('\n'), closed)
                }
                trimmed.isEmpty() -> flushPara()
                reHeading.matches(trimmed) -> { flushPara(); val m = reHeading.find(trimmed)!!; out += MdBlock.Heading(m.groupValues[1].length, m.groupValues[2].trimEnd('#', ' ')) }
                reRule.matches(trimmed) -> { flushPara(); out += MdBlock.Rule }
                trimmed.startsWith("|") && i + 1 < lines.size && reTableSep.matches(lines[i + 1]) -> {
                    flushPara()
                    val header = cells(trimmed)
                    i += 2
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].trim().startsWith("|")) { rows += cells(lines[i].trim()); i++ }
                    out += MdBlock.Table(header, rows)
                    continue
                }
                reUl.matches(line) -> { flushPara(); val m = reUl.find(line)!!; out += MdBlock.Item(m.groupValues[2], "•", m.groupValues[1].length / 2) }
                reOl.matches(line) -> { flushPara(); val m = reOl.find(line)!!; out += MdBlock.Item(m.groupValues[3], m.groupValues[2] + ".", m.groupValues[1].length / 2) }
                trimmed.startsWith(">") -> { flushPara(); out += MdBlock.Quote(trimmed.trimStart('>', ' ')) }
                else -> { if (para.isNotEmpty()) para.append('\n'); para.append(line.trimEnd()) }
            }
            i++
        }
        flushPara()
        return out
    }

    private fun cells(row: String) = row.trim().trim('|').split('|').map { it.trim() }
}

@Composable
fun inline(text: String, codeBg: Color, linkColor: Color): AnnotatedString = remember(text, codeBg, linkColor) { buildInline(text, codeBg, linkColor) }

private val inlineRe = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|~~(.+?)~~|\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)|(?<![\\w*])\\*(?!\\s)([^*]+?)\\*(?!\\w)|(?<![\\w])_(?!\\s)([^_]+?)_(?![\\w])|(https?://[^\\s)]+)")

fun buildInline(text: String, codeBg: Color, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var last = 0
    for (m in inlineRe.findAll(text)) {
        if (m.range.first > last) append(text.substring(last, m.range.first))
        val g = m.groupValues
        when {
            g[1].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(buildInline(g[1], codeBg, linkColor)) }
            g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(g[2]) }
            g[3].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 14.sp)) { append(" ${g[3]} ") }
            g[4].isNotEmpty() -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(g[4]) }
            g[5].isNotEmpty() -> withLink(LinkAnnotation.Url(g[6], TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(g[5]) }
            g[7].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[7]) }
            g[8].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[8]) }
            g[9].isNotEmpty() -> withLink(LinkAnnotation.Url(g[9], TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)))) { append(g[9]) }
        }
        last = m.range.last + 1
    }
    if (last < text.length) append(text.substring(last))
}

@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    showReasoning: Boolean = true,
    streaming: Boolean = false,
    onCodeAction: ((CodeAction) -> Unit)? = null,
) {
    val blocks = remember(markdown) { MarkdownParser.parse(markdown) }
    val cs = MaterialTheme.colorScheme
    val codeBg = cs.surfaceContainerHighest
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in blocks) when (b) {
            is MdBlock.Think -> if (showReasoning) ThinkBlock(b, streaming)
            is MdBlock.Heading -> Text(
                inline(b.text, codeBg, cs.primary),
                style = when (b.level) { 1 -> MaterialTheme.typography.titleLarge; 2 -> MaterialTheme.typography.titleMedium; else -> MaterialTheme.typography.titleSmall },
                modifier = Modifier.padding(top = 4.dp)
            )
            is MdBlock.Paragraph -> Text(inline(b.text, codeBg, cs.primary), style = MaterialTheme.typography.bodyLarge)
            is MdBlock.Item -> Row(Modifier.padding(start = (b.depth * 16).dp)) {
                Text(b.marker, style = MaterialTheme.typography.bodyLarge, color = cs.primary, modifier = Modifier.widthIn(min = 18.dp))
                Spacer(Modifier.width(6.dp))
                Text(inline(b.text, codeBg, cs.primary), style = MaterialTheme.typography.bodyLarge)
            }
            is MdBlock.Quote -> Row {
                Box(Modifier.width(3.dp).size(3.dp, 22.dp).background(cs.primary, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(10.dp))
                Text(inline(b.text, codeBg, cs.primary), style = MaterialTheme.typography.bodyLarge, fontStyle = FontStyle.Italic, color = cs.onSurfaceVariant)
            }
            is MdBlock.Code -> CodeBlock(b.lang, b.code, onCodeAction)
            is MdBlock.Table -> MdTable(b)
            MdBlock.Rule -> HorizontalDivider(Modifier.padding(vertical = 4.dp))
        }
    }
}

@Composable
private fun ThinkBlock(b: MdBlock.Think, streaming: Boolean) {
    var open by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(cs.surfaceContainerLow, RoundedCornerShape(12.dp))
            .clickable { open = !open }.padding(10.dp).animateContentSize()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Lightbulb, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(if (!b.closed && streaming) "Thinking…" else "Reasoning", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = cs.onSurfaceVariant)
        }
        if (open) Text(b.text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun CodeBlock(lang: String, code: String, onAction: ((CodeAction) -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val dark = cs.background.luminance() < 0.5f
    val highlighted = remember(code, lang, dark) { SyntaxHighlighter.highlight(code, lang, dark) }
    var copied by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(cs.surfaceContainerLowest, RoundedCornerShape(12.dp))
            .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp))
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(lang.ifBlank { "code" }, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            if (onAction != null && online.fendaro.ai.code.Languages.runnableOnPhone(lang) || (onAction != null && online.fendaro.ai.code.Languages.runnableOnCompanion(lang))) {
                IconButton(onClick = { onAction?.invoke(CodeAction.Run(lang, code)) }) { Icon(Icons.Outlined.PlayArrow, "Run", Modifier.size(18.dp)) }
            }
            if (onAction != null) {
                IconButton(onClick = { onAction(CodeAction.ToWorkspace(lang, code)) }) { Icon(Icons.Outlined.Inventory2, "Save to workspace", Modifier.size(18.dp)) }
                IconButton(onClick = { onAction(CodeAction.Save(lang, code)) }) { Icon(Icons.Outlined.Download, "Download", Modifier.size(18.dp)) }
            }
            IconButton(onClick = { clipboard.setText(AnnotatedString(code)); copied = true }) {
                Icon(Icons.Outlined.ContentCopy, if (copied) "Copied" else "Copy", Modifier.size(18.dp), tint = if (copied) cs.secondary else cs.onSurfaceVariant)
            }
        }
        HorizontalDivider(color = cs.outlineVariant)
        Box(Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(highlighted, style = MonoStyle, softWrap = false)
        }
    }
}

@Composable
private fun MdTable(t: MdBlock.Table) {
    val cs = MaterialTheme.colorScheme
    val codeBg = cs.surfaceContainerHighest
    val cols = maxOf(t.header.size, t.rows.maxOfOrNull { it.size } ?: 0)
    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Column(Modifier.border(1.dp, cs.outlineVariant, RoundedCornerShape(10.dp))) {
            Row(Modifier.background(cs.surfaceContainerHigh)) {
                for (c in 0 until cols) Text(
                    inline(t.header.getOrElse(c) { "" }, codeBg, cs.primary), fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(140.dp).padding(8.dp)
                )
            }
            t.rows.forEachIndexed { ri, r ->
                Row(Modifier.background(if (ri % 2 == 1) cs.surfaceContainerLow else Color.Transparent)) {
                    for (c in 0 until cols) Text(
                        inline(r.getOrElse(c) { "" }, codeBg, cs.primary),
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(140.dp).padding(8.dp)
                    )
                }
            }
        }
    }
}

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** Small regex-based highlighter: keywords, strings, comments, numbers, annotations, calls. */
object SyntaxHighlighter {
    private val keywords = mapOf(
        "kotlin" to "package import class interface object fun val var if else when for while do return break continue in is as try catch finally throw null true false this super data sealed enum open override private public internal protected suspend inline companion lateinit const typealias by init",
        "java" to "package import class interface enum extends implements public private protected static final void int long double float boolean char byte short new return if else for while do switch case break continue try catch finally throw throws null true false this super abstract synchronized var record",
        "python" to "def class import from as if elif else for while return yield try except finally raise with lambda None True False and or not in is pass break continue global nonlocal async await self print",
        "js" to "function const let var if else for while do return class extends new this super import export from default try catch finally throw async await null undefined true false typeof instanceof of in switch case break continue yield",
        "c" to "int long short char float double void unsigned signed const static struct union enum typedef return if else for while do switch case break continue sizeof include define auto class public private protected namespace using template typename new delete nullptr true false std",
        "sql" to "select from where insert into values update set delete create table drop alter join left right inner outer on group by order having limit as and or not null primary key foreign references distinct count sum avg min max",
        "shell" to "if then else fi for in do done while case esac function return export echo cd ls sudo apt local exit",
        "go" to "package import func var const type struct interface map chan go defer return if else for range switch case break continue nil true false",
        "rust" to "fn let mut const struct enum impl trait pub use mod match if else for while loop return self Self crate super where as in ref move true false Some None Ok Err",
    )
    private fun family(lang: String) = when (lang.lowercase()) {
        "kotlin", "kt", "kts" -> "kotlin"; "java", "dart", "csharp", "cs", "c#", "swift" -> "java"
        "python", "py" -> "python"; "javascript", "js", "typescript", "ts", "jsx", "tsx", "json" -> "js"
        "c", "cpp", "c++", "h", "hpp" -> "c"; "sql" -> "sql"; "bash", "sh", "shell", "zsh" -> "shell"
        "go" -> "go"; "rust", "rs" -> "rust"; else -> "kotlin"
    }

    fun highlight(code: String, lang: String, dark: Boolean): AnnotatedString {
        val fam = family(lang)
        val kw = keywords[fam]!!.split(' ').toSet()
        val cKw = if (dark) Color(0xFFC792EA) else Color(0xFF7B30D0)
        val cStr = if (dark) Color(0xFFC3E88D) else Color(0xFF2E7D32)
        val cCom = if (dark) Color(0xFF6B7280) else Color(0xFF8A8F98)
        val cNum = if (dark) Color(0xFFF78C6C) else Color(0xFFC2410C)
        val cFn = if (dark) Color(0xFF82AAFF) else Color(0xFF1D4ED8)
        val cAnn = if (dark) Color(0xFFFFCB6B) else Color(0xFFB45309)
        val hashComment = fam == "python" || fam == "shell"
        val sqlComment = fam == "sql"
        val re = Regex(
            (if (hashComment) "(#[^\\n]*)" else if (sqlComment) "(--[^\\n]*)" else "(//[^\\n]*|/\\*[\\s\\S]*?\\*/)") +
                "|(\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|`(?:\\\\.|[^`\\\\])*`)" +
                "|\\b(\\d+(?:\\.\\d+)?[fFlLuU]?|0x[0-9a-fA-F]+)\\b" +
                "|(@\\w+)" +
                "|\\b([A-Za-z_]\\w*)(?=\\s*\\()" +
                "|\\b([A-Za-z_]\\w*)\\b"
        )
        return buildAnnotatedString {
            var last = 0
            for (m in re.findAll(code)) {
                if (m.range.first > last) append(code.substring(last, m.range.first))
                val g = m.groupValues
                val style = when {
                    g[1].isNotEmpty() -> SpanStyle(color = cCom, fontStyle = FontStyle.Italic)
                    g[2].isNotEmpty() -> SpanStyle(color = cStr)
                    g[3].isNotEmpty() -> SpanStyle(color = cNum)
                    g[4].isNotEmpty() -> SpanStyle(color = cAnn)
                    g[5].isNotEmpty() -> if (g[5] in kw || g[5].lowercase() in kw && fam == "sql") SpanStyle(color = cKw, fontWeight = FontWeight.SemiBold) else SpanStyle(color = cFn)
                    g[6].isNotEmpty() && (g[6] in kw || (fam == "sql" && g[6].lowercase() in kw)) -> SpanStyle(color = cKw, fontWeight = FontWeight.SemiBold)
                    else -> null
                }
                if (style != null) withStyle(style) { append(m.value) } else append(m.value)
                last = m.range.last + 1
            }
            if (last < code.length) append(code.substring(last))
        }
    }
}
