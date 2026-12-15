package online.fendaro.ai.create

import online.fendaro.ai.files.Xml
import online.fendaro.ai.files.Zip

/**
 * Writes a real PowerPoint (.pptx, Office Open XML) file with 16:9 slides, a theme,
 * designed slide layouts and speaker notes. Pure JVM — verified in unit tests with
 * python-pptx and LibreOffice.
 */
object PptxWriter {
    private const val W = 12_192_000L
    private const val H = 6_858_000L
    private const val M = 548_640L // 0.6 inch margin
    private const val NS = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" " +
        "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" " +
        "xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\""
    private const val XML_HEAD = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    fun write(deck: Deck): ByteArray {
        val theme = DeckThemes.of(deck.theme)
        val rtl = isRtl(deck.language)
        val n = deck.slides.size
        val entries = mutableListOf<Pair<String, ByteArray>>()
        entries += "[Content_Types].xml" to contentTypes(n).toByteArray()
        entries += "_rels/.rels" to rootRels().toByteArray()
        entries += "docProps/core.xml" to core(deck.title).toByteArray()
        entries += "docProps/app.xml" to app(n).toByteArray()
        entries += "ppt/presentation.xml" to presentation(n).toByteArray()
        entries += "ppt/_rels/presentation.xml.rels" to presentationRels(n).toByteArray()
        entries += "ppt/presProps.xml" to (XML_HEAD + "<p:presentationPr $NS/>").toByteArray()
        entries += "ppt/viewProps.xml" to (XML_HEAD + "<p:viewPr $NS><p:normalViewPr><p:restoredLeft sz=\"15620\"/><p:restoredTop sz=\"94660\"/></p:normalViewPr><p:gridSpacing cx=\"76200\" cy=\"76200\"/></p:viewPr>").toByteArray()
        entries += "ppt/tableStyles.xml" to (XML_HEAD + "<a:tblStyleLst xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" def=\"{5C22544A-7EE6-4342-B048-85BDC9FD1C3A}\"/>").toByteArray()
        entries += "ppt/theme/theme1.xml" to themeXml(theme).toByteArray()
        entries += "ppt/theme/theme2.xml" to themeXml(DeckThemes.of("clean")).toByteArray()
        entries += "ppt/slideMasters/slideMaster1.xml" to master().toByteArray()
        entries += "ppt/slideMasters/_rels/slideMaster1.xml.rels" to rels(
            "rId1" to ("$REL_NS/slideLayout" to "../slideLayouts/slideLayout1.xml"),
            "rId2" to ("$REL_NS/theme" to "../theme/theme1.xml"),
        ).toByteArray()
        entries += "ppt/slideLayouts/slideLayout1.xml" to layout().toByteArray()
        entries += "ppt/slideLayouts/_rels/slideLayout1.xml.rels" to rels(
            "rId1" to ("$REL_NS/slideMaster" to "../slideMasters/slideMaster1.xml")
        ).toByteArray()
        entries += "ppt/notesMasters/notesMaster1.xml" to notesMaster().toByteArray()
        entries += "ppt/notesMasters/_rels/notesMaster1.xml.rels" to rels(
            "rId1" to ("$REL_NS/theme" to "../theme/theme2.xml")
        ).toByteArray()
        deck.slides.forEachIndexed { i, s ->
            val k = i + 1
            entries += "ppt/slides/slide$k.xml" to slideXml(deck, s, k, n, theme, rtl).toByteArray()
            entries += "ppt/slides/_rels/slide$k.xml.rels" to rels(
                "rId1" to ("$REL_NS/slideLayout" to "../slideLayouts/slideLayout1.xml"),
                "rId2" to ("$REL_NS/notesSlide" to "../notesSlides/notesSlide$k.xml"),
            ).toByteArray()
            entries += "ppt/notesSlides/notesSlide$k.xml" to notesXml(s.notes, rtl).toByteArray()
            entries += "ppt/notesSlides/_rels/notesSlide$k.xml.rels" to rels(
                "rId1" to ("$REL_NS/notesMaster" to "../notesMasters/notesMaster1.xml"),
                "rId2" to ("$REL_NS/slide" to "../slides/slide$k.xml"),
            ).toByteArray()
        }
        return Zip.write(entries)
    }

    fun isRtl(language: String) = language.lowercase().let { it.contains("urdu") || it.contains("arabic") || it.contains("persian") || it.contains("farsi") || it.contains("اردو") }

    // ------------------------------------------------------------------ slides

    private fun slideXml(deck: Deck, s: Slide, index: Int, total: Int, t: DeckTheme, rtl: Boolean): String {
        val shapes = StringBuilder()
        var id = 2
        fun nextId() = id++
        val textC = t.hex(t.text)
        val muted = t.hex(t.muted)
        val accent = t.hex(t.accent)
        val accent2 = t.hex(t.accent2)
        when (s.kind) {
            SlideKind.TITLE -> {
                shapes.append(rect(nextId(), "Accent band", 0, 0, W, 91_440, accent))
                shapes.append(rect(nextId(), "Accent block", M, 2_286_000, 91_440, 1_554_480, accent2))
                shapes.append(textBox(nextId(), "Title", M + 274_320, 2_194_560, W - 2 * M - 274_320, 1_188_720, listOf(para(s.title, 4400, true, textC, rtl)), "b"))
                val sub = (s.bullets.firstOrNull() ?: deck.subtitle).ifBlank { deck.subtitle }
                if (sub.isNotBlank()) shapes.append(textBox(nextId(), "Subtitle", M + 274_320, 3_429_000, W - 2 * M - 274_320, 640_080, listOf(para(sub, 2200, false, muted, rtl)), "t"))
                val footer = listOf(deck.audience.takeIf { it.isNotBlank() }?.let { "For: $it" }, "Made with Fendaro AI").filterNotNull().joinToString("  ·  ")
                shapes.append(textBox(nextId(), "Footer", M, H - 640_080, W - 2 * M, 365_760, listOf(para(footer, 1200, false, muted, rtl)), "b"))
            }
            SlideKind.SECTION -> {
                shapes.append(rect(nextId(), "Accent block", M, 2_743_200, 91_440, 1_371_600, accent))
                shapes.append(textBox(nextId(), "Section title", M + 274_320, 2_743_200, W - 2 * M, 1_371_600, listOf(para(s.title, 4000, true, textC, rtl)), "ctr"))
            }
            SlideKind.BULLETS, SlideKind.CLOSING -> {
                val hasVisual = s.visual.isNotBlank() && s.kind == SlideKind.BULLETS
                shapes.append(rect(nextId(), "Title accent", if (rtl) W - M - 73_152 else M, 594_360, 73_152, 548_640, if (s.kind == SlideKind.CLOSING) accent2 else accent))
                shapes.append(textBox(nextId(), "Title", M + 228_600, 457_200, W - 2 * M - 228_600, 822_960, listOf(para(s.title, 3000, true, textC, rtl)), "ctr"))
                val bodyW = if (hasVisual) (W * 0.60).toLong() - M else W - 2 * M
                val size = DeckFormat.bulletFontSize(s.bullets) * 100
                val paras = s.bullets.map { bullet(it, size, textC, accent, rtl) }.ifEmpty { listOf(para("", size, false, textC, rtl)) }
                shapes.append(textBox(nextId(), "Content", M, 1_463_040, bodyW, H - 1_463_040 - 822_960, paras, "t"))
                if (hasVisual) {
                    val x = (W * 0.62).toLong()
                    val w = W - x - M
                    shapes.append(
                        textBox(
                            nextId(), "Visual suggestion", x, 1_554_480, w, 3_474_720,
                            listOf(para("Suggested visual", 1600, true, accent, rtl, center = true), para(s.visual, 1800, false, muted, rtl, center = true)),
                            "ctr", fill = t.hex(t.surface), dashedLine = accent, rounded = true
                        )
                    )
                }
                shapes.append(textBox(nextId(), "Footer", M, H - 548_640, W - 2 * M, 320_040, listOf(para("${deck.title}   ·   $index / $total", 1100, false, muted, rtl)), "b"))
            }
        }
        return XML_HEAD + "<p:sld $NS><p:cSld><p:bg><p:bgPr><a:solidFill><a:srgbClr val=\"${t.hex(t.background)}\"/></a:solidFill><a:effectLst/></p:bgPr></p:bg><p:spTree>" +
            GROUP_HEADER + shapes + "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"
    }

    private const val GROUP_HEADER = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>" +
        "<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/><a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>"

    private fun rect(id: Int, name: String, x: Long, y: Long, w: Long, h: Long, color: String) =
        "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"${Xml.esc(name)}\"/><p:cNvSpPr/><p:nvPr/></p:nvSpPr>" +
            "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>" +
            "<a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill><a:ln><a:noFill/></a:ln></p:spPr>" +
            "<p:txBody><a:bodyPr/><a:lstStyle/><a:p><a:endParaRPr lang=\"en-US\"/></a:p></p:txBody></p:sp>"

    private fun textBox(
        id: Int, name: String, x: Long, y: Long, w: Long, h: Long, paras: List<String>, anchor: String,
        fill: String? = null, dashedLine: String? = null, rounded: Boolean = false,
    ): String {
        val geom = if (rounded) "<a:prstGeom prst=\"roundRect\"><a:avLst><a:gd name=\"adj\" fmla=\"val 8000\"/></a:avLst></a:prstGeom>"
        else "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom>"
        val fillXml = fill?.let { "<a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill>" } ?: "<a:noFill/>"
        val ln = dashedLine?.let { "<a:ln w=\"19050\"><a:solidFill><a:srgbClr val=\"$it\"/></a:solidFill><a:prstDash val=\"dash\"/></a:ln>" } ?: "<a:ln><a:noFill/></a:ln>"
        val ins = if (fill != null) "lIns=\"182880\" tIns=\"137160\" rIns=\"182880\" bIns=\"137160\"" else "lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\""
        return "<p:sp><p:nvSpPr><p:cNvPr id=\"$id\" name=\"${Xml.esc(name)}\"/><p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr>" +
            "<p:spPr><a:xfrm><a:off x=\"$x\" y=\"$y\"/><a:ext cx=\"$w\" cy=\"$h\"/></a:xfrm>$geom$fillXml$ln</p:spPr>" +
            "<p:txBody><a:bodyPr wrap=\"square\" $ins anchor=\"$anchor\" rtlCol=\"0\"><a:normAutofit/></a:bodyPr><a:lstStyle/>" +
            paras.joinToString("") + "</p:txBody></p:sp>"
    }

    private fun run(text: String, size: Int, bold: Boolean, color: String) =
        "<a:r><a:rPr lang=\"en-US\" sz=\"$size\"${if (bold) " b=\"1\"" else ""} dirty=\"0\"><a:solidFill><a:srgbClr val=\"$color\"/></a:solidFill>" +
            "<a:latin typeface=\"Calibri\"/><a:cs typeface=\"Arial\"/></a:rPr><a:t>${Xml.esc(text)}</a:t></a:r>"

    private fun para(text: String, size: Int, bold: Boolean, color: String, rtl: Boolean, center: Boolean = false): String {
        val pPr = when {
            center -> "<a:pPr algn=\"ctr\"${if (rtl) " rtl=\"1\"" else ""}/>"
            rtl -> "<a:pPr algn=\"r\" rtl=\"1\"/>"
            else -> ""
        }
        return "<a:p>$pPr${run(text, size, bold, color)}</a:p>"
    }

    private fun bullet(text: String, size: Int, color: String, accent: String, rtl: Boolean): String {
        val dir = if (rtl) " algn=\"r\" rtl=\"1\"" else ""
        val pPr = "<a:pPr marL=\"342900\" indent=\"-342900\"$dir><a:spcBef><a:spcPts val=\"900\"/></a:spcBef>" +
            "<a:buClr><a:srgbClr val=\"$accent\"/></a:buClr><a:buFont typeface=\"Arial\"/><a:buChar char=\"•\"/></a:pPr>"
        // **bold** spans inside bullets
        val runs = StringBuilder()
        val re = Regex("\\*\\*(.+?)\\*\\*")
        var last = 0
        for (m in re.findAll(text)) {
            if (m.range.first > last) runs.append(run(text.substring(last, m.range.first), size, false, color))
            runs.append(run(m.groupValues[1], size, true, color))
            last = m.range.last + 1
        }
        if (last < text.length) runs.append(run(text.substring(last), size, false, color))
        return "<a:p>$pPr$runs</a:p>"
    }

    private fun notesXml(notes: String, rtl: Boolean): String {
        val paras = notes.split('\n').filter { it.isNotBlank() }.ifEmpty { listOf("") }.joinToString("") {
            "<a:p>${if (rtl) "<a:pPr algn=\"r\" rtl=\"1\"/>" else ""}<a:r><a:rPr lang=\"en-US\" dirty=\"0\"/><a:t>${Xml.esc(it)}</a:t></a:r></a:p>"
        }
        return XML_HEAD + "<p:notes $NS><p:cSld><p:spTree>$GROUP_HEADER" +
            "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Slide Image Placeholder 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\" noRot=\"1\" noChangeAspect=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"sldImg\"/></p:nvPr></p:nvSpPr><p:spPr/></p:sp>" +
            "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Notes Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"body\" idx=\"1\"/></p:nvPr></p:nvSpPr><p:spPr/>" +
            "<p:txBody><a:bodyPr/><a:lstStyle/>$paras</p:txBody></p:sp>" +
            "</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:notes>"
    }

    // ------------------------------------------------------------------ package parts

    private fun rels(vararg r: Pair<String, Pair<String, String>>): String =
        XML_HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            r.joinToString("") { (id, tt) -> "<Relationship Id=\"$id\" Type=\"${tt.first}\" Target=\"${tt.second}\"/>" } +
            "</Relationships>"

    private fun rootRels() = XML_HEAD + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
        "<Relationship Id=\"rId1\" Type=\"$REL_NS/officeDocument\" Target=\"ppt/presentation.xml\"/>" +
        "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>" +
        "<Relationship Id=\"rId3\" Type=\"$REL_NS/extended-properties\" Target=\"docProps/app.xml\"/>" +
        "</Relationships>"

    private fun contentTypes(n: Int): String {
        val pml = "application/vnd.openxmlformats-officedocument.presentationml"
        val sb = StringBuilder(XML_HEAD)
        sb.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        sb.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        sb.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        sb.append("<Override PartName=\"/ppt/presentation.xml\" ContentType=\"$pml.presentation.main+xml\"/>")
        sb.append("<Override PartName=\"/ppt/slideMasters/slideMaster1.xml\" ContentType=\"$pml.slideMaster+xml\"/>")
        sb.append("<Override PartName=\"/ppt/slideLayouts/slideLayout1.xml\" ContentType=\"$pml.slideLayout+xml\"/>")
        sb.append("<Override PartName=\"/ppt/notesMasters/notesMaster1.xml\" ContentType=\"$pml.notesMaster+xml\"/>")
        sb.append("<Override PartName=\"/ppt/theme/theme1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>")
        sb.append("<Override PartName=\"/ppt/theme/theme2.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.theme+xml\"/>")
        sb.append("<Override PartName=\"/ppt/presProps.xml\" ContentType=\"$pml.presProps+xml\"/>")
        sb.append("<Override PartName=\"/ppt/viewProps.xml\" ContentType=\"$pml.viewProps+xml\"/>")
        sb.append("<Override PartName=\"/ppt/tableStyles.xml\" ContentType=\"$pml.tableStyles+xml\"/>")
        sb.append("<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>")
        sb.append("<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>")
        for (k in 1..n) {
            sb.append("<Override PartName=\"/ppt/slides/slide$k.xml\" ContentType=\"$pml.slide+xml\"/>")
            sb.append("<Override PartName=\"/ppt/notesSlides/notesSlide$k.xml\" ContentType=\"$pml.notesSlide+xml\"/>")
        }
        sb.append("</Types>")
        return sb.toString()
    }

    private fun core(title: String): String {
        val now = java.time.Instant.now().toString().substringBefore('.') + "Z"
        return XML_HEAD + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" " +
            "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" " +
            "xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">" +
            "<dc:title>${Xml.esc(title)}</dc:title><dc:creator>Fendaro AI</dc:creator>" +
            "<dcterms:created xsi:type=\"dcterms:W3CDTF\">$now</dcterms:created>" +
            "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">$now</dcterms:modified></cp:coreProperties>"
    }

    private fun app(n: Int) = XML_HEAD + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\" " +
        "xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"><Application>Fendaro AI</Application>" +
        "<Slides>$n</Slides><Notes>$n</Notes><PresentationFormat>Widescreen</PresentationFormat></Properties>"

    private fun presentation(n: Int): String {
        val ids = (1..n).joinToString("") { "<p:sldId id=\"${255 + it}\" r:id=\"rId${9 + it}\"/>" }
        return XML_HEAD + "<p:presentation $NS saveSubsetFonts=\"1\">" +
            "<p:sldMasterIdLst><p:sldMasterId id=\"2147483648\" r:id=\"rId1\"/></p:sldMasterIdLst>" +
            "<p:notesMasterIdLst><p:notesMasterId r:id=\"rId2\"/></p:notesMasterIdLst>" +
            "<p:sldIdLst>$ids</p:sldIdLst>" +
            "<p:sldSz cx=\"$W\" cy=\"$H\"/><p:notesSz cx=\"6858000\" cy=\"9144000\"/>" +
            "<p:defaultTextStyle><a:lvl1pPr marL=\"0\" algn=\"l\" defTabSz=\"914400\"><a:defRPr sz=\"1800\" kern=\"1200\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill><a:latin typeface=\"+mn-lt\"/></a:defRPr></a:lvl1pPr></p:defaultTextStyle>" +
            "</p:presentation>"
    }

    private fun presentationRels(n: Int): String {
        val slides = (1..n).map { "rId${9 + it}" to ("$REL_NS/slide" to "slides/slide$it.xml") }
        return rels(
            "rId1" to ("$REL_NS/slideMaster" to "slideMasters/slideMaster1.xml"),
            "rId2" to ("$REL_NS/notesMaster" to "notesMasters/notesMaster1.xml"),
            "rId3" to ("$REL_NS/theme" to "theme/theme1.xml"),
            "rId4" to ("$REL_NS/presProps" to "presProps.xml"),
            "rId5" to ("$REL_NS/viewProps" to "viewProps.xml"),
            "rId6" to ("$REL_NS/tableStyles" to "tableStyles.xml"),
            *slides.toTypedArray()
        )
    }

    private const val CLR_MAP = "<p:clrMap bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" " +
        "accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\"/>"

    private fun master() = XML_HEAD + "<p:sldMaster $NS><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg>" +
        "<p:spTree>$GROUP_HEADER</p:spTree></p:cSld>$CLR_MAP" +
        "<p:sldLayoutIdLst><p:sldLayoutId id=\"2147483649\" r:id=\"rId1\"/></p:sldLayoutIdLst>" +
        "<p:txStyles><p:titleStyle><a:lvl1pPr><a:defRPr sz=\"4000\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill><a:latin typeface=\"+mj-lt\"/></a:defRPr></a:lvl1pPr></p:titleStyle>" +
        "<p:bodyStyle><a:lvl1pPr marL=\"228600\" indent=\"-228600\"><a:defRPr sz=\"2400\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill><a:latin typeface=\"+mn-lt\"/></a:defRPr></a:lvl1pPr></p:bodyStyle>" +
        "<p:otherStyle><a:lvl1pPr><a:defRPr sz=\"1800\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill></a:defRPr></a:lvl1pPr></p:otherStyle></p:txStyles></p:sldMaster>"

    private fun layout() = XML_HEAD + "<p:sldLayout $NS type=\"blank\" preserve=\"1\"><p:cSld name=\"Blank\"><p:spTree>$GROUP_HEADER</p:spTree></p:cSld>" +
        "<p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"

    private fun notesMaster() = XML_HEAD + "<p:notesMaster $NS><p:cSld><p:bg><p:bgRef idx=\"1001\"><a:schemeClr val=\"bg1\"/></p:bgRef></p:bg><p:spTree>$GROUP_HEADER" +
        "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Slide Image Placeholder 1\"/><p:cNvSpPr><a:spLocks noGrp=\"1\" noRot=\"1\" noChangeAspect=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"sldImg\" idx=\"2\"/></p:nvPr></p:nvSpPr>" +
        "<p:spPr><a:xfrm><a:off x=\"381000\" y=\"685800\"/><a:ext cx=\"6096000\" cy=\"3429000\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/><a:ln w=\"12700\"><a:solidFill><a:prstClr val=\"black\"/></a:solidFill></a:ln></p:spPr></p:sp>" +
        "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Notes Placeholder 2\"/><p:cNvSpPr><a:spLocks noGrp=\"1\"/></p:cNvSpPr><p:nvPr><p:ph type=\"body\" sz=\"quarter\" idx=\"3\"/></p:nvPr></p:nvSpPr>" +
        "<p:spPr><a:xfrm><a:off x=\"685800\" y=\"4400550\"/><a:ext cx=\"5486400\" cy=\"3600450\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr>" +
        "<p:txBody><a:bodyPr vert=\"horz\" lIns=\"91440\" tIns=\"45720\" rIns=\"91440\" bIns=\"45720\" rtlCol=\"0\"/><a:lstStyle/><a:p><a:pPr lvl=\"0\"/><a:r><a:rPr lang=\"en-US\"/><a:t>Notes</a:t></a:r></a:p></p:txBody></p:sp>" +
        "</p:spTree></p:cSld>$CLR_MAP" +
        "<p:notesStyle><a:lvl1pPr marL=\"0\" algn=\"l\" defTabSz=\"914400\" rtl=\"0\" eaLnBrk=\"1\" latinLnBrk=\"0\" hangingPunct=\"1\"><a:defRPr sz=\"1200\" kern=\"1200\"><a:solidFill><a:schemeClr val=\"tx1\"/></a:solidFill><a:latin typeface=\"+mn-lt\"/></a:defRPr></a:lvl1pPr></p:notesStyle>" +
        "</p:notesMaster>"

    private fun themeXml(t: DeckTheme): String {
        fun c(v: Long) = "<a:srgbClr val=\"${t.hex(v)}\"/>"
        val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
        return XML_HEAD + "<a:theme xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" name=\"Fendaro ${Xml.esc(t.name)}\"><a:themeElements>" +
            "<a:clrScheme name=\"Fendaro ${Xml.esc(t.name)}\">" +
            "<a:dk1>${c(t.text)}</a:dk1><a:lt1>${c(t.background)}</a:lt1><a:dk2>${c(t.muted)}</a:dk2><a:lt2>${c(t.surface)}</a:lt2>" +
            "<a:accent1>${c(t.accent)}</a:accent1><a:accent2>${c(t.accent2)}</a:accent2><a:accent3><a:srgbClr val=\"A5A5A5\"/></a:accent3>" +
            "<a:accent4><a:srgbClr val=\"FFC000\"/></a:accent4><a:accent5><a:srgbClr val=\"5B9BD5\"/></a:accent5><a:accent6><a:srgbClr val=\"70AD47\"/></a:accent6>" +
            "<a:hlink>${c(t.accent)}</a:hlink><a:folHlink>${c(t.accent2)}</a:folHlink></a:clrScheme>" +
            "<a:fontScheme name=\"Fendaro\"><a:majorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:majorFont>" +
            "<a:minorFont><a:latin typeface=\"Calibri\"/><a:ea typeface=\"\"/><a:cs typeface=\"\"/></a:minorFont></a:fontScheme>" +
            "<a:fmtScheme name=\"Fendaro\"><a:fillStyleLst>$fill$fill$fill</a:fillStyleLst>" +
            "<a:lnStyleLst><a:ln w=\"6350\">$fill</a:ln><a:ln w=\"12700\">$fill</a:ln><a:ln w=\"19050\">$fill</a:ln></a:lnStyleLst>" +
            "<a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst>" +
            "<a:bgFillStyleLst>$fill$fill$fill</a:bgFillStyleLst></a:fmtScheme></a:themeElements>" +
            "<a:objectDefaults/><a:extraClrSchemeLst/></a:theme>"
    }
}
