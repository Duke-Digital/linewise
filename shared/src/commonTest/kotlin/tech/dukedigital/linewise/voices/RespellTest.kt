package tech.dukedigital.linewise.voices

import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SpeakerRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RespellTest {
    private val jekyll = Pronunciation("Jekyll", "Jeck-ul")

    @Test
    fun wholeWordsInAnyCase() {
        assertEquals("Doctor Jeck-ul is not at home.", Respell.apply("Doctor Jekyll is not at home.", listOf(jekyll)))
        assertEquals("Jeck-ul!", Respell.apply("JEKYLL!", listOf(jekyll)))
        assertEquals("Jeck-ul's house", Respell.apply("Jekyll's house", listOf(jekyll)))
        assertEquals("Jeck-ul’s house", Respell.apply("Jekyll’s house", listOf(jekyll)))
        // Inside another word: left alone.
        assertEquals("Jekylls", Respell.apply("Jekylls", listOf(jekyll)))
        assertEquals("the jeck-ul way", Respell.apply("the jekyll way", listOf(jekyll)))
    }

    @Test
    fun respellingsAreStoredInLowerCase() {
        // Capitals can be read out letter by letter, so stress marks in capitals are lowered.
        assertEquals("jek-ul", Respell.normalise("  JEK-ul "))
        assertEquals("Doctor Jek-ul", Respell.apply("Doctor Jekyll", listOf(Pronunciation("Jekyll", "JEK-ul"))))
        assertEquals("Jekyll", Respell.normaliseWord(" Jekyll, "))
    }

    @Test
    fun longerEntriesFirst() {
        val list = listOf(jekyll, Pronunciation("Edward Hyde", "Ed-ward Hide"))
        assertEquals("Ed-ward Hide and Jeck-ul", Respell.apply("Edward Hyde and Jekyll", list))
        assertTrue(Respell.uses("Edward Hyde", list))
        assertFalse(Respell.uses("Hyde", list))
    }

    @Test
    fun candidatesAreNamesAndMidSentenceCapitals() {
        var n = 0
        fun line(text: String) = Item.Line(ItemId("l${n++}"), SpeakerRef("A", SpeakerRef.Resolution.Single(CharacterId("A")), setOf(CharacterId("A"))), text)
        val items = listOf(
            line("Have you seen Utterson today? The Bishop asked for him."),
            line("Utterson went to Soho. Then he came back."),
            line("Tell Utterson I said so. I'm sure the man knows, and I've told JEKYLL."),
        )
        val got = Respell.candidates(listOf("JEKYLL", "LADY BEACONSFIELD", "MAN"), items, known = listOf(Pronunciation("Lady", "lay-dee")))
        assertEquals(listOf("Jekyll", "Beaconsfield", "Utterson"), got.take(3))
        assertTrue("Soho" in got)
        // "Then" starts a sentence; "Lady" is already listed.
        assertFalse(got.any { it.equals("Then", true) || it.equals("Lady", true) })
        // Contractions, and words the script prints in lower case, are not names; a name printed in capitals is shown capitalised.
        assertFalse(got.any { it.startsWith("I'") || it.equals("Man", true) })
        assertEquals("Jekyll", got.first())
    }

    @Test fun aLinesWordsComeOnceInOrderWithoutPossessivesOrNumbers() {
        assertEquals(
            listOf("Jekyll", "isn't", "home", "at", "Mrs", "Poole-Smith", "said"),
            Respell.wordsOf("Jekyll's isn't home at 8:30, Mrs. Poole-Smith said. JEKYLL!"),
        )
    }

    @Test fun respelledTextMapsBackToThePrintedWords() {
        val text = "Doctor Jekyll and Hyde."
        val (say, map) = Respell.applyMapped(text, listOf(Pronunciation("Jekyll", "jeck-ul"), Pronunciation("Hyde", "hide")))
        assertEquals(Respell.apply(text, listOf(Pronunciation("Jekyll", "jeck-ul"), Pronunciation("Hyde", "hide"))), say)
        assertEquals("Doctor Jeck-ul and Hide.", say)
        assertEquals(say.length, map.size)
        // "Jeck-ul" covers "Jekyll"; "and" keeps its place.
        assertEquals(7, map[say.indexOf("Jeck")])
        assertEquals(12, map[say.indexOf("-ul") + 2])
        assertEquals(text.indexOf("and"), map[say.indexOf("and")])
        assertEquals(text.indexOf("Hyde"), map[say.indexOf("Hide")])
        assertEquals(text to IntArray(text.length) { it }.toList(), Respell.applyMapped(text, emptyList()).let { it.first to it.second.toList() })
    }
}
