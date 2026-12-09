package tech.dukedigital.linewise.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import kotlin.test.Test
import kotlin.test.assertEquals

class MarkNamesTest {
    private val hl = Highlight(Color.White, Color.Black, Color.Red)
    private val john = CharacterLook(Character(CharacterId("j"), "JOHN", aliases = setOf("JOHN OLDMAN")), Color.Red, hl)
    private val will = CharacterLook(Character(CharacterId("w"), "WILL"), Color.Blue, hl.copy(bar = Color.Blue))
    private val dan = CharacterLook(Character(CharacterId("d"), "DAN"), Color.Green, highlight = null)

    private fun marked(text: String, mentions: Set<CharacterId>, vararg looks: CharacterLook): List<String> {
        val a = markNames(text, mentions, looks.toList())
        return a.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }.sortedBy { it.start }.map { text.substring(it.start, it.end) }
    }

    @Test fun capitalisedNamesAlwaysMatchAndTheLongestFormWins() {
        assertEquals(listOf("JOHN OLDMAN", "JOHN"), marked("(AT RISE: JOHN OLDMAN lifts a box. JOHN waves.)", emptySet(), john))
    }

    @Test fun ordinaryCaseOnlyWhenTheImporterFoundTheCharacter() {
        assertEquals(emptyList(), marked("(He says he will come.)", emptySet(), will))
        assertEquals(emptyList(), marked("(John waves.)", emptySet(), john))
        assertEquals(listOf("John"), marked("(John waves.)", setOf(john.character.id), john))
        assertEquals(emptyList(), marked("(We will see. Will leaves.)", setOf(CharacterId("x")), will))
    }

    @Test fun onlyHighlightedCharactersAreMarked() {
        assertEquals(listOf("JOHN"), marked("(JOHN and DAN exit.)", emptySet(), john, dan))
    }

    @Test fun namesInsideOtherWordsDoNotMatch() {
        assertEquals(emptyList(), marked("(DANIEL enters. JOHNSON too.)", emptySet(), john, dan.copy(highlight = hl)))
    }
}
