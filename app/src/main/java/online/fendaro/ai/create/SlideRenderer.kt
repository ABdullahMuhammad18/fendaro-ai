package online.fendaro.ai.create

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.OutputStream

/**
 * Renders a slide on an android Canvas using the same geometry as [PptxWriter]
 * (positions are expressed as fractions of the 13.333 × 7.5 inch slide). Used for the
 * in-app preview and for "Export PDF slides".
 */
object SlideRenderer {
    private const val SW = 12_192_000f
    private const val SH = 6_858_000f

    private fun color(c: Long) = (0xFF000000 or c).toInt()

    fun draw(canvas: Canvas, w: Float, h: Float, deck: Deck, slide: Slide, index: Int, total: Int) {
        val t = DeckThemes.of(deck.theme)
        val rtl = PptxWriter.isRtl(deck.language)
        fun x(emu: Long) = emu / SW * w
        fun y(emu: Long) = emu / SH * h
        fun pt(p: Float) = p / 540f * h // 7.5 in = 540 pt
        val M = 548_640L
        canvas.drawColor(color(t.background))
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        fun text(s: String, left: Float, top: Float, width: Float, height: Float, sizePt: Float, bold: Boolean, col: Long, center: Boolean = false, vCenter: Boolean = false, bottom: Boolean = false) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = color(col); textSize = pt(sizePt); typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val align = when { center -> Layout.Alignment.ALIGN_CENTER; rtl -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }
            val layout = StaticLayout.Builder.obtain(s, 0, s.length, tp, width.toInt().coerceAtLeast(1))
                .setAlignment(align).setLineSpacing(0f, 1.05f).build()
            val dy = when { vCenter -> (height - layout.height) / 2; bottom -> height - layout.height; else -> 0f }
            canvas.save()
            canvas.translate(left, top + dy.coerceAtLeast(0f))
            canvas.clipRect(0f, 0f, width, height)
            layout.draw(canvas)
            canvas.restore()
        }

        when (slide.kind) {
            SlideKind.TITLE -> {
                fill.color = color(t.accent); canvas.drawRect(0f, 0f, w, y(91_440), fill)
                fill.color = color(t.accent2); canvas.drawRect(x(M), y(2_286_000), x(M + 91_440), y(2_286_000 + 1_554_480), fill)
                text(slide.title, x(M + 274_320), y(2_194_560), x(12_192_000 - 2 * M - 274_320), y(1_188_720), 44f, true, t.text, bottom = true)
                val sub = (slide.bullets.firstOrNull() ?: deck.subtitle).ifBlank { deck.subtitle }
                if (sub.isNotBlank()) text(sub, x(M + 274_320), y(3_429_000), x(12_192_000 - 2 * M - 274_320), y(640_080), 22f, false, t.muted)
                val footer = listOfNotNull(deck.audience.takeIf { it.isNotBlank() }?.let { "For: $it" }, "Made with Fendaro AI").joinToString("  ·  ")
                text(footer, x(M), h - y(640_080), x(12_192_000 - 2 * M), y(365_760), 12f, false, t.muted, bottom = true)
            }
            SlideKind.SECTION -> {
                fill.color = color(t.accent); canvas.drawRect(x(M), y(2_743_200), x(M + 91_440), y(2_743_200 + 1_371_600), fill)
                text(slide.title, x(M + 274_320), y(2_743_200), x(12_192_000 - 2 * M), y(1_371_600), 40f, true, t.text, vCenter = true)
            }
            else -> {
                val hasVisual = slide.visual.isNotBlank() && slide.kind == SlideKind.BULLETS
                fill.color = color(if (slide.kind == SlideKind.CLOSING) t.accent2 else t.accent)
                val ax = if (rtl) 12_192_000 - M - 73_152 else M
                canvas.drawRect(x(ax), y(594_360), x(ax + 73_152), y(594_360 + 548_640), fill)
                text(slide.title, x(M + 228_600), y(457_200), x(12_192_000 - 2 * M - 228_600), y(822_960), 30f, true, t.text, vCenter = true)
                val bodyW = if (hasVisual) (12_192_000 * 0.60).toLong() - M else 12_192_000 - 2 * M
                val size = DeckFormat.bulletFontSize(slide.bullets).toFloat()
                val body = slide.bullets.joinToString("\n") { "•  " + it.replace("**", "") }
                text(body, x(M), y(1_463_040), x(bodyW), h - y(1_463_040) - y(822_960), size, false, t.text)
                if (hasVisual) {
                    val vx = x((12_192_000 * 0.62).toLong()); val vw = w - vx - x(M)
                    val box = RectF(vx, y(1_554_480), vx + vw, y(1_554_480 + 3_474_720))
                    fill.color = color(t.surface); canvas.drawRoundRect(box, pt(10f), pt(10f), fill)
                    val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE; color = color(t.accent); strokeWidth = pt(1.5f)
                        pathEffect = DashPathEffect(floatArrayOf(pt(6f), pt(4f)), 0f)
                    }
                    canvas.drawRoundRect(box, pt(10f), pt(10f), dash)
                    text("Suggested visual\n" + slide.visual, box.left + pt(14f), box.top, box.width() - pt(28f), box.height(), 16f, false, t.muted, center = true, vCenter = true)
                }
                text("${deck.title}   ·   $index / $total", x(M), h - y(548_640), x(12_192_000 - 2 * M), y(320_040), 11f, false, t.muted, bottom = true)
            }
        }
    }

    /** Exports every slide as a 16:9 PDF page (960 × 540 pt). */
    fun toPdf(deck: Deck, out: OutputStream) {
        val doc = PdfDocument()
        deck.slides.forEachIndexed { i, s ->
            val page = doc.startPage(PdfDocument.PageInfo.Builder(960, 540, i + 1).create())
            draw(page.canvas, 960f, 540f, deck, s, i + 1, deck.slides.size)
            doc.finishPage(page)
        }
        doc.writeTo(out)
        doc.close()
    }
}
