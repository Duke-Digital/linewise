package tech.dukedigital.linewise.speech

import kotlin.test.Test
import kotlin.test.assertEquals

class TokensTest {
    @Test
    fun wordPiecesJoinIntoWords() {
        val tokens = arrayOf(" AFTER", " E", "AR", "LY", " NIGHT", "F", "A", "LL")
        val times = floatArrayOf(1.28f, 1.52f, 1.64f, 1.72f, 2.0f, 2.24f, 2.28f, 2.4f)
        val words = Tokens.words(tokens, times)
        assertEquals(listOf("AFTER", "EARLY", "NIGHTFALL"), words.map { it.text })
        // Times are counted from the end of the silent lead-in.
        assertEquals(listOf(780L, 1020L, 1500L), words.map { it.startMillis })
    }

    @Test
    fun aFirstTokenWithoutASpaceStillStartsAWord() {
        assertEquals(listOf("UD", "AS"), Tokens.words(arrayOf("U", "D", " AS"), floatArrayOf(0.1f, 0.6f, 0.9f)).map { it.text })
    }
}
