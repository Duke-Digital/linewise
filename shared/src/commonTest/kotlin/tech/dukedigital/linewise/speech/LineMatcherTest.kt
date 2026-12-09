package tech.dukedigital.linewise.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LineMatcherTest {
    private fun heard(text: String) = Heard(text.split(' ').filter { it.isNotEmpty() }.mapIndexed { i, w -> HeardWord(w.uppercase(), i * 300L) })
    private fun match(line: String, said: String, s: Strictness = Strictness.NORMAL) = LineMatcher(line, s).match(heard(said))

    @Test
    fun theWholeLinePasses() {
        val m = match("After early nightfall, the yellow lamps would light up.", "AFTER EARLY NIGHTFALL THE YELLOW LAMPS WOULD LIGHT UP")
        assertTrue(m.passed)
        assertEquals(1.0, m.cover, 1e-9)
    }

    @Test
    fun soundAlikeWordsCountAsTheWordSaid() {
        // Heard on the phone, 2026-12-01: the model wrote "two" for "too".
        val m = match("Thanks. You too.", "THANKS YOU TWO")
        assertTrue(m.passed)
        assertEquals(1.0, m.cover, 1e-9)
        assertTrue(match("I know there is no hour to lose.", "I NO THEIR IS KNOW OUR TWO LOSE").passed)
        // Only true sound-alikes: a different short word is still a different word.
        assertTrue(LineMatcher.similarity("too", "tea") < 0.5)
    }

    @Test
    fun aDroppedLittleWordStillPasses() {
        assertTrue(match("Give me the book, John.", "GIVE ME BOOK JOHN").passed)
    }

    @Test
    fun rareWordsHeardBySoundStillMatch() {
        assertTrue(match("The squalid quarter of the brothels.", "THE SQUALID QUARTER OF THE BROFFALS").passed)
    }

    @Test
    fun stoppingHalfwayDoesNotPass() {
        val m = match("I never wanted any of this, and you know it.", "I NEVER WANTED ANY OF THIS")
        assertFalse(m.passed)
        assertFalse(m.reachedEnd)
        // The first chunk is said; the line fills in that far.
        assertEquals(listOf(true, false), m.chunksSaid)
    }

    @Test
    fun theLastWordMustBeHeardNotJustTheLittleWordBeforeIt() {
        val line = "The squalid quarter of the brothels."
        assertFalse(match(line, "THE SQUALID QUARTER OF THE").passed)
        assertTrue(match(line, "THE SQUALID QUARTER OF THE BROFFALS").passed)
    }

    @Test
    fun skippingTheMiddleIsNotEnough() {
        // The end is reached, but most of the line is missing.
        assertFalse(match("We sail at dawn for the islands beyond the reef, and nobody comes back.", "NOBODY COMES BACK").passed)
    }

    @Test
    fun extraWordsAndFalseStartsAreIgnored() {
        assertTrue(match("Where were you last night?", "UM WHERE WHERE WERE YOU UH LAST NIGHT").passed)
    }

    @Test
    fun wordsSplitOrJoinedDifferently() {
        assertTrue(match("Alright, let's go.", "ALL RIGHT LET'S GO").passed)
        assertTrue(match("It's all right now.", "IT'S ALRIGHT NOW").passed)
    }

    @Test
    fun numbersAndTitlesAreSaidAsWords() {
        assertTrue(match("Mr. Hill came in 1912 with 3 trombones.", "MISTER HILL CAME IN NINETEEN TWELVE WITH THREE TROMBONES").passed)
        assertEquals(listOf("seventy", "six"), Normalise.keys("76"))
    }

    @Test
    fun aDifferentLineDoesNotPass() {
        assertFalse(match("To be or not to be, that is the question.", "I CAN'T BELIEVE YOU WOULD DO THIS TO ME").passed)
    }

    @Test
    fun strictnessChangesWhatIsEnough() {
        val line = "Ladies and gentlemen, the train is leaving the station now."
        val said = "LADIES AND GENTLEMEN THE TRAIN IS STATION NOW"
        assertTrue(match(line, said, Strictness.NORMAL).passed)
        assertFalse(match(line, said, Strictness.STRICT).passed)
    }

    @Test
    fun wordRangesPointIntoTheText() {
        val text = "Oh — don't!"
        val words = LineMatcher(text).words
        assertEquals(listOf("oh", "dont"), words.map { it.key })
        assertEquals("don't", text.substring(words[1].range))
        assertEquals(listOf(0, 1), words.map { it.chunk })
    }

    @Test
    fun unstressedLittleWordsHeardAsOthers() {
        // The S24's model on the phone's own text-to-speech, 2026-11-30 (The Man from Earth p23).
        val line = "Hi, Linda. Is Art as tough as I hear?"
        assertTrue(match(line, "Y LINDA HIS ART IS TOUGH AS I HEAR").passed)
        assertFalse(match(line, "Y LINDA HIS ART IS TOUGH AS I HEAR", Strictness.STRICT).passed)
        assertTrue(match("Believe it or not, the sound was “Jon.”", "BELIEVE IT OR NOT THE SOUND WAS JOHN").passed)
        // A different short word is still a different word.
        assertEquals(0.0, LineMatcher.similarity("not", "now"))
    }
}
