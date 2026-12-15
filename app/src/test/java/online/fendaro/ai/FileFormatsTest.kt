package online.fendaro.ai

import online.fendaro.ai.charts.Aggregate
import online.fendaro.ai.charts.ChartBuilder
import online.fendaro.ai.charts.ChartSpec
import online.fendaro.ai.charts.ChartType
import online.fendaro.ai.charts.ColType
import online.fendaro.ai.charts.DataTable
import online.fendaro.ai.create.Deck
import online.fendaro.ai.create.DeckFormat
import online.fendaro.ai.create.PptxWriter
import online.fendaro.ai.create.SlideKind
import online.fendaro.ai.files.DocxReader
import online.fendaro.ai.files.DocxWriter
import online.fendaro.ai.files.XlsxReader
import online.fendaro.ai.files.XlsxWriter
import online.fendaro.ai.files.Zip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class FileFormatsTest {
    private val llmOutput = """
        # Slide 1: Photosynthesis Basics
        - How plants turn light into food
        Notes: Welcome everyone.
        # Slide 2: What is Photosynthesis?
        - Plants convert **light energy** into chemical energy
        - Happens in chloroplasts
        Notes: Define the process.
        Visual: Diagram of a chloroplast
        **Slide 3: Summary**
        - Light becomes chemical energy
    """.trimIndent()

    @Test fun deckParsing() {
        val s = DeckFormat.parse(llmOutput)
        assertEquals(3, s.size)
        assertEquals(SlideKind.TITLE, s[0].kind)
        assertEquals(SlideKind.CLOSING, s[2].kind)
        assertEquals("Diagram of a chloroplast", s[1].visual)
    }

    @Test fun pptxIsWellFormedAndComplete() {
        val deck = Deck(title = "Photosynthesis & <Light>", audience = "Grade 9", slides = DeckFormat.parse(llmOutput))
        val bytes = PptxWriter.write(deck)
        val parts = Zip.read(bytes.inputStream())
        listOf("[Content_Types].xml", "ppt/presentation.xml", "ppt/slides/slide3.xml", "ppt/notesSlides/notesSlide2.xml", "ppt/theme/theme1.xml").forEach { assertTrue(it, it in parts) }
        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        parts.filterKeys { it.endsWith(".xml") || it.endsWith(".rels") }.forEach { (name, data) ->
            dbf.newDocumentBuilder().parse(data.inputStream()) // throws if any part is not well-formed XML
            assertTrue(name, data.isNotEmpty())
        }
        assertTrue(String(parts["ppt/notesSlides/notesSlide1.xml"]!!).contains("Welcome everyone."))
        File("build/test-output").mkdirs(); File("build/test-output/sample.pptx").writeBytes(bytes)
    }

    @Test fun docxRoundTrip() {
        val docx = DocxWriter.write("Doc", "# Title\nSome **bold** text & <tags>\n- item")
        val text = DocxReader.text(docx.inputStream())
        assertTrue(text, text.contains("Some bold text & <tags>"))
    }

    @Test fun xlsxRoundTrip() {
        val x = XlsxWriter.write("Sales", listOf("Month", "Revenue"), listOf(listOf("Jan", "1200"), listOf("Feb", ""), listOf("Mar", "1,350")))
        val rows = XlsxReader.read(x.inputStream())
        assertEquals(listOf("Jan", "1200"), rows[1]); assertEquals("", rows[2][1]); assertEquals("1,350", rows[3][1])
    }

    @Test fun dataTableNeverInventsMissingValues() {
        val t = DataTable.parse("Month,Revenue,Costs\nJan,1200,800\nFeb,,820\nMar,1 350,n/a\nApr,\"1,500\",900")
        assertEquals(ColType.NUMBER, t.columns[1].type)
        assertEquals(1, t.columns[1].missing)
        assertEquals(1, t.columns[2].missing)
        assertEquals(1500.0, t.number(3, 1)!!, 0.0)
        val d = ChartBuilder.build(t, ChartSpec(ChartType.LINE, 0, listOf(1), Aggregate.NONE))
        assertNull(d.series[0].values[1]) // gap, not zero
        assertTrue(d.notes.any { it.contains("missing") })
    }

    @Test fun aggregationAndExplanation() {
        val t = DataTable.parse("City\tSales\nLahore\t10\nKarachi\t5\nLahore\t20")
        val d = ChartBuilder.build(t, ChartSpec(ChartType.BAR, 0, listOf(1), Aggregate.SUM))
        assertEquals(listOf("Lahore", "Karachi"), d.labels)
        assertEquals(listOf(30.0, 5.0), d.series[0].values)
        assertTrue(ChartBuilder.explain(d, ChartSpec(ChartType.BAR, 0, listOf(1), Aggregate.SUM)).contains("highest 30 (Lahore)"))
    }
}
