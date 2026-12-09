package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Reading text files and laying plain text out as pages. */
class TextLayoutTest {
    private fun bytes(vararg b: Int) = ByteArray(b.size) { b[it].toByte() }

    @Test fun decodesUtf8WithAndWithoutMark() {
        assertEquals("Café", TextFiles.decode("Café".encodeToByteArray()))
        assertEquals("Café", TextFiles.decode(bytes(0xEF, 0xBB, 0xBF) + "Café".encodeToByteArray()))
    }

    @Test fun decodesUtf16ByItsMark() {
        assertEquals("Hi é", TextFiles.decode(bytes(0xFF, 0xFE, 'H'.code, 0, 'i'.code, 0, ' '.code, 0, 0xE9, 0)))
        assertEquals("Hi", TextFiles.decode(bytes(0xFE, 0xFF, 0, 'H'.code, 0, 'i'.code)))
    }

    @Test fun invalidUtf8ReadsAsWindows1252() {
        // "It’s café" saved by an old Windows editor: 0x92 is a curly apostrophe, 0xE9 is é.
        assertEquals("It’s café", TextFiles.decode(bytes('I'.code, 't'.code, 0x92, 's'.code, ' '.code, 'c'.code, 'a'.code, 'f'.code, 0xE9)))
    }

    @Test fun lineEndingsAreUnified() {
        assertEquals("a\nb\nc", TextFiles.decode("a\r\nb\rc".encodeToByteArray()))
    }

    @Test fun tabsExpandToStops() {
        assertEquals("        x", TextFiles.expandTabs("\tx"))
        assertEquals("ab      x", TextFiles.expandTabs("ab\tx"))
    }

    @Test fun longLinesWrapUnderTheirIndent() {
        val pieces = PlainText.wrap("    " + "word ".repeat(30).trim(), 40)
        assertTrue(pieces.size > 1)
        assertTrue(pieces.all { it.length <= 40 && it.startsWith("    w") })
        assertEquals(30, pieces.sumOf { it.trim().split(' ').size })
    }

    @Test fun aWordLongerThanTheRowIsCut() {
        val pieces = PlainText.wrap("x".repeat(95), 40)
        assertEquals(listOf(40, 40, 15), pieces.map { it.length })
    }

    @Test fun indentsBecomePositionsAndPagesBreak() {
        val text = buildString {
            append("INT. KITCHEN - DAY\n\n")
            repeat(60) { append("               ANNA\n     Line $it.\n\n") }
            append("\u000CTHE END\n")
        }
        val laid = PlainText.layout(text, "play.txt")
        val doc = laid.words()
        assertTrue(doc.pages.size >= 4, "pages: ${doc.pages.size}")
        assertEquals(List(doc.pages.size) { "${it + 1}" }, doc.pages.map { it.id })
        val first = doc.pages[0].words
        val heading = first.first { it.text == "INT." }
        val cue = first.first { it.text == "ANNA" }
        val speech = first.first { it.text == "Line" }
        // Fifteen columns in for the cue, five for the speech, measured from the heading's margin.
        val column = (speech.x0 - heading.x0) / 5
        assertEquals(15f, (cue.x0 - heading.x0) / column, 0.01f)
        // The form feed put THE END on a page of its own.
        assertEquals(listOf("THE", "END"), doc.pages.last().words.map { it.text })
    }

    @Test fun aTypedPlayImportsWithItsSpeakers() {
        val text = """
            ACT ONE

            Scene 1

            (A kitchen. ANNA and BEN.)

            ANNA
            Where were you?

            BEN
            Out. Walking.

            ANNA
            All night?

            BEN
            (shrugging)
            It was a long walk.
        """.trimIndent()
        val result = ScriptImporter(IdGenerator.sequential("t")).import(PlainText.layout(text, "Kitchen.txt").words())
        val lines = result.items.filterIsInstance<Item.Line>()
        val names = result.characters.associate { it.id to it.name }
        assertEquals(listOf("ANNA", "BEN", "ANNA", "BEN"), lines.map { names[it.speaker.members.single()] })
        assertEquals("It was a long walk.", lines.last().text.substringAfter(")").trim().ifEmpty { lines.last().text })
    }
}
