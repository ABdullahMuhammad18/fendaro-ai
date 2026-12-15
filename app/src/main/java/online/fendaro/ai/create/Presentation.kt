package online.fendaro.ai.create

import kotlinx.serialization.Serializable

@Serializable
enum class SlideKind { TITLE, BULLETS, SECTION, CLOSING }

@Serializable
data class Slide(
    val title: String,
    val bullets: List<String> = emptyList(),
    val notes: String = "",
    val visual: String = "",
    val kind: SlideKind = SlideKind.BULLETS,
)

@Serializable
data class DeckTheme(
    val id: String,
    val name: String,
    val background: Long,
    val surface: Long,
    val accent: Long,
    val accent2: Long,
    val text: Long,
    val muted: Long,
) {
    fun hex(c: Long) = "%06X".format(c and 0xFFFFFF)
}

object DeckThemes {
    val all = listOf(
        DeckTheme("midnight", "Midnight", 0x0F172A, 0x1E293B, 0x7C6CFF, 0x3DDBD9, 0xF8FAFC, 0x94A3B8),
        DeckTheme("clean", "Clean", 0xFFFFFF, 0xF1F5F9, 0x2563EB, 0x0EA5E9, 0x0F172A, 0x64748B),
        DeckTheme("warm", "Warm", 0xFFF8F0, 0xFDEBD9, 0xD9480F, 0xF59F00, 0x3B2F2F, 0x8C6F5E),
        DeckTheme("forest", "Forest", 0xF3F7F2, 0xE2EDE0, 0x2F855A, 0x68A357, 0x1B2E22, 0x5F7464),
    )
    fun of(id: String) = all.firstOrNull { it.id == id } ?: all[0]
}

/** Content templates: they shape the outline the model is asked to produce. */
enum class DeckTemplate(val id: String, val title: String, val outline: String, val theme: String) {
    EDUCATION("education", "Education / lesson", "learning objectives, key concepts explained simply, worked examples, common mistakes, a short quiz, summary", "forest"),
    BUSINESS("business", "Business pitch", "problem, solution, target market, business model, competition, traction or plan, team, the ask", "midnight"),
    REPORT("report", "Report", "executive summary, background, key findings, data and evidence, analysis, recommendations, next steps", "clean"),
    PROPOSAL("proposal", "Proposal", "background and need, objectives, proposed approach, scope and deliverables, timeline, budget, risks, next steps", "warm");

    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: EDUCATION }
}

@Serializable
data class Deck(
    val title: String,
    val subtitle: String = "",
    val audience: String = "",
    val language: String = "English",
    val tone: String = "Professional",
    val template: String = "education",
    val theme: String = "midnight",
    val slides: List<Slide> = emptyList(),
)

/**
 * Small local models are unreliable at JSON, so the generator asks for a simple line
 * format and parses it tolerantly:
 *
 * # Slide 2: Title
 * - bullet
 * Notes: speaker notes
 * Visual: visual suggestion
 */
object DeckFormat {
    fun prompt(topic: String, source: String?, d: Deck, count: Int): String {
        val tpl = DeckTemplate.of(d.template)
        return buildString {
            append("Create a ${count}-slide presentation.\n")
            append("Topic/title: ${d.title.ifBlank { topic }}\n")
            if (topic.isNotBlank() && topic != d.title) append("Brief: $topic\n")
            if (d.audience.isNotBlank()) append("Audience: ${d.audience}\n")
            append("Language: ${d.language}\nTone: ${d.tone}\n")
            append("Suggested structure (${tpl.title}): ${tpl.outline}.\n")
            if (!source.isNullOrBlank()) append("\nBase the content ONLY on this source document:\n\"\"\"\n$source\n\"\"\"\n")
            append(
                """
                |
                |Write exactly $count slides in this exact plain-text format and nothing else:
                |# Slide 1: <presentation title>
                |- <subtitle line>
                |Notes: <what the speaker says, 1-3 sentences>
                |Visual: <suggested image or chart>
                |
                |# Slide 2: <slide title>
                |- <bullet, max 12 words>
                |- <bullet>
                |- <bullet>
                |Notes: <speaker notes, 2-4 sentences>
                |Visual: <suggested image, diagram or chart>
                |
                |Rules: 3-5 bullets per content slide, concrete facts, no filler. The last slide is a summary or next steps.
                |Do not invent statistics; if a number is needed and not in the source, describe it qualitatively.
                """.trimMargin()
            )
        }
    }

    private val reHeader = Regex("^\\s*#{1,3}\\s*(?:slide\\s*\\d+\\s*[:.\\-–]\\s*)?(.+)$", RegexOption.IGNORE_CASE)
    private val reAltHeader = Regex("^\\s*(?:\\*\\*)?slide\\s*\\d+\\s*[:.\\-–]\\s*(.+?)(?:\\*\\*)?$", RegexOption.IGNORE_CASE)
    private val reBullet = Regex("^\\s*(?:[-*•]|\\d+[.)])\\s+(.+)$")
    private val reNotes = Regex("^\\s*(?:\\*\\*)?(?:speaker\\s+)?notes?(?:\\*\\*)?\\s*[:：]\\s*(.*)$", RegexOption.IGNORE_CASE)
    private val reVisual = Regex("^\\s*(?:\\*\\*)?(?:visual|image|graphic)s?(?:\\s+suggestion)?(?:\\*\\*)?\\s*[:：]\\s*(.*)$", RegexOption.IGNORE_CASE)

    fun parse(text: String): List<Slide> {
        val slides = mutableListOf<Slide>()
        var title: String? = null
        val bullets = mutableListOf<String>()
        val notes = StringBuilder()
        var visual = ""
        var lastField = 0 // 1 = notes, 2 = visual

        fun flush() {
            val t = title ?: return
            slides += Slide(clean(t), bullets.map(::clean).filter { it.isNotBlank() }.take(8), notes.toString().trim(), visual.trim())
            bullets.clear(); notes.setLength(0); visual = ""; lastField = 0
        }

        for (raw in text.lines()) {
            val line = raw.trimEnd()
            if (line.isBlank()) continue
            val header = reHeader.matchEntire(line) ?: reAltHeader.matchEntire(line)
            when {
                header != null -> { flush(); title = header.groupValues[1]; lastField = 0 }
                reNotes.matchEntire(line) != null -> { notes.append(reNotes.matchEntire(line)!!.groupValues[1]); lastField = 1 }
                reVisual.matchEntire(line) != null -> { visual = reVisual.matchEntire(line)!!.groupValues[1]; lastField = 2 }
                reBullet.matchEntire(line) != null && lastField == 0 -> bullets += reBullet.matchEntire(line)!!.groupValues[1]
                lastField == 1 -> notes.append(' ').append(line.trim())
                lastField == 2 -> visual += " " + line.trim()
                title != null && bullets.isEmpty() && !line.startsWith("#") -> bullets += line.trim()
            }
        }
        flush()
        return slides.mapIndexed { i, s ->
            when {
                i == 0 -> s.copy(kind = SlideKind.TITLE)
                i == slides.lastIndex && slides.size > 2 && Regex("(?i)summary|conclusion|next steps|thank|questions|recap").containsMatchIn(s.title) -> s.copy(kind = SlideKind.CLOSING)
                else -> s
            }
        }
    }

    private fun clean(s: String) = s.replace("**", "").replace(Regex("^[\"'`]+|[\"'`]+$"), "").trim()

    /** Chooses a font size (pt) so the bullets fit the content box. */
    fun bulletFontSize(bullets: List<String>): Int {
        val chars = bullets.sumOf { it.length } + bullets.size * 25
        return when {
            chars < 220 -> 24
            chars < 340 -> 21
            chars < 480 -> 18
            chars < 650 -> 16
            else -> 14
        }
    }
}
