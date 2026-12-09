package tech.dukedigital.linewise.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CuesTest {
    private fun parse(t: String) = Cues.parse(t, emptyList())

    @Test fun inlineCueWithPeriodOrColon() {
        val a = parse("DAN. (coming up) You don’t waste time.")!!
        assertEquals("DAN", a.name); assertEquals(CueStyle.INLINE, a.style); assertEquals("(coming up) You don’t waste time.", a.rest)
        assertEquals("NORA", parse("NORA: Ten minutes.")!!.name)
    }

    @Test fun titlesAreNotCuesOnTheirOwn() {
        val m = parse("MRS. PAROO. Come inside.")!!
        assertEquals("MRS. PAROO", m.name)
        assertEquals("Come inside.", m.rest)
    }

    @Test fun cueGluedToEllipsis() {
        val m = parse("THEO.…and the rest of it.")!!
        assertEquals("THEO", m.name); assertEquals("…and the rest of it.", m.rest)
    }

    @Test fun continuedCueWithoutSeparator() {
        val m = parse("GRUBER (cont’d) (quietly) Not yet.")!!
        assertEquals("GRUBER", m.name); assertTrue(m.continued); assertEquals(CueStyle.INLINE_CONTINUED, m.style)
        assertEquals("(quietly) Not yet.", m.rest)
    }

    @Test fun voiceAndNumberedForms() {
        assertEquals("EDITH", parse("EDITH’S VOICE. (off) Careful!")!!.name)
        assertEquals("MOVING MAN #1", parse("MOVING MAN #1. That’s it.")!!.name)
    }

    @Test fun wholeLineAndParenCues() {
        assertEquals(CueStyle.WHOLE_LINE, parse("MARIAN")!!.style)
        val p = parse("(ALMA)")!!
        assertEquals(CueStyle.PAREN, p.style); assertEquals("ALMA", p.name)
    }

    @Test fun ocrSpecksAroundNamesAreIgnored() {
        assertEquals("FROG", parse("; FROG")!!.name)
        assertEquals("FROG", parse(". FROG")!!.name)
        assertEquals("TOAD", parse("TOAD |")!!.name)
        val c = parse("TOAD (CON’T)")!!
        assertEquals("TOAD", c.name); assertTrue(c.continued)
    }

    @Test fun initialsInsideListCues() {
        val m = parse("TOAD, M. FROG, F. FROG & Y. FROG")!!
        assertEquals(CueStyle.WHOLE_LINE, m.style)
        assertEquals(listOf("TOAD", "M. FROG", "F. FROG", "Y. FROG"), Cues.splitList(m.name))
    }

    @Test fun ordinaryTextIsNotACue() {
        assertNull(parse("Every woman on the faculty would give anything"))
        assertNull(parse("ACT I"))
        assertNull(parse("OK. Fine."))
        assertNull(parse("EMMA…"))
        assertNull(parse("STOP!"))
    }

    @Test fun collectiveCues() {
        assertEquals(2, Cues.countOf("BOTH")); assertEquals(3, Cues.countOf("ALL THREE"))
        assertEquals(listOf("FARMER", "WIFE"), Cues.splitList("FARMER, WIFE"))
        assertEquals(listOf("JOHN", "SANDY"), Cues.splitList("JOHN AND SANDY"))
        assertTrue(Cues.isCollective("GROUP"))
        assertEquals(7, Cues.countOf("ALL SEVEN"))
        assertEquals("PASSENGERS", Cues.allThe("ALL THE PASSENGERS"))
        assertTrue(Cues.isCollective("ALL THE PASSENGERS"))
        assertNull(Cues.allThe("ALL THE THREE"))
        assertEquals("PERFORMERS", Cues.allThe("ALL PERFORMERS"))
        assertNull(Cues.allThe("ALL FOUR"))
    }

    @Test fun ensembleWordsAreRolesNotCollectives() {
        for (n in listOf("ENSEMBLE", "WOMEN", "MEN", "CHORUS", "FEMALE ENSEMBLE", "OFFSTAGE MEN", "CHORUS KIDS")) {
            assertTrue(Cues.isEnsemble(n), n)
            assertFalse(Cues.isCollective(n), n)
        }
        assertFalse(Cues.isEnsemble("2ND CHORUS BOY"))
        assertFalse(Cues.isEnsemble("BOB"))
    }

    @Test fun aDeliveryNoteAfterAWholeLineCue() {
        val m = Cues.parse("MAN (offstage)", emptyList())!!
        assertEquals("MAN", m.name)
        assertEquals("MAN (offstage)", m.printed)
        assertEquals("NELLIE", Cues.parse("NELLIE (singing):", emptyList())!!.name)
    }

    @Test fun aTitleInAListIsAnAbbreviationAndSharesTheSurname() {
        val m = Cues.parse("PHIL, JUDY, MR. & MRS. SNORING MAN", emptyList())!!
        assertEquals(CueStyle.WHOLE_LINE, m.style)
        assertEquals(listOf("PHIL", "JUDY", "MR. SNORING MAN", "MRS. SNORING MAN"), Cues.splitList(m.name))
        assertEquals("Hello.", Cues.parse("MRS. PAROO. Hello.", emptyList())!!.rest)
    }

    @Test fun aSoundInBracketsIsNotACue() {
        assertNull(Cues.parse("(RING.)", emptyList()))
        assertNull(Cues.parse("(KNOCK.)", emptyList()))
        assertEquals(CueStyle.PAREN, Cues.parse("(ALMA)", emptyList())?.style)
    }
}
