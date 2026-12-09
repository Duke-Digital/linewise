package tech.dukedigital.linewise.knowledge

import tech.dukedigital.linewise.knowledge.LineOutcome.FIRST_TRY
import tech.dukedigital.linewise.knowledge.LineOutcome.FULL_HINT
import tech.dukedigital.linewise.knowledge.LineOutcome.HINT
import tech.dukedigital.linewise.knowledge.LineOutcome.SKIPPED
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KnowledgeTest {
    private fun near(expected: Double, actual: Double) = assertEquals(expected, actual, 1e-9)

    @Test fun theNewestTriesCountMost() {
        near(1.0, Knowledge.score(listOf(FIRST_TRY)))
        // Newest first: a first try after two misses is (3·1 + 2·0 + 1·0) / 6.
        near(0.5, Knowledge.score(listOf(FIRST_TRY, SKIPPED, SKIPPED)))
        near(0.5, Knowledge.score(listOf(FIRST_TRY, SKIPPED, SKIPPED, SKIPPED, SKIPPED)))
        near(1.0 / 6, Knowledge.score(listOf(SKIPPED, SKIPPED, FIRST_TRY)))
    }

    @Test fun oneHintIsNotAWeakSpotButTwoAre() {
        assertFalse(Knowledge.weak(Knowledge.score(listOf(FIRST_TRY, FIRST_TRY, HINT))))
        assertFalse(Knowledge.weak(Knowledge.score(listOf(FIRST_TRY, HINT, FIRST_TRY))))
        assertTrue(Knowledge.weak(Knowledge.score(listOf(HINT, HINT, FIRST_TRY))))
        assertTrue(Knowledge.weak(Knowledge.score(listOf(FULL_HINT))))
        assertFalse(Knowledge.weak(null))
    }

    @Test fun scoresComeFromAttemptsInAnyOrder() {
        val a = ItemId("a")
        val scores = Knowledge.scores(listOf(Attempt(a, 1, SKIPPED), Attempt(a, 3, FIRST_TRY), Attempt(a, 2, SKIPPED)))
        near(0.5, scores.getValue(a))
    }

    @Test fun untriedLinesCountAsNotKnown() {
        val s = Knowledge.summary(listOf(ItemId("a"), ItemId("b"), ItemId("c"), ItemId("d")), mapOf(ItemId("a") to 1.0, ItemId("b") to 0.5))
        assertEquals(4, s.lines); assertEquals(2, s.tried); assertEquals(1, s.weak)
        near(0.375, s.known)
    }
}
