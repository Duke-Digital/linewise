package tech.dukedigital.linewise.ui.help

/**
 * In-app help (2026-12-05): the website's docs and FAQ, bundled as Markdown (the syncHelpDocs Gradle task copies them).
 * This reads the small part of Markdown they use: front matter, `##` and `###` headings, paragraphs, `-` lists,
 * `>` quotes and tables, with **bold**, *italic* (stars only), `code` and [links](/docs/x) inside.
 */
data class HelpDoc(val id: String, val title: String, val description: String, val order: Int, val blocks: List<Block>) {
    sealed interface Block
    data class Heading(val level: Int, val text: String, val anchor: String) : Block
    data class Paragraph(val text: String) : Block
    data class Bullets(val items: List<String>) : Block
    data class Quote(val text: String) : Block
    data class Table(val header: List<String>, val rows: List<List<String>>) : Block

    companion object {
        fun parse(id: String, source: String): HelpDoc {
            val lines = source.replace("\r\n", "\n").lines()
            val meta = mutableMapOf<String, String>()
            var i = 0
            if (lines.firstOrNull()?.trim() == "---") {
                i = 1
                while (i < lines.size && lines[i].trim() != "---") {
                    val l = lines[i]
                    val colon = l.indexOf(':')
                    if (colon > 0) meta[l.substring(0, colon).trim()] = l.substring(colon + 1).trim().trim('"', '\'')
                    i++
                }
                i++
            }
            val blocks = mutableListOf<Block>()
            val para = StringBuilder()
            fun flush() {
                if (para.isNotBlank()) blocks += Paragraph(para.toString().trim())
                para.clear()
            }
            while (i < lines.size) {
                val l = lines[i]
                val t = l.trim()
                when {
                    t.isEmpty() -> flush()
                    t.startsWith("#") -> {
                        flush()
                        val level = t.takeWhile { it == '#' }.length
                        val text = t.drop(level).trim()
                        blocks += Heading(level, text, slug(text))
                    }
                    t.startsWith("- ") || t.startsWith("* ") -> {
                        flush()
                        val items = mutableListOf<String>()
                        while (i < lines.size && lines[i].trim().let { it.startsWith("- ") || it.startsWith("* ") || (it.isNotEmpty() && lines[i].startsWith("  ")) }) {
                            val x = lines[i].trim()
                            if (x.startsWith("- ") || x.startsWith("* ")) items += x.drop(2).trim() else items[items.lastIndex] = items.last() + " " + x
                            i++
                        }
                        blocks += Bullets(items)
                        continue
                    }
                    t.startsWith(">") -> {
                        flush()
                        val q = StringBuilder()
                        while (i < lines.size && lines[i].trim().startsWith(">")) { q.append(lines[i].trim().drop(1).trim()).append(' '); i++ }
                        blocks += Quote(q.toString().trim())
                        continue
                    }
                    t.startsWith("|") -> {
                        flush()
                        val rows = mutableListOf<List<String>>()
                        while (i < lines.size && lines[i].trim().startsWith("|")) {
                            val cells = lines[i].trim().trim('|').split('|').map { it.trim() }
                            if (!cells.all { c -> c.isNotEmpty() && c.all { it == '-' || it == ':' } }) rows += cells
                            i++
                        }
                        if (rows.isNotEmpty()) blocks += Table(rows.first(), rows.drop(1))
                        continue
                    }
                    else -> para.append(t).append(' ')
                }
                i++
            }
            flush()
            return HelpDoc(id, meta["title"] ?: id, meta["description"] ?: "", meta["order"]?.toIntOrNull() ?: 99, blocks)
        }

        /** A heading's anchor as the website makes it (github-slugger): lower case, punctuation gone, spaces to hyphens. */
        fun slug(text: String): String =
            plain(text).lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')

        /** [text] without its Markdown marks: what is read, not how. */
        fun plain(text: String): String = inline(text).joinToString("") { it.text }

        /** One run of inline text and how it is marked. */
        data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false, val link: String? = null)

        /** [text] split into runs: **bold**, *italic*, `code` and [label](target); everything else as written. */
        fun inline(text: String): List<Run> {
            val out = mutableListOf<Run>()
            val buf = StringBuilder()
            var bold = false
            var italic = false
            fun emit(link: String? = null) {
                if (buf.isNotEmpty()) out += Run(buf.toString(), bold, italic, link = link)
                buf.clear()
            }
            var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    text.startsWith("**", i) -> { emit(); bold = !bold; i += 2 }
                    c == '*' && (italic || text.indexOf('*', i + 1) > i + 1) -> { emit(); italic = !italic; i++ }
                    c == '`' -> {
                        val end = text.indexOf('`', i + 1)
                        if (end < 0) { buf.append(c); i++ } else { emit(); out += Run(text.substring(i + 1, end), bold, italic, code = true); i = end + 1 }
                    }
                    c == '[' -> {
                        val close = text.indexOf("](", i)
                        val end = if (close < 0) -1 else text.indexOf(')', close)
                        if (end < 0) { buf.append(c); i++ } else {
                            emit()
                            inline(text.substring(i + 1, close)).forEach { r -> out += r.copy(bold = r.bold || bold, italic = r.italic || italic, link = text.substring(close + 2, end)) }
                            i = end + 1
                        }
                    }
                    else -> { buf.append(c); i++ }
                }
            }
            emit()
            return out
        }
    }
}

/** The bundled help: every doc in the website's order, then the FAQ. */
object HelpDocs {
    /** The doc file names, as in site/src/content/docs (checked by HelpDocTest). */
    val IDS = listOf(
        "getting-started", "importing", "editing", "rehearsing", "voices", "headphones-and-car", "progress",
        "dates-and-reminders", "sharing", "backup", "appearance",
    )
    const val FAQ = "faq"
    const val WEBSITE = "https://linewise.dukedigital.tech"

    fun path(id: String) = if (id == FAQ) "files/help/faq.md" else "files/help/docs/$id.md"
}
