package online.fendaro.ai.charts

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.OutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Draws charts on an android.graphics.Canvas. The same code renders the in-app view
 * (via Compose's nativeCanvas), PNG export and PDF export, so what you see is what you export.
 */
object ChartRenderer {
    val palette = intArrayOf(
        0xFF7C6CFF.toInt(), 0xFF3DDBD9.toInt(), 0xFFFF8A65.toInt(), 0xFFFFD54F.toInt(),
        0xFF81C784.toInt(), 0xFFF06292.toInt(), 0xFF64B5F6.toInt(), 0xFFA1887F.toInt(),
    )

    fun draw(c: Canvas, w: Float, h: Float, d: ChartData, spec: ChartSpec, dark: Boolean, density: Float = 1f) {
        val fg = if (dark) 0xFFE5E7EB.toInt() else 0xFF1F2937.toInt()
        val muted = if (dark) 0xFF9CA3AF.toInt() else 0xFF6B7280.toInt()
        val grid = if (dark) 0x33FFFFFF else 0x22000000
        val bg = if (dark) 0xFF111318.toInt() else Color.WHITE
        c.drawColor(bg)
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; textSize = 12f * density }
        val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = muted; textSize = 10.5f * density }
        val titleP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; textSize = 15f * density; typeface = Typeface.DEFAULT_BOLD }

        var top = 12f * density
        if (spec.title.isNotBlank()) { c.drawText(spec.title, 14f * density, top + titleP.textSize, titleP); top += titleP.textSize + 10f * density }
        if (d.series.isEmpty() || d.labels.isEmpty()) {
            c.drawText("No data to plot", w / 2 - 50f * density, h / 2, small); return
        }
        // legend
        if (d.series.size > 1 || spec.type == ChartType.PIE) {
            top = legend(c, w, top, d, spec, text, density)
        }
        if (spec.type == ChartType.PIE) { pie(c, RectF(0f, top, w, h), d, text, small, density); return }

        val allVals = d.series.flatMap { it.values }.filterNotNull()
        if (allVals.isEmpty()) { c.drawText("All values are missing", w / 2 - 60f * density, h / 2, small); return }
        var lo = min(0.0, allVals.min())
        var hi = max(0.0, allVals.max())
        if (lo == hi) { hi += 1.0 }
        val (ticks, step) = niceTicks(lo, hi, 5)
        lo = ticks.first(); hi = ticks.last()

        val labelW = ticks.maxOf { small.measureText(ChartBuilder.fmt(it)) } + 10f * density
        val plot = RectF(14f * density + labelW, top + 8f * density, w - 14f * density, h - 44f * density)
        val gridP = Paint().apply { color = grid; strokeWidth = 1f * density }
        for (t in ticks) {
            val y = yOf(t, lo, hi, plot)
            c.drawLine(plot.left, y, plot.right, y, gridP)
            val s = ChartBuilder.fmt(t)
            c.drawText(s, plot.left - small.measureText(s) - 6f * density, y + small.textSize / 3, small)
        }
        if (step <= 0) return

        if (spec.type == ChartType.SCATTER) { scatter(c, plot, d, lo, hi, small, density); return }

        val n = d.labels.size
        val slot = plot.width() / n
        // x labels (thinned when crowded, rotated if long)
        val every = max(1, ceil(n / (plot.width() / (40f * density))).toInt())
        for (i in 0 until n step every) {
            val label = d.labels[i].take(12)
            val x = plot.left + slot * (i + 0.5f)
            c.save()
            c.rotate(-30f, x, plot.bottom + 14f * density)
            c.drawText(label, x - small.measureText(label) * 0.8f, plot.bottom + 18f * density, small)
            c.restore()
        }
        val zeroY = yOf(0.0, lo, hi, plot)
        when (spec.type) {
            ChartType.BAR, ChartType.COMPARISON -> {
                val groupW = slot * 0.78f
                val barW = groupW / d.series.size
                d.series.forEachIndexed { si, s ->
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette[si % palette.size] }
                    s.values.forEachIndexed { i, v ->
                        if (v == null) return@forEachIndexed
                        val x0 = plot.left + slot * i + (slot - groupW) / 2 + barW * si
                        val y = yOf(v, lo, hi, plot)
                        c.drawRoundRect(RectF(x0 + 1f, min(y, zeroY), x0 + barW - 1f, max(y, zeroY)), 3f * density, 3f * density, p)
                    }
                }
                if (n <= 12 && d.series.size == 1) d.series[0].values.forEachIndexed { i, v ->
                    if (v == null) return@forEachIndexed
                    val s = ChartBuilder.fmt(v)
                    val x = plot.left + slot * (i + 0.5f) - small.measureText(s) / 2
                    c.drawText(s, x, yOf(v, lo, hi, plot) - 4f * density, small)
                }
            }
            ChartType.LINE, ChartType.AREA -> {
                d.series.forEachIndexed { si, s ->
                    val col = palette[si % palette.size]
                    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; strokeWidth = 2.5f * density; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
                    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; alpha = 60; style = Paint.Style.FILL }
                    val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col }
                    // Draw each run of consecutive non-missing points separately: gaps stay gaps.
                    var run = mutableListOf<Pair<Float, Float>>()
                    fun flush() {
                        if (run.size >= 2) {
                            val path = Path(); path.moveTo(run[0].first, run[0].second)
                            run.drop(1).forEach { path.lineTo(it.first, it.second) }
                            if (spec.type == ChartType.AREA) {
                                val a = Path(path); a.lineTo(run.last().first, zeroY); a.lineTo(run[0].first, zeroY); a.close()
                                c.drawPath(a, fill)
                            }
                            c.drawPath(path, line)
                        }
                        run.forEach { c.drawCircle(it.first, it.second, 3.2f * density, dot) }
                        run = mutableListOf()
                    }
                    s.values.forEachIndexed { i, v ->
                        if (v == null) flush() else run.add(plot.left + slot * (i + 0.5f) to yOf(v, lo, hi, plot))
                    }
                    flush()
                }
            }
            else -> Unit
        }
        // axis
        val axis = Paint().apply { color = muted; strokeWidth = 1.2f * density }
        c.drawLine(plot.left, zeroY, plot.right, zeroY, axis)
    }

    private fun legend(c: Canvas, w: Float, top: Float, d: ChartData, spec: ChartSpec, text: Paint, density: Float): Float {
        val names = if (spec.type == ChartType.PIE) d.labels else d.series.map { it.name }
        var x = 14f * density
        var y = top + text.textSize
        names.take(12).forEachIndexed { i, name ->
            val label = name.take(18)
            val wItem = 16f * density + text.measureText(label) + 14f * density
            if (x + wItem > w - 10f * density) { x = 14f * density; y += text.textSize + 8f * density }
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette[i % palette.size] }
            c.drawRoundRect(RectF(x, y - text.textSize + 2f, x + 11f * density, y - text.textSize + 2f + 11f * density), 3f, 3f, p)
            c.drawText(label, x + 16f * density, y, text)
            x += wItem
        }
        return y + 8f * density
    }

    private fun pie(c: Canvas, area: RectF, d: ChartData, text: Paint, small: Paint, density: Float) {
        val vals = d.series.first().values
        val total = vals.filterNotNull().sum()
        if (total <= 0) { c.drawText("Values must be positive for a pie chart", area.left + 20f, area.centerY(), small); return }
        val r = min(area.width(), area.height()) / 2f - 16f * density
        val oval = RectF(area.centerX() - r, area.centerY() - r, area.centerX() + r, area.centerY() + r)
        var start = -90f
        vals.forEachIndexed { i, v ->
            if (v == null || v <= 0) return@forEachIndexed
            val sweep = (v / total * 360).toFloat()
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette[i % palette.size] }
            c.drawArc(oval, start, sweep, true, p)
            if (sweep > 14f) {
                val mid = Math.toRadians((start + sweep / 2).toDouble())
                val pct = "${(v / total * 100).let { if (it >= 10) it.toInt().toString() else String.format("%.1f", it) }}%"
                val tx = (area.centerX() + r * 0.62f * kotlin.math.cos(mid)).toFloat()
                val ty = (area.centerY() + r * 0.62f * kotlin.math.sin(mid)).toFloat()
                val wp = Paint(text).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
                c.drawText(pct, tx - wp.measureText(pct) / 2, ty + wp.textSize / 3, wp)
            }
            start += sweep
        }
        val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x00000000 }
        c.drawCircle(area.centerX(), area.centerY(), 0f, hole)
    }

    private fun scatter(c: Canvas, plot: RectF, d: ChartData, lo: Double, hi: Double, small: Paint, density: Float) {
        val xs = d.xs.filterNotNull()
        if (xs.isEmpty()) return
        var xlo = xs.min(); var xhi = xs.max()
        if (xlo == xhi) { xlo -= 1; xhi += 1 }
        val (xt, _) = niceTicks(xlo, xhi, 5)
        xlo = xt.first(); xhi = xt.last()
        for (t in xt) {
            val x = (plot.left + (t - xlo) / (xhi - xlo) * plot.width()).toFloat()
            val s = ChartBuilder.fmt(t)
            c.drawText(s, x - small.measureText(s) / 2, plot.bottom + 16f * density, small)
        }
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette[0]; alpha = 210 }
        val ys = d.series[0].values
        d.xs.forEachIndexed { i, x ->
            val y = ys.getOrNull(i) ?: return@forEachIndexed
            if (x == null) return@forEachIndexed
            val px = (plot.left + (x - xlo) / (xhi - xlo) * plot.width()).toFloat()
            c.drawCircle(px, yOf(y, lo, hi, plot), 4f * density, p)
        }
        // least-squares trend line
        if (xs.size >= 3) {
            val yv = ys.filterNotNull()
            val mx = xs.average(); val my = yv.average()
            var sxy = 0.0; var sxx = 0.0
            for (i in xs.indices) { sxy += (xs[i] - mx) * (yv[i] - my); sxx += (xs[i] - mx) * (xs[i] - mx) }
            if (sxx > 0) {
                val b = sxy / sxx; val a = my - b * mx
                val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette[1]; strokeWidth = 2f * density; pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f) }
                fun px(x: Double) = (plot.left + (x - xlo) / (xhi - xlo) * plot.width()).toFloat()
                c.drawLine(px(xlo), yOf(a + b * xlo, lo, hi, plot).coerceIn(plot.top, plot.bottom), px(xhi), yOf(a + b * xhi, lo, hi, plot).coerceIn(plot.top, plot.bottom), tp)
            }
        }
    }

    private fun yOf(v: Double, lo: Double, hi: Double, plot: RectF): Float = (plot.bottom - (v - lo) / (hi - lo) * plot.height()).toFloat()

    fun niceTicks(lo: Double, hi: Double, count: Int): Pair<List<Double>, Double> {
        val range = hi - lo
        if (range <= 0 || !range.isFinite()) return listOf(lo, lo + 1) to 1.0
        val rough = range / count
        val mag = 10.0.pow(floor(log10(rough)))
        val norm = rough / mag
        val step = mag * when { norm < 1.5 -> 1.0; norm < 3 -> 2.0; norm < 7 -> 5.0; else -> 10.0 }
        val start = floor(lo / step) * step
        val end = ceil(hi / step) * step
        val ticks = mutableListOf<Double>()
        var t = start
        while (t <= end + step / 2 && ticks.size < 50) { ticks += if (abs(t) < step / 1e6) 0.0 else t; t += step }
        return ticks to step
    }

    fun toPng(d: ChartData, spec: ChartSpec, out: OutputStream, width: Int = 1600, height: Int = 1000) {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bmp), width.toFloat(), height.toFloat(), d, spec, dark = false, density = width / 400f)
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
    }

    /** PDF with the chart on page 1 and the computed explanation underneath. */
    fun toPdf(d: ChartData, spec: ChartSpec, explanation: String, out: OutputStream) {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(842, 595, 1).create()) // A4 landscape
        val c = page.canvas
        c.save()
        c.translate(30f, 24f)
        draw(c, 782f, 420f, d, spec, dark = false, density = 1.5f)
        c.restore()
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9.5f; color = 0xFF333333.toInt() }
        var y = 462f
        explanation.lines().forEach { line ->
            var rest = line
            while (rest.isNotEmpty() && y < 580f) {
                val n = p.breakText(rest, true, 782f, null).coerceAtLeast(1)
                c.drawText(rest, 0, n, 30f, y, p)
                rest = rest.substring(n)
                y += 13f
            }
        }
        doc.finishPage(page)
        doc.writeTo(out)
        doc.close()
    }
}
