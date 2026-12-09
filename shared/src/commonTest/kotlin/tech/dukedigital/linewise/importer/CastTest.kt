package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.CharacterStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CastTest {
    private val table = Cast.parseTable(
        listOf(
            "NORA BLAKE – Stage manager; brisk",
            "THEO – Her brother",
            "WILL ASHER – 70, a retired director",
            "STAGEHAND #1 – Burly",
            "STAGEHAND #2 – Another one",
        ),
    )!!

    @Test fun parsesTableRows() {
        assertEquals(listOf("NORA BLAKE", "THEO", "WILL ASHER", "STAGEHAND #1", "STAGEHAND #2"), table.map { it.name })
        assertEquals("Her brother", table[1].description)
    }

    @Test fun cueNamesBecomeAliasesOfTableNames() {
        val idx = Cast.discover(table, mapOf("NORA" to 40, "THEO" to 30, "ASHER" to 12, "STAGEHAND 1" to 1, "STAGEHAND #2" to 2))
        val nora = idx.characters.first { "NORA BLAKE" in it.aliases }
        assertEquals("NORA", nora.name)
        assertEquals(40, nora.cueCount)
        assertEquals("ASHER", idx.characters.first { "WILL ASHER" in it.aliases }.name)
        assertEquals("STAGEHAND 1", idx.characters.first { "STAGEHAND #1" in it.aliases }.name)
        assertEquals(MatchKind.ALIAS, idx.find("NORA")!!.second)
    }

    @Test fun unknownNamesAreProvisionalWhenRare() {
        val idx = Cast.discover(table, mapOf("NORA" to 5, "OFFICER" to 1, "MAYOR" to 3))
        assertEquals(CharacterStatus.PROVISIONAL, idx.characters.first { it.name == "OFFICER" }.status)
        assertEquals(CharacterStatus.CONFIRMED, idx.characters.first { it.name == "MAYOR" }.status)
    }

    @Test fun ocrMisspellingMergesIntoTheCommonSpelling() {
        val idx = Cast.discover(emptyList(), mapOf("HAROLD" to 50, "HAR0LD" to 1))
        assertEquals(1, idx.characters.size)
        assertEquals(MatchKind.FUZZY, idx.find("HAR0LD")!!.second)
    }

    @Test fun oneWrongLetterInAShortName() {
        val idx = Cast.discover(emptyList(), mapOf("FROG" to 400, "TOAD" to 380, "EROG" to 1))
        assertEquals(setOf("FROG", "TOAD"), idx.characters.map { it.name }.toSet())
    }

    @Test fun initialsMatchWhenUnique() {
        val names = listOf("MOTHER FROG", "FATHER FROG", "YOUNG FROG", "FROG")
        assertEquals("MOTHER FROG", Cast.matchTo("M. FROG", names)?.first)
        assertEquals("YOUNG FROG", Cast.matchTo("Y. FROG", names)?.first)
        assertNull(Cast.matchTo("M. FROG", listOf("MOTHER FROG", "MAYOR FROG")))
    }

    @Test fun numberedRolesNeverMerge() {
        val idx = Cast.discover(emptyList(), mapOf("MOLE 1" to 6, "MOLE 2" to 2, "SQUIRREL 1" to 1))
        assertEquals(setOf("MOLE 1", "MOLE 2", "SQUIRREL 1"), idx.characters.map { it.name }.toSet())
    }

    @Test fun frequentSimilarNamesStaySeparate() {
        val idx = Cast.discover(emptyList(), mapOf("MARIAN" to 50, "MARIA" to 30))
        assertEquals(2, idx.characters.size)
    }

    @Test fun ambiguousSharedTokenDoesNotMatch() {
        assertNull(Cast.matchTo("STAGEHAND", table.map { it.name }))
    }

    @Test fun groupAndListCuesNeverBecomeCharacters() {
        val idx = Cast.discover(table, mapOf("THEO" to 3, "GROUP" to 2, "ALL" to 4, "NORA, THEO" to 2, "BOTH" to 1))
        assertEquals(setOf("NORA BLAKE", "THEO", "WILL ASHER", "STAGEHAND #1", "STAGEHAND #2"), idx.characters.map { it.name }.toSet())
    }

    @Test fun frequentOcrMisreadingsFoldOnlyInOcrScripts() {
        val counts = mapOf("FROG" to 300, "TOAD" to 280, "EROG" to 10, "ROG" to 4, "TURTLE" to 40, "TURTILE" to 4, "MOLE 1" to 12, "MOLE1" to 1)
        val ocr = Cast.discover(emptyList(), counts, ocr = true)
        assertEquals(listOf("FROG", "TOAD", "TURTLE", "MOLE 1"), ocr.characters.map { it.name })
        assertEquals(314, ocr.characters.first { it.name == "FROG" }.cueCount)
        // A text layer has no misreadings: ten EROG lines are a character of their own.
        val text = Cast.discover(emptyList(), counts, ocr = false)
        assertTrue(text.characters.any { it.name == "EROG" })
    }

    @Test fun ocrSlips() {
        assertTrue(Cast.ocrSlip("EROG", "FROG")); assertTrue(Cast.ocrSlip("ROG", "FROG"))
        assertTrue(Cast.ocrSlip("TURTILE", "TURTLE")); assertTrue(Cast.ocrSlip("MOLE1", "MOLE 1"))
        assertFalse(Cast.ocrSlip("MOLE 2", "MOLE 1")); assertFalse(Cast.ocrSlip("TOAD", "FROG"))
        assertFalse(Cast.ocrSlip("MARIA", "MARTHA"))
    }

    @Test fun ocrRoleNumbersAreTidied() {
        assertEquals("MOLE 1", Cast.ocrNormal("MOLE1")); assertEquals("LADY BIRD 1", Cast.ocrNormal("LADY BIRD I"))
        assertEquals("HAR0LD", Cast.ocrNormal("HAR0LD")); assertEquals("HENRY VIII", Cast.ocrNormal("HENRY VIII"))
        val idx = Cast.discover(emptyList(), mapOf("MOLES" to 8, "MOLE1" to 7, "MOLE2" to 1, "MOLE 2" to 3, "LADY BIRDS" to 10, "LADY BIRD I" to 1, "LADY BIRD 1" to 9), ocr = true)
        assertEquals(listOf("LADY BIRDS", "LADY BIRD 1", "MOLES", "MOLE 1", "MOLE 2"), idx.characters.map { it.name })
        assertEquals(4, idx.characters.first { it.name == "MOLE 2" }.cueCount)
        assertEquals(idx.find("MOLE1")?.first, idx.characters.indexOfFirst { it.name == "MOLE 1" })
    }

    /** Letter-spaced and kerned capitals in a text layer ("T O P H E R", "ICE CR EAM PENG UI N", "M EDDA"). */
    @Test fun letterSpacedNamesFoldIntoTheNameProperlyPrinted() {
        val table = listOf(CastTableEntry("MEDDA", null))
        val idx = Cast.discover(table, mapOf(
            "MEDDA" to 20, "M EDDA" to 1, "ICE CREAM PENGUIN" to 12, "ICE CR EAM PENG UI N" to 3, "T O P H E R" to 4,
        ))
        assertEquals(listOf("MEDDA", "ICE CREAM PENGUIN", "TOPHER"), idx.characters.map { it.name })
        assertEquals(idx.find("M EDDA"), 0 to MatchKind.ALIAS)
        assertEquals(15, idx.characters[1].cueCount)
        assertEquals(idx.find("T O P H E R")?.first, 2)
    }

    @Test fun genderedWordsKeepCharactersApart() {
        val idx = Cast.discover(emptyList(), mapOf(
            "FEMALE DANCERS" to 6, "MALE DANCER" to 1, "DANCERS" to 1,
            "BLINDFOLDED CHORUS BOY" to 5, "BLINDFOLDED CHORUS GIRL" to 1,
        ))
        val names = idx.characters.associate { it.name to it.aliases }
        assertEquals(emptySet(), names["FEMALE DANCERS"])
        assertEquals(emptySet(), names["BLINDFOLDED CHORUS BOY"])
        assertTrue("MALE DANCER" in names && "DANCERS" in names && "BLINDFOLDED CHORUS GIRL" in names)
    }

    @Test fun anInitialStillStandsForAGenderedWord() {
        assertFalse(Cast.genderConflict("M. FROG", "MOTHER FROG"))
        assertTrue(Cast.genderConflict("MALE DANCER", "FEMALE DANCER"))
    }

    @Test fun anAbbreviationFoldsIntoItsFullFormNotAShorterName() {
        val idx = Cast.discover(emptyList(), mapOf("SEAMSTRESS" to 9, "ASSISTANT SEAMSTRESS" to 1, "ASST SEAMSTRESS" to 1))
        val asst = idx.characters.first { it.name == "ASSISTANT SEAMSTRESS" }
        assertEquals(setOf("ASST SEAMSTRESS"), asst.aliases)
        assertEquals(emptySet(), idx.characters.first { it.name == "SEAMSTRESS" }.aliases)
        assertTrue(Cast.abbreviates("ASST SEAMSTRESS", "ASSISTANT SEAMSTRESS"))
    }

    @Test fun aTitleDoesNotMakeANewCharacter() {
        val idx = Cast.discover(emptyList(), mapOf("DANVERS" to 30, "SIR DANVERS" to 18, "BEACONSFIELD" to 9, "LADY BEACONSFIELD" to 1))
        assertEquals(setOf("SIR DANVERS"), idx.characters.first { it.name == "DANVERS" }.aliases)
        assertEquals(setOf("LADY BEACONSFIELD"), idx.characters.first { it.name == "BEACONSFIELD" }.aliases)
    }

    @Test fun aTitleWordThatIsPartOfOtherNamesIsNotATitle() {
        val idx = Cast.discover(emptyList(), mapOf("BIRDS" to 8, "LADY BIRDS" to 7, "MAN BIRD" to 5, "LADY BIRD 1" to 3))
        assertTrue(idx.characters.any { it.name == "LADY BIRDS" })
    }

    @Test fun mrAndMrsAreTwoPeopleAndTheBareNameIsLeftOpen() {
        val idx = Cast.discover(emptyList(), mapOf("MRS. SNORING MAN" to 10, "MR. SNORING MAN" to 8, "SNORING MAN" to 1))
        assertEquals(3, idx.characters.size)
    }

    @Test fun aPlaceAfterTheNameIsTheSamePerson() {
        val idx = Cast.discover(emptyList(), mapOf("BISHOP" to 14, "BISHOP OF BASINGSTOKE" to 2, "SEAMSTRESS" to 9, "ASSISTANT SEAMSTRESS" to 1))
        assertEquals(setOf("BISHOP OF BASINGSTOKE"), idx.characters.first { it.name == "BISHOP" }.aliases)
        assertEquals(MatchKind.ALIAS, idx.find("BISHOP OF BASINGSTOKE")?.second)
        assertTrue(idx.characters.any { it.name == "ASSISTANT SEAMSTRESS" })
    }

    @Test fun zeroForOFoldsWhateverTheCounts() {
        val idx = Cast.discover(emptyList(), mapOf("NEWSBOY" to 13, "NEWSB0Y" to 7), ocr = true)
        assertEquals(listOf("NEWSBOY"), idx.characters.map { it.name })
        assertEquals(20, idx.characters.single().cueCount)
    }
}
