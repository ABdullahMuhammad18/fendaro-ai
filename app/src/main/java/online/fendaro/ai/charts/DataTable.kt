package online.fendaro.ai.charts

import kotlinx.serialization.Serializable
import java.util.Locale
import kotlin.math.abs

enum class ColType { NUMBER, DATE, BOOLEAN, TEXT, EMPTY }

data class ColumnInfo(
    val index: Int,
    val name: String,
    val type: ColType,
    val missing: Int,
    /** Non-empty cells that do not match the column type (e.g. "n/a" in a number column). */
    val invalid: Int,
    val distinct: Int,
)

data class CellIssue(val row: Int, val col: Int, val kind: String, val value: String)

/** A rectangular table of strings with type detection and validation. Never fills in missing data. */
class DataTable(val header: List<String>, rows: List<List<String>>) {
    val rows: List<List<String>> = rows.map { r -> List(header.size) { i -> r.getOrNull(i)?.trim() ?: "" } }

    val columns: List<ColumnInfo> by lazy { header.indices.map { analyse(it) } }

    private fun analyse(c: Int): ColumnInfo {
        val values = rows.map { it[c] }
        val nonEmpty = values.filter { !isMissing(it) }
        val missing = values.size - nonEmpty.size
        if (nonEmpty.isEmpty()) return ColumnInfo(c, header[c], ColType.EMPTY, missing, 0, 0)
        val nums = nonEmpty.count { parseNumber(it) != null }
        val dates = nonEmpty.count { isDate(it) }
        val bools = nonEmpty.count { it.lowercase() in BOOLS }
        val n = nonEmpty.size.toDouble()
        val type = when {
            dates / n >= 0.8 -> ColType.DATE
            nums / n >= 0.6 -> ColType.NUMBER
            bools / n >= 0.9 -> ColType.BOOLEAN
            else -> ColType.TEXT
        }
        val invalid = when (type) {
            ColType.NUMBER -> nonEmpty.size - nums
            ColType.DATE -> nonEmpty.size - dates
            else -> 0
        }
        return ColumnInfo(c, header[c], type, missing, invalid, nonEmpty.toSet().size)
    }

    fun number(row: Int, col: Int): Double? = parseNumber(rows[row][col])

    fun issues(limit: Int = 200): List<CellIssue> {
        val out = mutableListOf<CellIssue>()
        for ((r, row) in rows.withIndex()) for (c in header.indices) {
            val v = row[c]
            when {
                isMissing(v) -> out += CellIssue(r, c, "missing", v)
                columns[c].type == ColType.NUMBER && parseNumber(v) == null -> out += CellIssue(r, c, "not a number", v)
                columns[c].type == ColType.DATE && !isDate(v) -> out += CellIssue(r, c, "not a date", v)
            }
            if (out.size >= limit) return out
        }
        return out
    }

    /** Trims cells, drops fully empty rows and (optionally) exact duplicate rows. Values are never invented. */
    fun cleaned(dropDuplicates: Boolean): Pair<DataTable, List<String>> {
        val notes = mutableListOf<String>()
        var r = rows.filter { row -> row.any { !isMissing(it) } }
        if (r.size != rows.size) notes += "Removed ${rows.size - r.size} empty row(s)."
        if (dropDuplicates) {
            val d = r.distinct()
            if (d.size != r.size) notes += "Removed ${r.size - d.size} duplicate row(s)."
            r = d
        }
        return DataTable(header.map { it.trim() }, r) to notes
    }

    fun toCsv(): String = buildString {
        append(header.joinToString(",") { csvEsc(it) }).append('\n')
        rows.forEach { append(it.joinToString(",") { v -> csvEsc(v) }).append('\n') }
    }

    companion object {
        private val BOOLS = setOf("true", "false", "yes", "no", "y", "n")
        private val MISSING = setOf("", "na", "n/a", "null", "none", "-", "--", "?", "nan", "#n/a")
        private val reDate = Regex("^(\\d{4}-\\d{1,2}-\\d{1,2})|(\\d{1,2}[/.-]\\d{1,2}[/.-]\\d{2,4})$")
        private val reMonthYear = Regex("^(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[ -]?'?\\d{2,4}$", RegexOption.IGNORE_CASE)

        fun isMissing(v: String) = v.trim().lowercase() in MISSING

        fun isDate(v: String) = reDate.matches(v.trim()) || reMonthYear.matches(v.trim())

        /** Accepts "1,234.5", "Rs 1,200", "$5", "12%", "(300)" (negative), "1.2k". */
        fun parseNumber(raw: String): Double? {
            var s = raw.trim()
            if (s.isEmpty() || isMissing(s)) return null
            var neg = false
            if (s.startsWith("(") && s.endsWith(")")) { neg = true; s = s.substring(1, s.length - 1) }
            s = s.replace(Regex("^(?:rs\\.?|pkr|usd|\\$|€|£|₹)\\s*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s*(?:pkr|usd|rs)$", RegexOption.IGNORE_CASE), "")
            var mult = 1.0
            when {
                s.endsWith("%") -> s = s.dropLast(1)
                s.endsWith("k", true) && s.length > 1 && s[s.length - 2].isDigit() -> { mult = 1e3; s = s.dropLast(1) }
                s.endsWith("m", true) && s.length > 1 && s[s.length - 2].isDigit() -> { mult = 1e6; s = s.dropLast(1) }
            }
            s = s.replace(",", "").replace(" ", "").replace(" ", "")
            val d = s.toDoubleOrNull() ?: return null
            if (!d.isFinite()) return null
            return (if (neg) -d else d) * mult
        }

        fun csvEsc(v: String) = if (v.any { it == ',' || it == '"' || it == '\n' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

        /** Parses CSV/TSV/semicolon/pipe text. Detects the delimiter and whether the first row is a header. */
        fun parse(text: String, forceHeader: Boolean? = null): DataTable {
            val lines = text.replace("\r\n", "\n").replace('\r', '\n').trim('\n', ' ')
            if (lines.isBlank()) return DataTable(emptyList(), emptyList())
            val sample = lines.lines().take(10)
            val delim = listOf('\t', ',', ';', '|').maxByOrNull { d -> sample.sumOf { l -> l.count { it == d } } }?.takeIf { d ->
                sample.sumOf { l -> l.count { it == d } } > 0
            } ?: ' '
            val rows = if (delim == ' ') lines.lines().map { it.trim().split(Regex("\\s{2,}|\\s+")) } else splitDelimited(lines, delim)
            return fromRows(rows.filter { r -> r.any { it.isNotBlank() } }, forceHeader)
        }

        fun fromRows(rows: List<List<String>>, forceHeader: Boolean? = null): DataTable {
            if (rows.isEmpty()) return DataTable(emptyList(), emptyList())
            val width = rows.maxOf { it.size }
            val first = rows.first()
            val headerLike = forceHeader ?: run {
                val firstNumeric = first.count { parseNumber(it) != null }
                val restNumeric = rows.drop(1).take(10).map { r -> r.count { parseNumber(it) != null } }.average().takeIf { !it.isNaN() } ?: 0.0
                first.all { it.isNotBlank() } && (firstNumeric < restNumeric || firstNumeric == 0) && rows.size > 1
            }
            val header = if (headerLike) List(width) { i -> first.getOrNull(i)?.trim()?.ifBlank { "Column ${i + 1}" } ?: "Column ${i + 1}" }
            else List(width) { "Column ${it + 1}" }
            // De-duplicate header names
            val seen = mutableMapOf<String, Int>()
            val uniq = header.map { h -> val n = seen.merge(h, 1, Int::plus)!!; if (n > 1) "$h ($n)" else h }
            return DataTable(uniq, if (headerLike) rows.drop(1) else rows)
        }

        private fun splitDelimited(text: String, d: Char): List<List<String>> {
            val out = mutableListOf<List<String>>()
            var row = mutableListOf<String>()
            val cell = StringBuilder()
            var q = false
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                when {
                    q && ch == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                    ch == '"' && (cell.isEmpty() || q) -> q = !q
                    !q && ch == d -> { row.add(cell.toString()); cell.setLength(0) }
                    !q && ch == '\n' -> { row.add(cell.toString()); cell.setLength(0); out.add(row); row = mutableListOf() }
                    else -> cell.append(ch)
                }
                i++
            }
            row.add(cell.toString()); out.add(row)
            return out
        }
    }
}

@Serializable
enum class ChartType(val title: String) { BAR("Bar"), LINE("Line"), PIE("Pie"), SCATTER("Scatter"), AREA("Area"), COMPARISON("Comparison") }

@Serializable
enum class Aggregate(val title: String) { NONE("As is"), SUM("Sum"), AVERAGE("Average"), COUNT("Count") }

@Serializable
data class ChartSpec(
    val type: ChartType = ChartType.BAR,
    val xCol: Int = 0,
    val yCols: List<Int> = listOf(1),
    val aggregate: Aggregate = Aggregate.NONE,
    val title: String = "",
)

data class Series(val name: String, val values: List<Double?>)

data class ChartData(
    val labels: List<String>,
    val series: List<Series>,
    /** Numeric x values (scatter only). */
    val xs: List<Double?> = emptyList(),
    /** Assumptions, skipped rows and problems — always shown to the user. */
    val notes: List<String> = emptyList(),
)

object ChartBuilder {
    fun build(t: DataTable, spec: ChartSpec): ChartData {
        val notes = mutableListOf<String>()
        if (t.header.isEmpty() || t.rows.isEmpty()) return ChartData(emptyList(), emptyList(), notes = listOf("No data rows."))
        val ys = spec.yCols.filter { it in t.header.indices && it != spec.xCol }.ifEmpty {
            if (spec.aggregate == Aggregate.COUNT) emptyList() else return ChartData(emptyList(), emptyList(), notes = listOf("Choose at least one numeric column for the values."))
        }
        val yList = if (spec.type == ChartType.PIE) ys.take(1) else ys
        if (spec.type == ChartType.PIE && ys.size > 1) notes += "Pie charts show one series; using \"${t.header[ys[0]]}\"."

        if (spec.type == ChartType.SCATTER) {
            val y = yList.firstOrNull() ?: return ChartData(emptyList(), emptyList(), notes = listOf("Scatter needs a numeric Y column."))
            val xs = mutableListOf<Double?>(); val vs = mutableListOf<Double?>(); val labels = mutableListOf<String>()
            var skipped = 0
            t.rows.indices.forEach { r ->
                val x = t.number(r, spec.xCol); val v = t.number(r, y)
                if (x == null || v == null) skipped++ else { xs += x; vs += v; labels += t.rows[r][spec.xCol] }
            }
            if (skipped > 0) notes += "$skipped row(s) skipped because X or Y was missing or not a number."
            return ChartData(labels, listOf(Series(t.header[y], vs)), xs, notes)
        }

        val agg = spec.aggregate
        if (agg == Aggregate.NONE) {
            val labels = t.rows.map { it[spec.xCol].ifBlank { "(blank)" } }
            val series = yList.map { c ->
                val vals = t.rows.indices.map { r -> t.number(r, c) }
                val miss = vals.count { it == null }
                if (miss > 0) notes += "\"${t.header[c]}\": $miss value(s) missing or not numeric — shown as gaps, not zero."
                Series(t.header[c], vals)
            }
            if (labels.size != labels.toSet().size) notes += "Some X labels repeat; choose Sum or Average to combine them."
            return ChartData(labels, series, notes = notes).let { if (spec.type == ChartType.PIE) pieClean(it) else it }
        }

        val groups = LinkedHashMap<String, MutableList<Int>>()
        t.rows.forEachIndexed { r, row -> groups.getOrPut(row[spec.xCol].ifBlank { "(blank)" }) { mutableListOf() }.add(r) }
        val labels = groups.keys.toList()
        val series = if (agg == Aggregate.COUNT) listOf(Series("Count", groups.values.map { it.size.toDouble() }))
        else yList.map { c ->
            var dropped = 0
            val vals = groups.values.map { idx ->
                val nums = idx.mapNotNull { t.number(it, c) }
                dropped += idx.size - nums.size
                if (nums.isEmpty()) null else if (agg == Aggregate.SUM) nums.sum() else nums.average()
            }
            if (dropped > 0) notes += "\"${t.header[c]}\": $dropped value(s) missing or not numeric were excluded from the ${agg.title.lowercase()}."
            Series(t.header[c], vals)
        }
        notes += "Grouped ${t.rows.size} rows into ${labels.size} categories by \"${t.header[spec.xCol]}\" (${agg.title.lowercase()})."
        return ChartData(labels, series, notes = notes).let { if (spec.type == ChartType.PIE) pieClean(it) else it }
    }

    private fun pieClean(d: ChartData): ChartData {
        val s = d.series.firstOrNull() ?: return d
        val neg = s.values.count { it != null && it < 0 }
        val notes = d.notes.toMutableList()
        if (neg > 0) notes += "$neg negative value(s) cannot be shown in a pie chart and were left out."
        return d.copy(series = listOf(s.copy(values = s.values.map { if (it != null && it < 0) null else it })), notes = notes)
    }

    /** A factual, computed description of the chart — no model involved, nothing invented. */
    fun explain(d: ChartData, spec: ChartSpec): String {
        if (d.series.isEmpty()) return "Nothing to describe yet."
        val sb = StringBuilder()
        for (s in d.series) {
            val pts = s.values.mapIndexedNotNull { i, v -> v?.let { d.labels.getOrNull(i).orEmpty() to it } }
            if (pts.isEmpty()) { sb.append("• ${s.name}: no numeric values.\n"); continue }
            val max = pts.maxBy { it.second }
            val min = pts.minBy { it.second }
            val total = pts.sumOf { it.second }
            val mean = total / pts.size
            sb.append("• ${s.name}: ${pts.size} values, total ${fmt(total)}, average ${fmt(mean)}; highest ${fmt(max.second)} (${max.first}), lowest ${fmt(min.second)} (${min.first}).")
            if (spec.type == ChartType.LINE || spec.type == ChartType.AREA || spec.type == ChartType.BAR) {
                val first = pts.first(); val last = pts.last()
                if (pts.size >= 2 && first.second != 0.0) {
                    val ch = (last.second - first.second) / abs(first.second) * 100
                    sb.append(" From ${first.first} to ${last.first} it ${if (ch >= 0) "rose" else "fell"} by ${fmt(abs(ch))}%.")
                }
            }
            if (spec.type == ChartType.PIE && total > 0) sb.append(" ${max.first} is the largest share at ${fmt(max.second / total * 100)}%.")
            sb.append('\n')
        }
        if (spec.type == ChartType.SCATTER && d.xs.size >= 3) {
            val ys = d.series[0].values.filterNotNull()
            val xs = d.xs.filterNotNull()
            val r = pearson(xs, ys)
            sb.append("• Correlation between X and Y: r = ${fmt(r)} (${when { abs(r) > 0.7 -> "strong"; abs(r) > 0.4 -> "moderate"; else -> "weak" }}${if (r < 0) ", negative" else ""}). Correlation does not prove causation.\n")
        }
        if (d.notes.isNotEmpty()) sb.append("Assumptions / data issues:\n").append(d.notes.joinToString("\n") { "– $it" })
        return sb.toString().trim()
    }

    fun pearson(x: List<Double>, y: List<Double>): Double {
        val n = minOf(x.size, y.size)
        if (n < 2) return 0.0
        val mx = x.take(n).average(); val my = y.take(n).average()
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in 0 until n) { val dx = x[i] - mx; val dy = y[i] - my; sxy += dx * dy; sxx += dx * dx; syy += dy * dy }
        return if (sxx == 0.0 || syy == 0.0) 0.0 else sxy / kotlin.math.sqrt(sxx * syy)
    }

    fun fmt(v: Double): String = when {
        abs(v) >= 1e9 -> String.format(Locale.US, "%.2fB", v / 1e9)
        abs(v) >= 1e6 -> String.format(Locale.US, "%.2fM", v / 1e6)
        abs(v) >= 1e4 -> String.format(Locale.US, "%,.0f", v)
        v == kotlin.math.floor(v) -> String.format(Locale.US, "%,.0f", v)
        else -> String.format(Locale.US, "%,.2f", v)
    }
}
