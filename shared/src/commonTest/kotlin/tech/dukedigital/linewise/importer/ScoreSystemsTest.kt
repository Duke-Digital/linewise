package tech.dukedigital.linewise.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Score systems in a text layer, laid out as Newsies JR prints them (sizes in points). */
class ScoreSystemsTest {
    private fun text(s: String, baseline: Float, x: Float = 60f, font: String = "HSRAND+Palatino-Roman"): List<Glyph> =
        s.mapIndexed { i, c -> Glyph(c.toString(), x + i * 6f, baseline, 6f, 9f, font, false, false, 10f, 3f) } +
            Glyph(" ", 0f, 0f, 0f, 0f, null, false, false, 0f, 0f)

    /** A staff's worth of notes, spread over [top]..[top]+25. */
    private fun notes(top: Float): List<Glyph> = (0 until 20).map { i ->
        Glyph("œ", 80f + i * 15f, top + (i * 7 % 25), 8f, 20f, "HSRAND+Maestro", false, false, 20f, 4f)
    } + Glyph(" ", 0f, 0f, 0f, 0f, null, false, false, 0f, 0f)

    private val page = text("RACE: Hey, Albert, Nancy!", 307f) +
        text("I need a new sellin' spot.", 332f) +
        text("8 RACE:", 406f) + notes(415f) + text("From Bot-tle Al-ley to the har-bor", 461f) +
        text("11 MURIEL:", 483f) + notes(490f) + text("pick-in's guar-an-teed", 537f) +
        text("(JACK enters, followed by CRUTCHIE.)", 580f) +
        text("NEWSIES: Jack!!!", 595f)

    @Test fun musicFontsAreKnownWithOrWithoutASubsetTag() {
        assertTrue(ScoreSystems.isMusicFont("HSRAND+Maestro"))
        assertTrue(ScoreSystems.isMusicFont("Petrucci"))
        assertTrue(ScoreSystems.isMusicFont("EJDNPK+MaestroPercussion"))
        assertFalse(ScoreSystems.isMusicFont("HSRAND+Palatino-Roman"))
        assertFalse(ScoreSystems.isMusicFont(null))
    }

    @Test fun systemsAreDroppedAndTheScriptAroundThemKept() {
        val p = WordBuilder.page("7", 6, page, 486f, 756f)
        assertEquals(PageKind.TEXT, p.kind)
        val text = p.words.joinToString(" ") { it.text }
        assertTrue("Albert," in text && "sellin'" in text, text)
        assertTrue("(JACK" in text && "Jack!!!" in text, text)
        // Notes, part labels and lyrics go; the spoken "RACE:" cue above the music stays.
        for (gone in listOf("œ", "8", "MURIEL:", "Bot-tle", "guar-an-teed")) assertFalse(p.words.any { it.text == gone }, "$gone left in: $text")
        assertEquals(1, p.words.count { it.text == "RACE:" }, text)
    }

    @Test fun aPageOfOnlyScoreIsSheetMusic() {
        val p = WordBuilder.page("9", 8, text("SCRIPT", 30f) + notes(100f) + text("a-way", 140f) + notes(170f) + text("5", 740f), 486f, 756f)
        assertEquals(PageKind.MUSIC, p.kind)
        assertTrue(p.words.isEmpty())
    }

    @Test fun aStrayMusicSymbolIsNotASystem() {
        val glyphs = text("JACK: Hey!", 100f) + Glyph("♪", 200f, 100f, 8f, 9f, "Maestro", false, false, 10f, 3f)
        val p = WordBuilder.page("3", 2, glyphs, 486f, 756f)
        assertEquals(listOf("JACK:", "Hey!"), p.words.map { it.text })
    }

    /** A display title printed over itself in two fonts (Newsies JR): read once, not "CAaRrRrYy…". */
    @Test fun anOverprintedTitleIsReadOnce() {
        val caps = "CARRYING".mapIndexed { i, c -> Glyph(c.toString(), 62f + i * 19f, 250f, 18f, 20f, "OPTILatin-BoldCondensed", false, true, 27f, 5f) }
        val lower = "arrying".mapIndexed { i, c -> Glyph(c.toString(), 93f + i * 18f, 254.8f, 17f, 20f, "Palatino-BoldItalic", true, true, 35f, 5f) }
        val p = WordBuilder.page("7", 6, (caps + lower).sortedBy { it.x } + text("JACK: Hey!", 300f), 486f, 756f)
        assertEquals(listOf("CARRYING", "JACK:", "Hey!"), p.words.map { it.text })
    }
}
